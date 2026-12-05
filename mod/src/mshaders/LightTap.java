package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.struct.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.*;

import java.lang.reflect.*;

/**
 * Sits in Renderer.lights and writes down every light the game reports through Drawf.light(...).
 *
 * Maps WITHOUT the lighting rule: the game's own LightRenderer drops all lights (LightRenderer.add starts with
 * "if(!enabled()) return"), and BlockRenderer only asks buildings for their lights when enabled() is true. So while
 * {@link #capture} is set, enabled() answers true and the lights are recorded here; Scene adds their light on top.
 *
 * Maps WITH the lighting rule (dark maps): while {@link #takeover} is set, the game's light picture is drawn by
 * Scene.drawGameLighting() instead of LightRenderer.draw(): round lights go through the shader that lets blocks stop them,
 * everything else (beams, sprite-shaped lights, custom ones) is drawn the game's way. With takeover off, everything is
 * passed on untouched and the game lights the map as it always did.
 */
public class LightTap extends LightRenderer{
    /** While true, lights are not taken (an effect drawn a second time, as a smoke shadow: SmokeShadows). */
    static boolean muted;
    /**
     * floats per recorded light: x, y, radius, r, g, b, opacity, height above the ground (0 = on the ground), and its
     * group: {@link #base} or {@link #shot} - when there are more lights than places, each group has places of its own
     * (Scene.pickLights), so the shots do not push the lights of the base out.
     */
    public static final int stride = 9;
    /**
     * Groups of lights: a shot or an effect; the base or a unit (a building, the glow of a unit, a shield); and glow
     * that is always painted plain, never given a place (addPlain).
     */
    public static final float shot = 0f, base = 1f, plain = 2f;
    /**
     * Maps without the lighting rule: the lines between power nodes, each as one line of glow - x, y, x2, y2, half
     * width, r, g, b, opacity ({@link #beamStride} floats). Not among the lights: painted plain (Scene.paintPlain).
     */
    public final FloatSeq beams = new FloatSeq();
    public static final int beamStride = 9;

    public final FloatSeq data = new FloatSeq();
    /** floats per light of the ground: x, y, radius, r, g, b, opacity */
    public static final int groundStride = 7;
    /**
     * The glow of the ground itself: molten slag, magma rock, hot rock, cryofluid and the like report one light for
     * every tile in view. They are kept out of {@link #data}: a lake of slag is hundreds of lights of equal strength,
     * which took every place under the light limit - a few spots of the shore glowed, the rest did not, and weaker
     * lights (shots) got no place at all. Scene paints these as plain round glows instead, any number of them
     * (paintGround), and tells the normal-mapped blocks where the glow comes from (GlowField).
     */
    public final FloatSeq ground = new FloatSeq();
    /** Lights that are not plain circles, kept for Scene.drawGameLighting() while takeover is on. */
    public final Seq<Runnable> extras = new Seq<>();
    public boolean capture, takeover;
    /** Power lines go to {@link #beams} (painted into the light picture): only while that picture is made - else they stay round lights, for the normal maps and the glint. Set by Scene every frame. */
    public boolean plainBeams;
    public Scene scene;

    /** Renderer.lights is a public final field, so it has to be set through reflection. @return the tap, or null if that failed */
    public static LightTap install(Scene scene){
        try{
            LightTap tap = new LightTap();
            tap.scene = scene;
            Field field = Renderer.class.getDeclaredField("lights");
            field.setAccessible(true);
            field.set(Vars.renderer, tap);
            if(Vars.renderer.lights != tap) return null;
            try{
                int matched = matchShots();
                if(matched > 0) arc.util.Log.info("[mshaders] light colour matched to the shot for @ kind(s) of shots", matched);
            }catch(Throwable t){
                arc.util.Log.err("[mshaders] light colours of shots left as they are", t);
            }
            return tap;
        }catch(Throwable t){
            arc.util.Log.err("[mshaders] could not listen for lights", t);
            return null;
        }
    }

    /** @return whether the map itself has lighting on (the game's own rule, not ours) */
    public boolean gameLighting(){
        return super.enabled();
    }

    @Override
    public boolean enabled(){
        return capture || super.enabled();
    }

    private void record(float x, float y, float radius, Color color, float opacity, float height, float group){
        if(!capture || !(radius > 0f) || !(opacity > 0f)) return;
        data.add(x, y, radius);
        data.add(color.r, color.g, color.b, opacity);
        data.add(height, group);
    }

    @Override
    public void add(Runnable run){
        if(muted) return;
        if(!gameLighting()) return;
        if(takeover) extras.add(run);
        else super.add(run);
    }

    /**
     * How much stronger the lights of things that move are made: shots, beams, explosions and other effects. 1 = as
     * the game reports them. The game gives a shot a small, weak light (about two tiles across, opacity 0.3), which is
     * hardly seen next to a lamp. Set by Scene every frame from the "moving lights" setting; 1 while the mod's own
     * lighting is switched off, so the game is then left exactly as it is.
     * A light k times stronger is given k times the opacity (up to 1, the most the game's own drawing takes) and
     * sqrt(k) times the radius.
     */
    public float moving = 1f;

    /**
     * How high the light of a unit in full flight hangs above the ground, in world units (8 = one tile); 0 = unit
     * lights are on the ground like every other light, as the game has them. Set by Scene every frame from the "light
     * of flying units: height" setting. The game itself knows no height - a flying unit's glow is reported at the
     * unit's place on the map like a lamp standing there - so a wall next to a unit passing overhead threw a long
     * shadow, as if the unit were crawling past it. With a height the light shader lets it shine over blocks
     * (mshaders-light.frag) and normal-mapped blocks are lit more from above (mshaders-shape.frag).
     * (Set whether or not the mod is listening for lights: the shadows of shots go by it too.)
     */
    public float airHeight = 0f;

