package mshaders;

import arc.*;
import arc.audio.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.entities.Effect.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;

/**
 * Point defence shooting a shot down: the segment block, and the point defence mounts of oxynoe, aegires and cleroi.
 * The game draws it as a thin line that fades (Fx.pointBeam) and a small ring where the shot was (Fx.pointHit) - gone
 * almost before it is seen (the maker: "the special abilities of units - start with the interception").
 *
 * Here the beam is drawn anew: at first a thick, white-hot snap with a bead of light racing from the mount to the shot,
 * a cool glow round it inside the range the game blooms, then a thin core that fades. Where the shot was: a flash that
 * lights the ground for a moment (a light that throws short shadows), sparks that fly on away from the mount - the shot
 * torn apart, its pieces keeping its way - and a few dark bits of it. The ring the game draws there stays.
 * Many at once (aegires' four mounts, a line of segments under a swarm) each weaker (Crowd).
 */
public class Intercepts{
    private static final Crowd crowd = new Crowd(30f);
    private static final Color tmp = new Color(), tmp2 = new Color(), halo = new Color(0.62f, 0.86f, 1f, 1f), hot = new Color(1f, 0.78f, 0.45f, 1f);
    /** How strong each beam is drawn, by effect id (taken when it is first drawn). */
    private static final arc.struct.IntFloatMap dims = new arc.struct.IntFloatMap(), borns = new arc.struct.IntFloatMap();
    public static int seen;

    static boolean on(){
        return Core.settings.getBool(ShaderMod.interceptsOn, true);
    }

    public static boolean install(){
        try{
            Cons<EffectContainer> beam = Fx.pointBeam.renderer;
            Fx.pointBeam.renderer = e -> {
                if(on() && e.data instanceof Position target){
                    if(sliced(e)) slash(e, target);
                    else draw(e, target);
                }
                else beam.get(e);
            };
            // (drawn as far out as the beam reaches: the game clips an effect by its place, the mount, at its clip distance)
            Fx.pointBeam.clip = Math.max(Fx.pointBeam.clip, 400f);
            // the game's ring where a shot is shot down: not where it was cut instead (the maker: "no explosion on a cut")
            Cons<EffectContainer> hit = Fx.pointHit.renderer;
            Fx.pointHit.renderer = e -> {
                if(!on() || !cutHere(e)) hit.get(e);
            };
            Events.run(Trigger.draw, Intercepts::drawSlices);
            // the sword's sound (the maker's own mix of royalty-free blade sounds): only where a shot is cut
            if(!Vars.headless){
                try{
                    var file = Vars.tree.get("sounds/mshaders-slice.wav");
                    if(file.exists()) sliceSound = new Sound(file);
                }catch(Throwable t){
                    Log.err("[mshaders] the sword's sound did not load", t);
                }
            }
            Events.run(Trigger.update, Intercepts::rememberShots);
            Events.on(ResetEvent.class, e -> slices = 0);
            return true;
        }catch(Throwable t){
            Log.err("[mshaders] the point defence beam is left as it is", t);
            return false;
        }
    }

    private static float dimOf(EffectContainer e){
        float d = dims.get(e.id, -1f);
        if(d < 0f){
            // (forget only beams long gone: clearing all would re-count the ones still on screen in the crowd)
            if(dims.size > 512){
                float old = Time.time - Fx.pointBeam.lifetime - 10f;
                for(int id : dims.keys().toArray().toArray()) if(borns.get(id, 0f) < old){ dims.remove(id, 0f); borns.remove(id, 0f); }
            }
            borns.put(e.id, Time.time);
            crowd.add();
            d = Core.settings.getBool("mshaders-test-nointerceptcrowd", false) ? 1f : crowd.strength();
            dims.put(e.id, d);
            seen++;
            if(Core.settings.getBool("mshaders-test-interceptlog", false)) Log.info("[mshaders] intercept #@ strength @", seen, d);
        }
        return d;
    }