    /** Where the units are in this frame, each with how far up it is: 0 = on the ground .. 1 = in full flight. */
    private final IntFloatMap unitsAt = new IntFloatMap();
    /** The same places, each with the radius of the unit there. */
    private final IntFloatMap unitRadii = new IntFloatMap();
    private long unitsFrame = -1;
    /** The same places, each with the id of the unit there (for the groups of mergeUnits). */
    private final IntIntMap unitIds = new IntIntMap();

    /**
     * Units packed together, their lights as one (asked for by the maker: "when units are bunched up, see them as a
     * group and have fewer lights"). Only while the base's lights in view are more than it has places for (Scene
     * pickLights): then each unit's own glow is put together with those of the units of the same team colour and
     * the same height (on the ground / up) in the same square of the map, MERGE_CELL world units wide - one light at
     * their middle (weighted by strength), wider and stronger the more units it holds. Out of the limit the lights
     * that got no place were painted as plain glows that no block stops; a group takes one place and is stopped by
     * blocks like any other light. The units in a group are not in the way of its light (Scene: the light sits on a
     * "unit" as wide as the group).
     * A unit keeps its square until it is clearly out of it (MERGE_KEEP of the square's width past its side): a unit
     * on the border would else go from one group to the next and back, and both lights jump. Starts above the limit,
     * stops only well below it (MERGE_OFF), so a count at the limit does not switch it every frame.
     * (test keys: mshaders-test-mergeall - always; mshaders-test-nomerge - never; mshaders-test-mergecell - square size)
     */
    static final float MERGE_CELL = 32f, MERGE_KEEP = 0.35f, MERGE_OFF = 0.8f;
    /** Which square each unit was put in last, by unit id: (x of the square) << 16 | (y of the square), each in 16 bits. */
    private final IntIntMap unitCell = new IntIntMap();
    private final LongMap<float[]> groups = new LongMap<>();
    private final FloatSeq mergedData = new FloatSeq();
    private boolean merging;
    private long mergedFrame = -1;
    private int mergedSize = -1;
    /** This frame: how many unit lights were put into groups, and how many group lights they became (for the test kit). */
    public int mergedFrom, mergedInto, mergeSeen, mergeUnitsSeen, mergeRoom;

    /** Puts the lights of units packed together into one light each (see unitCell). @param room the places the base has */
    public void mergeUnits(int room, float cx, float cy, float hw, float hh){
        long frame = Core.graphics.getFrameId();
        if(frame == mergedFrame && data.size == mergedSize) return;
        if(frame != mergedFrame){
            mergedFrom = mergedInto = 0;
            groupIds.clear();
        }
        mergedFrame = frame;
        findUnits();
        float[] d = data.items;
        int n = data.size / stride, inView = 0, units = 0;
        for(int i = 0; i < n; i++){
            int o = i * stride;
            if(d[o + 8] != base || !seen(d, o, cx, cy, hw, hh)) continue;
            inView++;
            if(unitIds.containsKey(place(d[o], d[o + 1]))) units++;
        }
        boolean all = Core.settings.getBool("mshaders-test-mergeall", false);
        mergeSeen = inView;
        mergeUnitsSeen = units;
        mergeRoom = room;
        merging = !Core.settings.getBool("mshaders-test-nomerge", false) && (all || (merging ? inView >= room * MERGE_OFF : inView > room));
        if(!merging || units < 2){
            mergedSize = data.size;
            return;
        }
        float cell = Math.max(Core.settings.getInt("mshaders-test-mergecell", (int)MERGE_CELL), 4);
        // (now and then: the squares of units no longer about)
        if(unitCell.size > units * 4 + 256) unitCell.clear();
        groups.clear();
        for(int i = 0; i < n; i++){
            int o = i * stride;
            if(d[o + 8] != base || !seen(d, o, cx, cy, hw, hh)) continue;
            int p = place(d[o], d[o + 1]);
            if(!unitIds.containsKey(p)) continue;
            long key = groupKey(d, o, unitIds.get(p, 0), cell);
            float[] g = groups.get(key);
            if(g == null) groups.put(key, g = new float[15]);
            float w = Math.max(d[o + 2] * d[o + 6], 0.0001f), r = d[o + 2];
            // count, sum of weight, weighted x and y, largest radius, sum of opacity, weighted r g b, highest, box (10..13), widest unit
            if(g[0] == 0f){
                g[10] = g[12] = d[o];
                g[11] = g[13] = d[o + 1];
            }
            g[0]++;
            g[1] += w;
            g[2] += w * d[o];
            g[3] += w * d[o + 1];
            g[4] = Math.max(g[4], r);
            g[5] += d[o + 6];
            g[6] += w * d[o + 3];
            g[7] += w * d[o + 4];
            g[8] += w * d[o + 5];
            g[9] = Math.max(g[9], d[o + 7]);
            g[14] = Math.max(g[14], unitRadii.get(p, 0f));
            g[10] = Math.min(g[10], d[o]);
            g[11] = Math.min(g[11], d[o + 1]);
            g[12] = Math.max(g[12], d[o]);
            g[13] = Math.max(g[13], d[o + 1]);
        }
        mergedData.clear();
        for(int i = 0; i < n; i++){
            int o = i * stride;
            if(d[o + 8] == base && seen(d, o, cx, cy, hw, hh)){
                int p = place(d[o], d[o + 1]);
                if(unitIds.containsKey(p)){
                    float[] g = groups.get(groupKey(d, o, unitIds.get(p, 0), cell));
                    if(g != null && g[0] >= 2f) continue;
                }
            }
            mergedData.addAll(d, o, stride);
        }
        for(LongMap.Entry<float[]> e : groups){
            float[] g = e.value;
            if(g[0] < 2f) continue;
            float k = g[0], x = g[2] / g[1], y = g[3] / g[1];
            float height = g[9], widest = g[14];
            mergedData.add(x, y, g[4] * (float)Math.pow(k, 0.25));
            mergedData.add(g[6] / g[1], g[7] / g[1], g[8] / g[1], Math.min(g[5] / k * (float)Math.sqrt(k), 1f));
            mergedData.add(height, base);
            // (the group's name: its square, which it keeps while its units move about in it - see stableId)
            groupIds.put(place(x, y), (int)(e.key ^ (e.key >>> 32)) | 1);
            // the units of the group are not in the way of its light: it sits on a "unit" as wide as the group
            float spread = (float)Math.sqrt(Math.max(g[12] - x, x - g[10]) * Math.max(g[12] - x, x - g[10]) + Math.max(g[13] - y, y - g[11]) * Math.max(g[13] - y, y - g[11]));
            unitRadii.put(place(x, y), Math.min(spread + widest, 80f));
            mergedFrom += (int)k;
            mergedInto++;
        }
        data.clear();
        data.addAll(mergedData);
        mergedSize = data.size;
    }

    /**
     * Afterglow: the light of a shot or an effect does not go out the very frame its source is gone. The game drops a
     * shot's light the moment the shot hits (it is at full strength until then), and the lights of some effects end
     * while still bright - made stronger by "moving lights" they went out with a jump: the shot of a toxopid, a thorium
     * reactor blowing up, a corvus beam ("the light stays and then suddenly vanishes"). Each moving light of the last
     * frame that has no light like it near it now is kept a little longer, fading to nothing - quicker for small ones.
     * Called once a frame, after all lights are in and before they are picked (Scene.pickLights).
     */
    public void afterglow(){
        long frame = Core.graphics.getFrameId();
        if(frame == glowFrame || !capture) return;
        glowFrame = frame;
        float[] d = data.items;
        int n = data.size / stride;
        // this frame's moving lights, found once (the search below looked through every light of the frame for each one)
        shotRows.clear();
        for(int j = 0; j < n; j++) if(d[j * stride + 8] == shot) shotRows.add(j * stride);
        int[] rows = shotRows.items;
        // A crowd of them - a swarm's missiles: no afterglows. One going out among a hundred is not seen, and the search
        // is a hundred times a hundred. (And with the game slow, missiles fly further than the search reaches in a frame,
        // so all of them seemed to go out every frame: hundreds of afterglows on top, slower still - "17 fps".)
        boolean crowd = shotRows.size > 64 || prevShots.size / stride > 64;
        // how far a light may have moved since the last frame and still be the same one (a fast shot, a slow frame)
        float moved = 8f * Math.min(arc.util.Time.delta, 6f);
        // the lights of last frame that went: each becomes an afterglow
        float[] p = prevShots.items;
        for(int i = 0, m = crowd ? 0 : prevShots.size / stride; i < m; i++){
            int o = i * stride;
            float px = p[o], py = p[o + 1], pr = p[o + 2], reach = Math.max(12f, pr * 0.5f) + moved;
            boolean still = false;
            for(int j = 0; j < shotRows.size && !still; j++){
                int q = rows[j];
                float dx = d[q] - px, dy = d[q + 1] - py;
                if(dx * dx + dy * dy < reach * reach && Math.abs(d[q + 3] - p[o + 3]) + Math.abs(d[q + 4] - p[o + 4]) + Math.abs(d[q + 5] - p[o + 5]) < 0.5f) still = true;
            }
            if(still || glows.size / glowStride >= 128) continue;
            glows.add(px, py, pr, p[o + 3]);
            glows.add(p[o + 4], p[o + 5], p[o + 6], p[o + 7]);
            glows.add(arc.util.Time.time, Math.min(6f + pr * 0.06f, 22f));
        }
        // this frame's own moving lights, for the next frame
        prevShots.clear();
        for(int j = 0; j < shotRows.size; j++) prevShots.addAll(d, rows[j], stride);
        // the afterglows: fading, then gone
        float[] g = glows.items;
        int w = 0;
        for(int i = 0, m = glows.size / glowStride; i < m; i++){
            int o = i * glowStride;
            float k = (arc.util.Time.time - g[o + 8]) / g[o + 9];
            if(k >= 1f || k < 0f) continue;
            float left = (1f - k) * (1f - k);
            data.add(g[o], g[o + 1], g[o + 2] * (1f - 0.3f * k));
            data.add(g[o + 3], g[o + 4], g[o + 5], g[o + 6] * left);
            data.add(g[o + 7], shot);
            if(w != o) System.arraycopy(g, o, g, w, glowStride);
            w += glowStride;
        }
        glows.size = w;
    }

    private final FloatSeq prevShots = new FloatSeq(), glows = new FloatSeq();
    private final arc.struct.IntSeq shotRows = new arc.struct.IntSeq();
    private static final int glowStride = 10;
    private long glowFrame = -1;

    /** Shot lights in view above which they are only glow (plainShots), and below which they are lights again. */
    static final int SHOT_CROWD = 48, SHOT_CROWD_OFF = 36;
    private long shotPlainFrame = -1;
    private boolean shotCrowd;
    /** This frame: how many shot lights were painted as glow only (for the test kit). */
    public int shotsPlain;