    private static void draw(EffectContainer e, Position target){
        float x = e.x, y = e.y, tx = target.getX(), ty = target.getY();
        float len = Mathf.dst(x, y, tx, ty);
        if(len < 0.5f) return;
        float dim = dimOf(e);
        float age = e.time, life = e.lifetime, fout = 1f - age / life;
        float ang = Angles.angle(x, y, tx, ty), dx = (tx - x) / len, dy = (ty - y) / len, nx = -dy, ny = dx;
        Color c = e.color;
        float z = Draw.z();

        // the light the game gives the beam (a line of light along it), as it was
        Drawf.light(x, y, tx, ty, 20f, c, 0.6f * fout);

        // (inside the range the game blooms - Layer.bullet .. Layer.effect - so the bright parts glow further)
        Draw.z(Layer.effect - 0.016f);
        Draw.blend(Blending.additive);
        // the snap: thick and white-hot for the first few ticks, then a thin core fading out
        float snap = Mathf.clamp(1f - age / 4f);
        // (the game blooms this range: at first it was 3 wide with a glow 8 out, and a segment under fire - several shots a
        // second - drew one white smear after another)
        float core = (0.7f + 1.5f * snap * snap) * (0.6f + 0.4f * dim);
        float glowW = (2.5f + 3f * snap) * (0.6f + 0.4f * dim);
        float fade = (float)Math.pow(fout, 1.6f);
        // the glow round it: soft on both sides, cool blue-white
        tmp.set(c).mul(halo).a(Mathf.clamp(0.3f * fade * dim * dim));
        tmp2.set(tmp).a(0f);
        band(x, y, tx, ty, nx, ny, 0f, glowW, tmp, tmp2);
        // the core: white, a little tapered towards the shot
        tmp.set(Color.white).lerp(c, 0.25f).a(Mathf.clamp(fade * (0.75f + 0.25f * dim)));
        tmp2.set(tmp).a(Mathf.clamp(tmp.a * 0.55f));
        float cf = tmp.toFloatBits(), cf2 = tmp2.toFloatBits();
        float w0 = core * 0.5f, w1 = core * 0.32f;
        Fill.quad(x + nx * w0, y + ny * w0, cf, tx + nx * w1, ty + ny * w1, cf2, tx - nx * w1, ty - ny * w1, cf2, x - nx * w0, y - ny * w0, cf);
        // a bead of light racing from the mount to the shot (the first three ticks), a short streak behind it
        if(age < 3.5f){
            float u = Mathf.clamp(age / 3f), along = len * u;
            float bx = x + dx * along, by = y + dy * along;
            float back = Math.min(along, 10f + len * 0.15f);
            tmp.set(Color.white).a(Mathf.clamp(1.1f * dim));
            tmp2.set(halo).a(0f);
            Fill.light(bx, by, 10, 3.2f + 1.5f * dim, tmp, tmp2);
            float hw = 1.3f;
            Fill.quad(bx + nx * hw, by + ny * hw, tmp.toFloatBits(), bx - dx * back, by - dy * back, tmp2.toFloatBits(),
                bx - dx * back, by - dy * back, tmp2.toFloatBits(), bx - nx * hw, by - ny * hw, tmp.toFloatBits());
        }
        // where it leaves the mount: a small hot spot for a moment
        if(age < 6f){
            float m = 1f - age / 6f;
            tmp.set(Color.white).lerp(halo, 0.3f).a(Mathf.clamp(0.8f * m * dim * dim));
            Fill.light(x, y, 10, 2.5f + 3f * m, tmp, tmp2.set(halo).a(0f));
        }

        // where the shot was: a flash, sparks flying on, bits of it
        float hitAge = age - 2.5f;
        if(hitAge >= 0f){
            float k = Mathf.clamp(hitAge / 12f);
            float flash = (1f - k) * (1f - k);
            if(flash > 0.01f){
                tmp.set(Color.white).a(Mathf.clamp(0.95f * flash * dim));
                tmp2.set(hot).a(0f);
                Fill.light(tx, ty, 12, 4f + 7f * k * (0.7f + 0.3f * dim), tmp, tmp2);
                tmp.set(hot).a(Mathf.clamp(0.35f * flash * dim));
                Fill.light(tx, ty, 12, 9f + 9f * k, tmp, tmp2.set(hot).a(0f));
            }
            // sparks: the shot's pieces keep going the way it was hit - away from the mount, spread out
            long seed = e.id * 7919L;
            int sparks = 6 + (int)(3 * dim);
            float sk = Mathf.clamp(hitAge / 14f);
            if(sk < 1f){
                for(int i = 0; i < sparks; i++){
                    float spread = (Mathf.randomSeed(seed + i) - 0.5f) * 150f;
                    float a = ang + spread;
                    float speed = 9f + 16f * Mathf.randomSeed(seed + 50 + i);
                    float dist = speed * (1f - (1f - sk) * (1f - sk));
                    float sx = tx + Angles.trnsx(a, dist), sy = ty + Angles.trnsy(a, dist);
                    float tail = 2f + 5f * (1f - sk);
                    float ex = sx - Angles.trnsx(a, tail), ey = sy - Angles.trnsy(a, tail);
                    float alpha = Mathf.clamp((1f - sk) * 1.2f * dim);
                    // white-hot, cooling to orange as they fly
                    tmp.set(Color.white).lerp(hot, sk).a(alpha);
                    tmp2.set(hot).a(0f);
                    float pnx = -Angles.trnsy(a, 1f), pny = Angles.trnsx(a, 1f), w = 0.55f;
                    Fill.quad(sx + pnx * w, sy + pny * w, tmp.toFloatBits(), sx - pnx * w, sy - pny * w, tmp.toFloatBits(),
                        ex, ey, tmp2.toFloatBits(), ex, ey, tmp2.toFloatBits());
                }
            }
        }
        Draw.blend(Blending.normal);
        // bits of the shot: a few dark specks flung out, tumbling, gone in a moment
        if(hitAge >= 0f && hitAge < 18f){
            float k = hitAge / 18f;
            long seed = e.id * 104729L;
            Draw.z(Layer.bullet - 0.02f);
            for(int i = 0; i < 3; i++){
                float a = ang + (Mathf.randomSeed(seed + i) - 0.5f) * 110f;
                float dist = (6f + 10f * Mathf.randomSeed(seed + 9 + i)) * (1f - (1f - k) * (1f - k));
                float s = 0.9f + 0.6f * Mathf.randomSeed(seed + 20 + i);
                Draw.color(0.16f, 0.15f, 0.14f, Mathf.clamp((1f - k) * 0.9f * dim));
                Fill.square(tx + Angles.trnsx(a, dist), ty + Angles.trnsy(a, dist), s, k * 540f * (i % 2 == 0 ? 1f : -1f) + i * 40f);
            }
        }
        Draw.reset();
        Draw.z(z);

        // the flash lights the ground round the shot for a moment (and throws short shadows on a dark map)
        if(hitAge >= 0f && hitAge < 8f && Vars.renderer.lights instanceof LightTap tap){
            float fl = 1f - hitAge / 8f;
            tap.addAt(tx, ty, (26f + 14f * dim) * (0.7f + 0.3f * fl), tmp.set(Color.white).lerp(hot, 1f - fl), Mathf.clamp(fl * fl * 0.75f * dim), 0f);
        }
    }