    /**
     * A crowd of shot lights - a swarm's missiles, a hundred at once: each was a light of its own that casts shadows,
     * taking the places of the lights walked past the blocks. The light passes slowed to a crawl under them (squares
     * split, lights dropped and painted again square by square), and which lights got a place changed from frame to
     * frame - the shadows among the swarm flickered ("the shadows sparkle in the zenith test"). More than SHOT_CROWD in
     * view (until they are fewer than SHOT_CROWD_OFF again): they are glow only (the group plain) - each still where its
     * missile is, as bright, but casting no shadows and taking no place. One big shot among few stays a light. (Putting
     * those near one another together as one light was tried first: its middle jumped from frame to frame as missiles
     * flew in and out of its square, and its shadows with it.) Called once a frame, after the afterglow.
     */
    public void plainShots(float cx, float cy, float hw, float hh){
        long frame = Core.graphics.getFrameId();
        if(frame == shotPlainFrame) return;
        shotPlainFrame = frame;
        shotsPlain = 0;
        if(Core.settings.getBool("mshaders-test-noshotplain", false)){
            shotCrowd = false;
            return;
        }
        float[] d = data.items;
        int n = data.size / stride, inView = 0;
        for(int i = 0; i < n; i++){
            int o = i * stride;
            if(d[o + 8] == shot && seen(d, o, cx, cy, hw, hh)) inView++;
        }
        shotCrowd = shotCrowd ? inView >= SHOT_CROWD_OFF : inView > SHOT_CROWD;
        if(!shotCrowd) return;
        for(int i = 0; i < n; i++){
            int o = i * stride;
            if(d[o + 8] != shot) continue;
            d[o + 8] = plain;
            shotsPlain++;
        }
    }

        private static boolean seen(float[] d, int o, float cx, float cy, float hw, float hh){
        float reach = d[o + 2] * 2.8f;
        return Math.abs(d[o] - cx) < hw + reach && Math.abs(d[o + 1] - cy) < hh + reach;
    }

    /** The group of a unit's light: its square (kept from before while the unit is near it), its colour, up or not. */
    private long groupKey(float[] d, int o, int id, float cell){
        float x = d[o], y = d[o + 1];
        int gx = (int)Math.floor(x / cell), gy = (int)Math.floor(y / cell);
        int was = unitCell.get(id, Integer.MIN_VALUE);
        if(was != Integer.MIN_VALUE){
            int px = (short)(was >> 16), py = (short)was;
            float m = cell * MERGE_KEEP;
            if(x > px * cell - m && x < (px + 1) * cell + m && y > py * cell - m && y < (py + 1) * cell + m){
                gx = px;
                gy = py;
            }
        }
        unitCell.put(id, (gx & 0xffff) << 16 | (gy & 0xffff));
        float top = Math.max(d[o + 3], Math.max(d[o + 4], Math.max(d[o + 5], 0.001f)));
        int colour = Math.round(d[o + 3] / top * 4f) * 25 + Math.round(d[o + 4] / top * 4f) * 5 + Math.round(d[o + 5] / top * 4f);
        // (the height in steps of a quarter of a full flight: a unit landing and one up high stay apart)
        int up = Math.min((int)(d[o + 7] / (Scene.airLevel / 4f)), 15);
        return ((long)((gx & 0xffff) << 16 | (gy & 0xffff)) << 32) | ((long)colour << 4) | up;
    }

    /** The group lights of this frame, by place: the key of their group (stableId). */
    private final IntIntMap groupIds = new IntIntMap();
    /** (test key mshaders-test-nostableid: every light by its place, as before) */
    private boolean noStable;

    /**
     * A name for the light at that place that stays the same while what gives it moves: a unit's own glow by the unit,
     * a group of units (mergeUnits) by its square; 0 for any other light (it is known by its place, Scene.placeOf).
     * The lights of the frame are ranked, and the one that had a place last frame is kept a little ahead - known by
     * its place on the map, that never held for a unit in flight: a new place every frame. Among a swarm the lights
     * past the limit then took turns at the places with shadows, and the shadows of the walls about them blinked
     * ("the shadows sparkle when there are many units").
     */
    public int stableId(float x, float y){
        findUnits();
        if(noStable) return 0;
        int p = place(x, y);
        int g = groupIds.get(p, 0);
        if(g != 0) return g;
        if(!unitIds.containsKey(p)) return 0;
        int h = unitIds.get(p, 0) * 0x9e3779b1 + 0x7f4a7c15;
        return h == 0 ? 1 : h;
    }

    private static int place(float x, float y){
        return Float.floatToIntBits(x) * 31 + Float.floatToIntBits(y);
    }

    private void findUnits(){
        long frame = Core.graphics.getFrameId();
        if(frame == unitsFrame) return;
        unitsFrame = frame;
        noStable = Core.settings.getBool("mshaders-test-nostableid", false);
        unitsAt.clear();
        unitRadii.clear();
        unitIds.clear();
        for(Unit unit : Groups.unit){
            unitsAt.put(place(unit.x, unit.y), upOf(unit));
            unitRadii.put(place(unit.x, unit.y), unit.hitSize * 0.5f);
            unitIds.put(place(unit.x, unit.y), unit.id);
        }
    }

    /**
     * How far up a unit is: 0 = on the ground .. 1 = in full flight. A unit on legs carries its body - and the glow
     * under it - off the ground: a little below the body (UnitShades.lift), as a share of the height a unit in full
     * flight hangs at.
     */
    static float upOf(Unit unit){
        return unit instanceof Legsc legged && legged.legs().length > 0 ? Math.max(UnitShades.lift(unit.type, unit.hitSize) - 3f, 1f) / Scene.airLevel
            : unit.isFlying() ? Mathf.clamp(unit.elevation) : 0f;
    }

    /**
     * How high the shots of turrets and of units on the ground fly, in world units; 0 = on the ground, as the game has
     * them. Set by Scene every frame from the "light of shots: height" setting.
     * The game has no heights, yet its shots pass over every wall of their own side (and a turret behind three rows
     * of walls hits what stands in front of them) - they fly above the walls. Their light did not: reported at the
     * shot's place on the map, like a lamp standing there, it was cut off by each wall the shot crossed, a wedge of
     * shadow sweeping round behind every block on the way. (Asked for by the maker: "bullets, missiles and lasers go
     * over the walls anyway - lift them like the flying units? And a bullet could come down as it nears its range.")
     */
    public float shotLevel = 0f;