    // ---- the easter egg: now and then the shot is not shot down but cut in two, as with a sword in an anime ----

    /** One interception in a thousand (the maker); once seen, a switch in the settings makes every one a cut. */
    private static final float SLICE_CHANCE = 1f / 1000f, SLICE_LIFE = 50f, SLICE_HOLD = 6f;
    /** Cuts going on: x, y, way the shot flew, angle of the cut, time cut, seed. */
    /** Cuts going on: x, y, way the shot flew, angle of the cut, time cut, seed, the angle its sprite was drawn at, its width and height (0: not drawn in halves). */
    private static final int SLICE_MAX = 24, SLICE_STRIDE = 9;
    private static final BulletType[] cutTypes = new BulletType[SLICE_MAX];
    /** Below this (world units, the narrow side) a shot is too thin to show cut in two - scepter's needles split down their length were a heap of sticks (the maker) - only the slash and the glint. Fortress 14, hail 11, ripple 12+, scepter's big gun 11 are cut; its small guns 4.5, zenith 8, dagger 7 are not. */
    private static final float SLICE_MIN_SIZE = 10f;

    /**
     * The shots there were as this frame began (x, y, flight angle, drawn angle, width, height), and their kinds: the beam
     * only says where it hit, and by the time it is drawn the shot it hit is gone - here is what it looked like.
     */
    private static final arc.struct.FloatSeq shots = new arc.struct.FloatSeq();
    private static final arc.struct.Seq<BulletType> shotTypes = new arc.struct.Seq<>();