    /** The shots that are off the ground, by where each is in this frame. */
    private final IntMap<Bullet> shotsAt = new IntMap<>();
    /**
     * How high each shot was fired, by its id: above zero from a unit off the ground, below zero (the height, negated)
     * level from the ground, zero for a shot that is on the ground (firedAt).
     */
    private final IntFloatMap tops = new IntFloatMap();
    /**
     * Whether each shot started at what fired it (1) or somewhere else (0), by its id. Decided when a shot is first
     * seen and kept, the map of the frame before handing it on: a unit moves on while its shot is on the way.
     */
    private IntIntMap started = new IntIntMap(), startedBefore = new IntIntMap();
    private long shotsFrame = -1;
    /** A light lower than this is on the ground (world units): the light pass treats the two differently, and close to the ground the difference shows as a jump either way. */
    private static final float lowest = 2f;

    private void findShots(){
        long frame = Core.graphics.getFrameId();
        if(frame == shotsFrame) return;
        shotsFrame = frame;
        shotsAt.clear();
        tops.clear();
        IntIntMap swap = startedBefore;
        startedBefore = started;
        started = swap;
        started.clear();
        if(airHeight <= 0f && shotLevel <= 0f) return;
        for(Bullet b : Groups.bullet){
            int own = startedBefore.get(b.id, -1);
            if(own < 0) own = b.owner instanceof Posc at && b.owner instanceof mindustry.entities.Sized sized
                && Mathf.within(b.originX, b.originY, at.getX(), at.getY(), sized.hitSize() * 0.75f + 16f) ? 1 : 0;
            started.put(b.id, own);
            float top = firedAt(b, own == 1);
            if(top != 0f){
                tops.put(b.id, top);
                shotsAt.put(place(b.x, b.y), b);
            }
        }
    }

    /** The shot off the ground that is exactly at that place; null if there is none. */
    private Bullet shotAt(float x, float y){
        findShots();
        return shotsAt.isEmpty() ? null : shotsAt.get(place(x, y));
    }

    /**
     * How high a shot leaves what fired it, in world units (see tops for the sign).
     * From a unit off the ground: where the unit's own glow hangs. (A unit in flight had its glow up in the air and
     * its shots crawling along the ground under it - cut off by every wall the unit itself shone over.)
     * From a turret, or a unit on the ground or lower than that: shotLevel - but only a shot that starts at what fired
     * it. The pieces a shell bursts into belong to the turret as well, and those start where the shell came down: on
     * the ground ("own": did this one start at what fired it - see started).
     */
    private float firedAt(Bullet b, boolean own){
        float up = b.owner instanceof Unit unit ? upOf(unit) * airHeight : 0f;
        // (not for a unit that flies, however high that setting is put: its shots do not start above it)
        boolean flies = b.owner instanceof Unit flier && flier.isFlying();
        return own && !flies && shotLevel > up ? -shotLevel : up;
    }

    /** How high that shot was fired: the height, whichever way (tops). */
    private float muzzle(Bullet b){
        findShots();
        return Math.abs(tops.get(b.id, 0f));
    }

    /** Was that shot fired level from the ground (a turret, a unit on the ground) and not down from a unit in the air? */
    private boolean level(Bullet b){
        findShots();
        return tops.get(b.id, 0f) < 0f;
    }

    /**
     * Is that shot on its way to something in the air? One that cannot hit anything on the ground is, and so is one
     * whose unit or turret is, right now, aiming at something that flies (a unit: with the weapon the shot came from).
     * Fired from the air it stays at the height it was fired at; fired from the ground it climbs.
     */
    private static boolean staysUp(Bullet b){
        if(!b.type.collidesGround) return true;
        if(!b.type.collidesAir) return false;
        if(b.owner instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild turret) return turret.target instanceof Unit aimed && aimed.isFlying();
        if(!(b.owner instanceof Unit unit)) return false;
        for(mindustry.entities.units.WeaponMount mount : unit.mounts){
            if(mount.weapon.bullet == b.type && mount.target instanceof Unit aimed && aimed.isFlying()) return true;
        }
        return false;
    }

    /** The height a shot fired from the ground at something in the air climbs to: where the units in full flight hang. */
    private float ceilingOf(float from){
        return Math.max(airHeight > 0f ? airHeight : Scene.airLevel, from);
    }

    /**
     * How high a shot is right now, in world units. Nothing here is a real trajectory - it only has to look like one.
     * How far the shot has come ("done"): along the line from where it was fired to where it was aimed at, or how much
     * of its time is up, whichever is more (a bomb does not travel, it falls; a shot nobody aimed has only its time,
     * which is its range).
     *   - on its way to something in the air: fired from the air it stays up, fired from the ground it climbs to where
     *     the flying units hang;
     *   - fired down from a unit in the air: a straight line to the ground at where it was aimed at;
     *   - fired level from the ground: it flies on above the walls and sinks the faster the further it has come (as
     *     anything fired level does: by the square of the way), on the ground where it was aimed at;
     *   - lobbed (artillery: shots that hit nothing on their way and come down at the end): an arc on top of that,
     *     a fifth as high as the shot is far, at least one tile and at most six.
     */
    private float shotHeight(Bullet b){
        float top = muzzle(b);
        if(top <= 0f) return 0f;
        boolean level = level(b);
        if(!level && staysUp(b)) return top;
        float done = b.fin(), far = b.type.range;
        if(!(b.aimX == -1f && b.aimY == -1f)){
            float ax = b.aimX - b.originX, ay = b.aimY - b.originY, len2 = ax * ax + ay * ay;
            if(len2 > 64f){
                done = Math.max(done, ((b.x - b.originX) * ax + (b.y - b.originY) * ay) / len2);
                far = Mathf.sqrt(len2);
            }
        }
        done = Mathf.clamp(done);
        if(!level) return top * (1f - done);
        if(staysUp(b)) return Mathf.lerp(top, ceilingOf(top), done);
        if(b.type instanceof ArtilleryBulletType || (!b.type.collides && b.type.scaleLife)){
            return top * (1f - done) + Mathf.clamp(far * 0.2f, 8f, 48f) * 4f * done * (1f - done);
        }
        return top * (1f - done * done);
    }

    /** How high that shot is right now, in world units, for what is drawn of it (ShotShadows); 0 = on the ground. */
    public float shotHeightOf(Bullet b){
        float height = shotHeight(b);
        return height < lowest ? 0f : height;
    }

    /** The radius of the unit a light reported at that place sits on; 0 where no unit is. */
    public float unitRadiusAt(float x, float y){
        findUnits();
        return unitRadii.get(place(x, y), 0f);
    }

    /**
     * How high the light reported at that place hangs: airHeight times how far up the unit there is, or as high as the
     * shot there is on its way down from its unit; 0 where neither is.
     */
    private float heightOf(float x, float y){
        if(airHeight <= 0f && shotLevel <= 0f) return 0f;
        findUnits();
        int place = place(x, y);
        if(unitsAt.containsKey(place)) return unitsAt.get(place, 0f) * airHeight;
        Bullet shot = shotAt(x, y);
        if(shot == null) return 0f;
        float height = shotHeight(shot);
        return height < lowest ? 0f : height;
    }

    /**
     * Is that light one of a moving thing? The game does not say who reports a light, so it is told by where the light
     * is: a light exactly on the middle of a building is that building's own (lamps, cores, generators), one exactly
     * on a unit is the unit's own glow - everything else is a shot or an effect.
     */
    private boolean moves(float x, float y){
        Building build = Vars.world.buildWorld(x, y);
        if(build != null && Math.abs(build.x - x) < 0.01f && Math.abs(build.y - y) < 0.01f) return false;
        findUnits();
        return !unitsAt.containsKey(place(x, y));
    }

    /**
     * Is that light the glow of the ground itself - of the floor, of what lies on it, or of a rock standing there? The
     * game does not say who reports a light; such a light sits exactly on the middle of a tile without a building and
     * has the radius that tile's floor, overlay or block glows with (Block.drawEnvironmentLight).
     */
    private static boolean ofGround(float x, float y, float radius){
        Tile tile = Vars.world.tileWorld(x, y);
        if(tile == null || tile.build != null || tile.worldx() != x || tile.worldy() != y) return false;
        return glows(tile.floor(), radius) || glows(tile.overlay(), radius) || glows(tile.block(), radius);
    }

    /**
     * Is that light the glow of a glowing liquid in a pipe, router or tank (Building.drawLiquidLight: one light in the
     * middle of every such block)? Those are counted like glowing ground - painted plain, any number, not stopped by
     * blocks - instead of each pipe tile taking one of the few places of the lights walked past the blocks ("does
     * every pipe make a light? then judge it like lava"). A factory that holds such a liquid keeps its light.
     */
    private static boolean ofLiquid(float x, float y){
        Building build = Vars.world.buildWorld(x, y);
        if(build == null || build.liquids == null || !(build.block instanceof mindustry.world.blocks.liquid.LiquidBlock)) return false;
        if(Math.abs(build.x - x) > 0.01f || Math.abs(build.y - y) > 0.01f) return false;
        return build.liquids.current().lightColor.a > 0.001f;
    }

    private static boolean glows(Block block, float radius){
        return block != null && block.emitLight && block.lightRadius == radius;
    }

    /**
     * The colour used for the light of a shot in place of the one the game reports, found by the very Color object the
     * shot's type hands over (matchShots gives each such type an object of its own).
     */
    private static final java.util.IdentityHashMap<Color, Color> shotColors = new java.util.IdentityHashMap<>();

    /**
     * Gives the light of a shot the colour of the shot.
     *
     * The game picks the colour of a shot's light apart from the colour of the shot, and where the content says nothing
     * it is a fixed one: orange for every continuous laser (ContinuousLaserBulletType), white for every continuous
     * flame, a pale yellow for every plain bullet (BulletType.lightColor = Pal.powerLight). So the green laser of a
     * vela threw orange light. In the game that hardly shows - its lighting only takes darkness away - but here the
     * colour of a light is seen: on the ground, and on the faces of normal-mapped blocks.
     *
     * For every kind of shot whose light colour is one of those fixed ones and whose own colour is clearly another
     * (more than 25 degrees of hue away, or the light is white and the shot is not): the type gets a Color object of
     * its own with the same value - so the game itself draws exactly what it drew - and while the mod is listening,
     * a light reported with that object is given the shot's colour instead (ownColor).
     * @return how many kinds of shots were matched
     */
    static int matchShots(){
        int matched = 0;
        for(BulletType type : Vars.content.bullets()){
            Color given = type.lightColor;
            // any other colour was chosen by whoever made the shot
            if(given != Pal.powerLight && given != Color.orange && given != Color.white) continue;
            Color own = type instanceof ContinuousLaserBulletType l && l.colors.length > 0 ? l.colors[Math.max(l.colors.length - 2, 0)]
                : type instanceof ContinuousFlameBulletType f && f.colors.length > 0 ? f.colors[Math.max(f.colors.length - 2, 0)]
                : type instanceof LightningBulletType ? type.lightningColor
                : type instanceof BasicBulletType b ? b.backColor : null;
            if(own == null || !differs(given, own)) continue;
            Color key = given.cpy();
            type.lightColor = key;
            shotColors.put(key, new Color(Mathf.clamp(own.r), Mathf.clamp(own.g), Mathf.clamp(own.b), 1f));
            matched++;
        }
        return matched;
    }