    private static void rememberShots(){
        shots.clear();
        shotTypes.clear();
        if(!on() || Vars.state.isMenu()) return;
        Groups.bullet.each(b -> {
            if(b.type == null || !b.type.hittable) return;
            float w = 0f, h = 0f, drawn = b.rotation() - 90f;
            if(b.type instanceof BasicBulletType t && t.backRegion != null && t.backRegion.found()){
                float shrink = t.shrinkInterp.apply(b.fout());
                h = t.height * ((1f - t.shrinkY) + t.shrinkY * shrink);
                w = t.width * ((1f - t.shrinkX) + t.shrinkX * shrink);
                drawn += (t.spin != 0f ? Mathf.randomSeed(b.id, 360f) + b.time * t.spin : 0f) + t.rotationOffset;
            }
            shots.add(b.x, b.y, b.rotation(), drawn);
            shots.add(w, h);
            shotTypes.add(b.type);
        });
    }
    private static final float[] cuts = new float[SLICE_MAX * SLICE_STRIDE];
    private static int slices;
    private static final arc.struct.IntSet cutIds = new arc.struct.IntSet();

    /** Ring ids already drawn once (on its first frame the cut may not have been taken yet: the beam may come later in the frame). */
    private static final arc.struct.IntSet hitsSeen = new arc.struct.IntSet();

    /**
     * Whether a ring of the game's is where a shot was just cut. Its first frame is left out in any case (a tick, not
     * seen): the beam that cut may be drawn after it in the same frame; by the next, the cut is known.
     */
    private static boolean cutHere(EffectContainer e){
        float made = Time.time - e.time;
        for(int i = 0; i < slices; i++){
            int o = i * SLICE_STRIDE;
            if(Math.abs(cuts[o + 4] - made) < 3f && Mathf.dst2(cuts[o], cuts[o + 1], e.x, e.y) < 16f) return true;
        }
        if(!hitsSeen.contains(e.id)){
            if(hitsSeen.size > 256) hitsSeen.clear();
            hitsSeen.add(e.id);
            return true;
        }
        return false;
    }

    private static Sound sliceSound;
    /** When the sword was last heard: no closer than this (a line of segments with the switch on would ring on and on). */
    private static float lastShing = -999f;
    public static int shings;

    private static void shing(float x, float y, long seed){
        if(sliceSound == null || Time.time - lastShing < 6f) return;
        lastShing = Time.time;
        shings++;
        // (a little higher or lower each time, so many in a row do not sound like one sample)
        sliceSound.at(x, y, 0.92f + Mathf.randomSeed(seed, 0.16f), 0.8f);
        if(Core.settings.getBool("mshaders-test-interceptlog", false)) Log.info("[mshaders] shing #@ at @,@", shings, (int)x, (int)y);
    }