    /** Is the colour of that shot clearly another than that of its light? */
    private static boolean differs(Color light, Color shot){
        float shotHue = hue(shot), lightHue = hue(light);
        if(shotHue < 0f) return false;   // a white or grey shot: any light will do
        if(lightHue < 0f) return true;
        float apart = Math.abs(shotHue - lightHue);
        return Math.min(apart, 360f - apart) > 25f;
    }

    /** Hue in degrees, or -1 for a colour with (almost) none. */
    private static float hue(Color c){
        float max = Math.max(c.r, Math.max(c.g, c.b)), min = Math.min(c.r, Math.min(c.g, c.b)), d = max - min;
        if(max <= 0f || d / max < 0.25f) return -1f;
        float h = max == c.r ? (c.g - c.b) / d : max == c.g ? (c.b - c.r) / d + 2f : (c.r - c.g) / d + 4f;
        return (h * 60f + 360f) % 360f;
    }

    /** Colours lasers are drawn in, as objects that stay as they are (a light keeps the object it was reported with until it is drawn). */
    private final IntMap<Color> laserColors = new IntMap<>();

    /** The colour the sprite batch is drawing with right now, in 32 steps per channel; "else" if that is next to black. */
    private Color drawnColor(Color otherwise){
        Color now = Draw.getColor();
        if(Math.max(now.r, Math.max(now.g, now.b)) < 0.15f) return otherwise;
        int key = (int)(Mathf.clamp(now.r) * 31f + 0.5f) << 10 | (int)(Mathf.clamp(now.g) * 31f + 0.5f) << 5 | (int)(Mathf.clamp(now.b) * 31f + 0.5f);
        Color kept = laserColors.get(key);
        if(kept == null) laserColors.put(key, kept = new Color((key >> 10) / 31f, (key >> 5 & 31) / 31f, (key & 31) / 31f, 1f));
        return kept;
    }

    /** The colour a light reported with that Color object is given while the mod is listening: the shot's own (matchShots), else the same. */
    private Color ownColor(Color reported){
        if(!capture || shotColors.isEmpty()) return reported;
        Color own = shotColors.get(reported);
        return own != null ? own : reported;
    }

    /**
     * How much stronger the purple glow of an exploding thorium reactor is made (asked for: "about ten times").
     * The explosion (Fx.reactorExplosion) is some eighty puffs of smoke that drift outwards for eight seconds, each
     * with a small purple light of its own (Pal.reactorPurple, handed over as that very object - nothing else in the
     * game lights with it). Like every light made stronger here: k times the opacity (up to 1) and sqrt(k) times the
     * radius.
     * The number is the setting "ReactorFUNvalue" (ShaderMod.reactorFun), ten until somebody changes it - and nobody
     * can before a reactor has blown up in front of them: the first time these lights are seen, the setting appears.
     */
    private float reactorBoost = 10f;
    /**
     * The colour that glow is given. The game's is a pale lilac (Pal.reactorPurple, bf92f9); made strong it lit the
     * ground more white and pink than purple. Each part squared over the largest - the same deepening the glow of
     * lava got (Scene.deep) - gives about 9356f9: the blue stays, red and green fall back.
     */
    private static final Color reactorColor = deepened(Pal.reactorPurple);

    private static Color deepened(Color c){
        float top = Math.max(Math.max(c.r, c.g), Math.max(c.b, 0.001f));
        return new Color(c.r * c.r / top, c.g * c.g / top, c.b * c.b / top, 1f);
    }
    /**
     * Of those puffs only every fourth is taken as a light. Made this strong, all eighty would take every place under
     * the light limit for eight seconds, and the lamps of the base around the reactor would go out; at three times the
     * radius the lights of the puffs overlap so far that a quarter of them floods the same ground.
     */
    private static final int reactorEvery = 4;
    private long reactorFrame = -1;
    private int reactorSeen;

    /**
     * A light that is only glow: recorded with the group {@link #plain}, so it never takes one of the places of the lights
     * walked to past the blocks and is always painted as a plain round light (Scene.paintPlain on bright maps,
     * drawGameLighting on dark ones) - as the game itself would draw it. (PowerLines: the glow of every power line.)
     */
    public void addPlain(float x, float y, float radius, Color color, float opacity){
        if(muted) return;
        if(!capture){
            add(x, y, radius, color, opacity);
            return;
        }
        record(x, y, radius, ownColor(color), opacity, 0f, plain);
        if(gameLighting() && !takeover) super.add(x, y, radius, color, opacity);
    }

    @Override
    public void add(float x, float y, float radius, Color color, float opacity){
        if(muted) return;
        if(capture && color == Pal.reactorPurple){
            long frame = Core.graphics.getFrameId();
            if(frame != reactorFrame){
                reactorFrame = frame;
                reactorSeen = 0;
                reactorBoost = Math.max(Core.settings.getInt(ShaderMod.reactorFun, 10), 1);
                if(!Core.settings.getBool(ShaderMod.reactorFound, false)) ShaderMod.foundReactor();
            }
            // the same puffs every frame: the effect goes through them in the same order
            if(reactorSeen++ % reactorEvery != 0){
                if(gameLighting() && !takeover) super.add(x, y, radius, color, opacity);
                return;
            }
            radius *= Mathf.sqrt(reactorBoost);
            opacity = Math.min(opacity * reactorBoost, 1f);
            color = reactorColor;
        }
        color = ownColor(color);
        if(capture && (ofGround(x, y, radius) || ofLiquid(x, y))){
            // kept apart from the light sources: a lake of slag is hundreds of these (see ground)
            if(radius > 0f && opacity > 0f){
                ground.add(x, y, radius, color.r);
                ground.add(color.g, color.b, opacity);
            }
            if(gameLighting() && !takeover) super.add(x, y, radius, color, opacity);
            return;
        }
        // (asked only while the lights are taken: finding the units costs a walk over them once a frame)
        boolean moves = capture && moves(x, y);
        if(moving != 1f && moves){
            radius *= Mathf.sqrt(moving);
            opacity = Math.min(opacity * moving, 1f);
        }
        record(x, y, radius, color, opacity, capture ? Math.max(heightOf(x, y), lampAt(x, y)) : 0f, moves ? shot : base);
        if(gameLighting() && !takeover) super.add(x, y, radius, color, opacity);
    }

    /** How high the lamp whose light this is hangs (LampHeights): 0 when no lamp stands right there. */
    private static float lampAt(float x, float y){
        if(Vars.world == null) return 0f;
        mindustry.gen.Building b = Vars.world.buildWorld(x, y);
        return b != null && b.x == x && b.y == y ? LampHeights.of(b) : 0f;
    }

    /**
     * A light that hangs that high above the ground (world units), whoever reports it: the glow of a shield's dome
     * (Shields). On the ground in its middle, the blocks under the dome threw long shadows out from its centre.
     */
    public void addAt(float x, float y, float radius, Color color, float opacity, float height){
        color = ownColor(color);
        record(x, y, radius, color, opacity, height, base);
        if(gameLighting() && !takeover) super.add(x, y, radius, color, opacity);
    }

    @Override
    public void add(float x, float y, TextureRegion region, float rotation, Color color, float opacity){
        if(muted) return;
        // sprite-shaped light. Without the lighting rule it is recorded as a circle about as large as the sprite
        // (4 texture pixels = 1 world unit); with it, the game's own drawing below is used (it ends up in add(Runnable)).
        if(!gameLighting()) record(x, y, Math.max(region.width * Draw.xscl, region.height * Draw.yscl) / 8f, color, opacity, 0f, capture && moves(x, y) ? shot : base);
        else super.add(x, y, region, rotation, color, opacity);
    }

    @Override
    public void line(float x, float y, float x2, float y2, float stroke, Color tint, float alpha){
        if(muted) return;
        tint = ownColor(tint);
        // The light of a laser sprite (Drawf.laser: sap lasers, repair and mining beams, tractor beams, the lines between
        // power nodes) is always the same: 30 wide, orange, 0.3 (Drawf.light(x, y, x2, y2)) - whatever colour the laser is
        // drawn in. That colour is still set while the light is reported: the light takes it.
        if(capture && tint == Color.orange && stroke == 30f && alpha == 0.3f) tint = drawnColor(tint);
        // beam light. Without the lighting rule it is recorded as a few circles along the beam; with it, the game's own
        // drawing below is used (it ends up in add(Runnable)).
        // The glowing lines between power nodes are beams to the game too, but they belong to the base: a line that
        // both starts and ends on a building with power.
        boolean powerLine = false;
        if(capture){
            Building from = Vars.world.buildWorld(x, y), to = Vars.world.buildWorld(x2, y2);
            powerLine = from != null && to != null && from != to && from.block.hasPower && to.block.hasPower;
        }
        if(moving != 1f){
            // Beams of weapons, drills and mining units are made stronger like the shots; power lines are left as they are.
            if(!powerLine){
                stroke *= Mathf.sqrt(moving);
                alpha = Math.min(alpha * moving, 1f);
            }
        }
        if(!gameLighting() && powerLine && plainBeams){
            // A power line: kept apart as one line of glow (Scene.paintPlain), as the game draws it on dark maps.
            // Recorded as up to six round lights along it, a big base filled the light limit with them (597 of 787
            // lights in the menu's engage scene) - and painted all, those circles overlapped so far that the base
            // washed out white.
            if(capture){
                beams.add(x, y, x2);
                beams.add(y2, stroke * 0.75f, tint.r);
                beams.add(tint.g, tint.b, alpha);
            }
        }else if(!gameLighting()){
            // the beam of a shot fired by a unit off the ground starts at that unit's height and slants down to the
            // ground at its far end (or stays up: staysUp); one fired from the ground runs level above the walls all
            // its length (or climbs to what flies)
            Bullet shot = capture && (airHeight > 0f || shotLevel > 0f) ? shotAt(x, y) : null;
            float from = shot == null ? 0f : muzzle(shot);
            float to = shot == null ? 0f : level(shot) ? (staysUp(shot) ? ceilingOf(from) : from) : staysUp(shot) ? from : 0f;
            int n = Mathf.clamp((int)(Mathf.dst(x, y, x2, y2) / Math.max(stroke, 8f)) + 1, 1, 6);
            for(int i = 0; i < n; i++){
                float f = n == 1 ? 0.5f : i / (float)(n - 1), height = Mathf.lerp(from, to, f);
                record(Mathf.lerp(x, x2, f), Mathf.lerp(y, y2, f), stroke * 1.5f, tint, alpha, height < lowest ? 0f : height, powerLine ? LightTap.base : LightTap.shot);
            }
        }else{
            super.line(x, y, x2, y2, stroke, tint, alpha);
        }
    }

    /** Called by Renderer.draw() at Layer.light, only on maps with the lighting rule. */
    @Override
    public void draw(){
        if(takeover && scene != null){
            Clock.begin("gamelight");
            try{
                scene.drawGameLighting(extras);
            }finally{
                extras.clear();
                Clock.end();
            }
        }else{
            extras.clear();
            super.draw();
        }
    }
}