    private static boolean sliced(EffectContainer e){
        return Core.settings.getBool("mshaders-test-slice", false)
            || (Core.settings.getBool(ShaderMod.slicesOn, false) && Core.settings.getBool(ShaderMod.slicesFound, false))
            || Mathf.randomSeed(e.id * 31L + 7L) < SLICE_CHANCE;
    }

    /** Instead of the beam: only a faint streak where the "blade" went, the cut itself is drawn by drawSlices. */
    private static void slash(EffectContainer e, Position target){
        float x = e.x, y = e.y, tx = target.getX(), ty = target.getY();
        float len = Mathf.dst(x, y, tx, ty);
        if(len < 0.5f) return;
        float ang = Angles.angle(x, y, tx, ty);
        if(!cutIds.contains(e.id)){
            if(cutIds.size > 256) cutIds.clear(); // (the cut is taken on the first frame only; an old id seen again just adds no second cut once its beam is past its first frame)
            cutIds.add(e.id);
            if(e.time < 2f && !Core.settings.getBool(ShaderMod.slicesFound, false) && !Core.settings.getBool("mshaders-test-slice", false)) ShaderMod.foundSlice();
            if(e.time < 2f){
                shing(tx, ty, e.id * 5L);
                // the shot it hit, as it was when this frame began (the nearest there, within a step of its flight)
                int best = -1;
                float bestD = 18f * 18f;
                for(int i = 0; i < shotTypes.size; i++){
                    float d = Mathf.dst2(shots.items[i * 6], shots.items[i * 6 + 1], tx, ty);
                    if(d < bestD){ bestD = d; best = i; }
                }
                // (judged by the shot's own size, not as it is shrunk in flight: scepter's big gun, 11 wide, was 9.7 one
                // moment and 10.4 the next)
                boolean big = best >= 0 && shotTypes.get(best) instanceof BasicBulletType bt && Math.min(bt.width, bt.height) >= SLICE_MIN_SIZE;
                if(Core.settings.getBool("mshaders-test-interceptlog", false)) Log.info("[mshaders] cut @: @ x @ -> halves @", best >= 0 ? shotTypes.get(best) : "?", best >= 0 ? shots.items[best * 6 + 4] : 0f, best >= 0 ? shots.items[best * 6 + 5] : 0f, big);
                if(big){
                    // cut at any angle (the maker: all cut the same way looked odd): the halves come apart across the
                    // cut and fly on the shot's way
                    float way = shots.items[best * 6 + 2], drawn = shots.items[best * 6 + 3];
                    addCut(tx, ty, way, drawn + Mathf.randomSeed(e.id * 17L, 180f), Time.time - e.time, e.id, drawn, shots.items[best * 6 + 4], shots.items[best * 6 + 5], shotTypes.get(best));
                }else{
                    // not known, or too small to see in two: the slash and the glint alone
                    addCut(tx, ty, ang, ang + 90f + (Mathf.randomSeed(e.id * 13L) - 0.5f) * 60f, Time.time - e.time, e.id, 0f, 0f, 0f, null);
                }
            }
        }
        // the afterimage of the blade's way: very faint, gone in a few ticks
        if(e.time < 5f){
            float a = 1f - e.time / 5f, dx = (tx - x) / len, dy = (ty - y) / len, nx = -dy * 0.5f, ny = dx * 0.5f;
            float z = Draw.z();
            Draw.z(Layer.effect - 0.016f);
            Draw.blend(Blending.additive);
            tmp.set(Color.white).lerp(halo, 0.5f).a(0.22f * a);
            tmp2.set(tmp).a(0f);
            float c0 = tmp2.toFloatBits(), c1 = tmp.toFloatBits();
            Fill.quad(x + nx, y + ny, c0, tx + nx, ty + ny, c1, tx - nx, ty - ny, c1, x - nx, y - ny, c0);
            Draw.blend(Blending.normal);
            Draw.reset();
            Draw.z(z);
        }
    }

    private static void addCut(float x, float y, float way, float cut, float at, int seed, float drawn, float w, float h, BulletType type){
        if(slices >= SLICE_MAX){ // the oldest goes
            System.arraycopy(cuts, SLICE_STRIDE, cuts, 0, (SLICE_MAX - 1) * SLICE_STRIDE);
            System.arraycopy(cutTypes, 1, cutTypes, 0, SLICE_MAX - 1);
            slices = SLICE_MAX - 1;
        }
        int n = slices++, o = n * SLICE_STRIDE;
        cuts[o] = x; cuts[o + 1] = y; cuts[o + 2] = way; cuts[o + 3] = cut; cuts[o + 4] = at; cuts[o + 5] = seed;
        cuts[o + 6] = drawn; cuts[o + 7] = w; cuts[o + 8] = h;
        cutTypes[n] = type;
    }

    private static void drawSlices(){
        if(slices == 0) return;
        float z = Draw.z();
        for(int i = 0; i < slices; i++){
            int o = i * SLICE_STRIDE;
            float t = Time.time - cuts[o + 4];
            if(t > SLICE_LIFE || t < -1f){
                System.arraycopy(cuts, o + SLICE_STRIDE, cuts, o, (slices - i - 1) * SLICE_STRIDE);
                System.arraycopy(cutTypes, i + 1, cutTypes, i, slices - i - 1);
                cutTypes[--slices] = null;
                i--;
                continue;
            }
            float x = cuts[o], y = cuts[o + 1];
            if(!Core.camera.bounds(Tmp.r1).grow(80f).contains(x, y)) continue;
            drawCut(x, y, cuts[o + 2], cuts[o + 3], Math.max(t, 0f), (long)cuts[o + 5], cuts[o + 6], cuts[o + 7], cuts[o + 8], cutTypes[i]);
        }
        Draw.blend(Blending.normal);
        Draw.reset();
        Draw.z(z);
    }

    private static void drawCut(float x, float y, float way, float cut, float t, long seed, float drawn, float w, float h, BulletType type){
        float cx = Angles.trnsx(cut, 1f), cy = Angles.trnsy(cut, 1f), nx = -cy, ny = cx;
        float wx = Angles.trnsx(way, 1f), wy = Angles.trnsy(way, 1f);
        // the halves of the shot itself, its own picture cut along the slash: together for a moment (the beat before it
        // falls apart), then they slide apart across the cut and fly on, turning away from each other
        if(type instanceof BasicBulletType b && w > 0f){
            float after = Math.max(t - SLICE_HOLD, 0f), u = Mathf.clamp(after / (SLICE_LIFE - SLICE_HOLD));
            float ease = 1f - (1f - u) * (1f - u);
            float sep = 0.1f + (5f + Math.min(w, h) * 0.5f) * ease, drift = 18f * ease, spin = after * 3f;
            float fade = Mathf.clamp((1f - u) * 3f);
            float heat = Mathf.clamp(1f - after / 24f);
            // the cut in the picture's own frame: a line at "th" to its x, a little off the middle
            float th = cut - drawn, lnx = -Mathf.sinDeg(th), lny = Mathf.cosDeg(th);
            float off = (Mathf.randomSeed(seed + 77L) - 0.5f) * 0.3f * Math.min(w, h);
            Draw.z(Layer.bullet - 0.01f);
            Draw.blend(Blending.normal);
            for(int side = -1; side <= 1; side += 2){
                int n = clipHalf(w, h, lnx, lny, off, side);
                if(n < 3) continue;
                float rot = drawn + spin * side, cs = Mathf.cosDeg(rot), sn = Mathf.sinDeg(rot);
                float px = x + nx * sep * side + wx * drift, py = y + ny * sep * side + wy * drift;
                for(int layer = 0; layer < 2; layer++){
                    TextureRegion r = layer == 0 ? b.backRegion : b.frontRegion;
                    if(r == null || !r.found()) continue;
                    float col = tmp.set(layer == 0 ? b.backColor : b.frontColor).mulA(fade).toFloatBits();
                    int k = 0;
                    // a fan of triangles, each drawn as a quad with its last corner twice
                    for(int i = 1; i < n - 1; i++){
                        k = corner(k, 0, r, w, h, px, py, cs, sn, col);
                        k = corner(k, i, r, w, h, px, py, cs, sn, col);
                        k = corner(k, i + 1, r, w, h, px, py, cs, sn, col);
                        k = corner(k, i + 1, r, w, h, px, py, cs, sn, col);
                    }
                    Draw.vert(r.texture, verts, 0, k);
                }
                // the cut face glowing red-hot, cooling: the corners that lie on the cut
                if(heat > 0.01f){
                    int e0 = -1, e1 = -1;
                    for(int i = 0; i < n; i++){
                        if(Math.abs(poly[i * 2] * lnx + poly[i * 2 + 1] * lny - off) < 0.01f){ if(e0 < 0) e0 = i; else e1 = i; }
                    }
                    if(e1 >= 0){
                        float ax = poly[e0 * 2], ay = poly[e0 * 2 + 1], bx = poly[e1 * 2], by = poly[e1 * 2 + 1];
                        Draw.color(1f, 0.45f + 0.4f * heat, 0.2f + 0.3f * heat * heat, fade * heat);
                        Lines.stroke(1.1f);
                        Lines.line(px + ax * cs - ay * sn, py + ax * sn + ay * cs, px + bx * cs - by * sn, py + bx * sn + by * cs);
                    }
                }
            }
            Draw.color();
        }
        // the slash: drawn across in two ticks, a long thin white line, then thinning and fading
        Draw.z(Layer.effect - 0.016f);
        Draw.blend(Blending.additive);
        float L = 52f, grow = Mathf.clamp(t / 2f), k = Mathf.clamp((t - 2f) / 18f);
        float sw = 3.2f * (1f - k) * (1f - k);
        if(sw > 0.02f){
            float a0 = -L * 0.5f, a1 = -L * 0.5f + L * grow;
            float sx0 = x + cx * a0, sy0 = y + cy * a0, sx1 = x + cx * a1, sy1 = y + cy * a1, mx = (sx0 + sx1) / 2f, my = (sy0 + sy1) / 2f;
            // soft glow round it
            tmp.set(halo).a(0.35f * (1f - k));
            tmp2.set(halo).a(0f);
            float g = sw * 3f;
            float ca = tmp.toFloatBits(), cb = tmp2.toFloatBits();
            Fill.quad(sx0, sy0, cb, mx + nx * g, my + ny * g, cb, sx1, sy1, cb, mx, my, ca);
            Fill.quad(sx0, sy0, cb, mx - nx * g, my - ny * g, cb, sx1, sy1, cb, mx, my, ca);
            // the blade line: thick in the middle, sharp at both ends
            tmp.set(Color.white).a(1f - k * k);
            float cw = tmp.toFloatBits();
            Fill.quad(sx0, sy0, cw, mx + nx * sw, my + ny * sw, cw, sx1, sy1, cw, mx - nx * sw, my - ny * sw, cw);
        }
        // a glint where the blade met the shot, and a few sparks thrown along the cut
        if(t < 8f){
            float m = 1f - t / 8f;
            tmp.set(Color.white).a(0.9f * m);
            Fill.light(x, y, 10, 2f + 6f * (1f - m), tmp, tmp2.set(halo).a(0f));
            for(int i = 0; i < 5; i++){
                float side = i % 2 == 0 ? 1f : -1f;
                float a = cut + (side > 0 ? 0f : 180f) + (Mathf.randomSeed(seed + i) - 0.5f) * 40f;
                float d = (5f + 9f * Mathf.randomSeed(seed + 10 + i)) * (1f - m * m);
                float sx = x + Angles.trnsx(a, d), sy = y + Angles.trnsy(a, d), tl = 3f * m + 1f;
                tmp.set(Color.white).lerp(hot, 1f - m).a(m);
                tmp2.set(hot).a(0f);
                float pnx = -Angles.trnsy(a, 0.5f), pny = Angles.trnsx(a, 0.5f);
                Fill.quad(sx + pnx, sy + pny, tmp.toFloatBits(), sx - pnx, sy - pny, tmp.toFloatBits(),
                    sx - Angles.trnsx(a, tl), sy - Angles.trnsy(a, tl), tmp2.toFloatBits(), sx - Angles.trnsx(a, tl), sy - Angles.trnsy(a, tl), tmp2.toFloatBits());
            }
        }
        Draw.blend(Blending.normal);
        if(t < 6f && Vars.renderer.lights instanceof LightTap tap){
            float m = 1f - t / 6f;
            tap.addAt(x, y, 22f, tmp.set(Color.white).lerp(halo, 0.4f), 0.5f * m * m, 0f);
        }
    }

    private static final float[] poly = new float[16], polyIn = new float[16], verts = new float[SpriteBatch.SPRITE_SIZE * 4];

    /**
     * The picture's rectangle (w by h round its middle) cut by the line lnx*x + lny*y = off: the corners of the part on
     * the given side, into poly. Returns how many.
     */
    private static int clipHalf(float w, float h, float lnx, float lny, float off, int side){
        float hw = w / 2f, hh = h / 2f;
        polyIn[0] = -hw; polyIn[1] = -hh; polyIn[2] = hw; polyIn[3] = -hh; polyIn[4] = hw; polyIn[5] = hh; polyIn[6] = -hw; polyIn[7] = hh;
        int n = 0;
        for(int i = 0; i < 4; i++){
            int j = (i + 1) % 4;
            float ax = polyIn[i * 2], ay = polyIn[i * 2 + 1], bx = polyIn[j * 2], by = polyIn[j * 2 + 1];
            float da = (ax * lnx + ay * lny - off) * side, db = (bx * lnx + by * lny - off) * side;
            if(da >= 0f){ poly[n * 2] = ax; poly[n * 2 + 1] = ay; n++; }
            if((da >= 0f) != (db >= 0f)){
                float f = da / (da - db);
                float cx = ax + (bx - ax) * f, cy = ay + (by - ay) * f;
                // (exactly on the line: found again as an end of the cut face)
                float back = (cx * lnx + cy * lny - off);
                poly[n * 2] = cx - lnx * back; poly[n * 2 + 1] = cy - lny * back; n++;
            }
        }
        return n;
    }

    /** One corner of the polygon in poly into verts: placed, turned, and its spot in the picture. */
    private static int corner(int k, int i, TextureRegion r, float w, float h, float px, float py, float cs, float sn, float col){
        float lx = poly[i * 2], ly = poly[i * 2 + 1];
        verts[k] = px + lx * cs - ly * sn;
        verts[k + 1] = py + lx * sn + ly * cs;
        verts[k + 2] = col;
        verts[k + 3] = Mathf.lerp(r.u, r.u2, lx / w + 0.5f);
        verts[k + 4] = Mathf.lerp(r.v2, r.v, ly / h + 0.5f);
        verts[k + 5] = Color.clearFloatBits;
        return k + SpriteBatch.VERTEX_SIZE;
    }

    /** A band along the line, from "inner" to "outer" on both sides, colour a at the inner edge fading to b. */
    private static void band(float x, float y, float tx, float ty, float nx, float ny, float inner, float outer, Color a, Color b){
        float ca = a.toFloatBits(), cb = b.toFloatBits();
        for(int side = -1; side <= 1; side += 2){
            float ix = nx * inner * side, iy = ny * inner * side, ox = nx * outer * side, oy = ny * outer * side;
            Fill.quad(x + ix, y + iy, ca, tx + ix, ty + iy, ca, tx + ox, ty + oy, cb, x + ox, y + oy, cb);
        }
    }
}
