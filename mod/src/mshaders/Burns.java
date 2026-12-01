package mshaders;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.Effect.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;

/**
 * Fire: the fires burning on the ground (Groups.fire - a tile set alight by flammable items, oil, incendiary shots;
 * each drawn by the game as a little animated sprite, Fire.regions) and the flames of the effects around them
 * (Fx.fire, Fx.fireHit, Fx.burning on a burning unit, Fx.ballfire behind a fireball). One setting with the three ways
 * the particles have (the maker: "the fire and the lightning particles" - Sparks.java for the lightning):
 *
 *   0 original  as the game draws it;
 *   1 hybrid    the game's fire, and around it: a glow on the ground that flickers, embers rising, the air shimmering
 *               over it (HeatHaze), a scorch mark left where it burnt (Blasts), a light that flickers;
 *   2 own       the game's sprite left out and our own fire in its place: flame tongues that lick and waver, deep red at
 *               the root to yellow at the core, with the same glow, embers, shimmer, scorch and light; the flame effects
 *               drawn as small rising tongues instead of round dots.
 */
public class Burns{
    private static final Color deep = new Color(0.78f, 0.16f, 0.04f, 1f), flame = new Color(1f, 0.48f, 0.10f, 1f),
        hot = new Color(1f, 0.80f, 0.35f, 1f), glow = new Color(1f, 0.42f, 0.08f, 1f), tmp = new Color(), tmp2 = new Color();
    private static TextureRegion[] originals;
    private static TextureRegion blank;
    /**
     * Per fire (by id): when it was first seen burning, and whether its scorch mark is laid. Not the fire's own time: the
     * game sets that back to 0 whenever the fire is fed again (Fires.create on a burning tile - spreading, fireballs,
     * incendiary hits, hot puddles), and the fire faded out and swelled back each time. Entries of fires that are gone
     * are dropped now and then (a fire is pooled: the same object comes back with another id).
     */
    private static final IntMap<Seen> seen = new IntMap<>();
    private static long lastPrune;

    private static class Seen{
        Fire fire;
        float since;
        boolean marked;
    }
    private static final String[] wrapped = {"fire", "fireHit", "burning", "ballfire"};

    /** 0 original, 1 hybrid, 2 own. */
    static int mode(){
        return Mathf.clamp(Core.settings.getInt(ShaderMod.burnMode, 1), 0, 2);
    }

    public static int install(){
        Events.run(Trigger.update, Burns::sprites);
        Events.run(Trigger.draw, Burns::draw);
        Events.on(WorldLoadEvent.class, e -> seen.clear());
        int n = 0;
        for(String name : wrapped){
            try{
                Effect effect = (Effect)Fx.class.getField(name).get(null);
                Cons<EffectContainer> draw = effect.renderer;
                effect.renderer = e -> effect(e, draw);
                n++;
            }catch(Throwable t){
                Log.err("[mshaders] fire effect " + name + " left as it is", t);
            }
        }
        return n;
    }

    /** With our own fire, the game's sprite of a fire is an empty one (and back as it was otherwise). */
    private static void sprites(){
        var regions = mindustry.gen.Fire.regions;
        boolean own = mode() == 2;
        if(own && originals == null){
            if(blank == null){
                blank = new TextureRegion(Core.atlas.find("clear"));
                if(!blank.found()) blank = new TextureRegion(Core.atlas.white(), 0, 0, 0, 0);
            }
            originals = new TextureRegion[regions.length];
            for(int i = 0; i < regions.length; i++){
                originals[i] = regions[i] != null ? regions[i] : Core.atlas.find("fire" + i);
                regions[i] = blank;
            }
        }else if(!own && originals != null){
            System.arraycopy(originals, 0, regions, 0, regions.length);
            originals = null;
        }
    }

    /** A little noise that wanders: -1 .. 1. */
    private static float wave(float t, float seed){
        return 0.55f * Mathf.sin(t * 0.11f + seed) + 0.30f * Mathf.sin(t * 0.27f + seed * 2.3f) + 0.15f * Mathf.sin(t * 0.61f + seed * 4.1f);
    }

    private static void draw(){
        int mode = mode();
        if(mode == 0 || Vars.state.isMenu() && !MenuWorld.showing()) return;
        var view = Core.camera.bounds(Tmp.r1).grow(24f);
        float t = Time.time;
        // (fires are kept per tile - World.tiles.getFire: the tiles in view are looked at, one array read each)
        int x0 = Math.max(0, (int)(view.x / Vars.tilesize)), y0 = Math.max(0, (int)(view.y / Vars.tilesize));
        int x1 = Math.min(Vars.world.width() - 1, (int)((view.x + view.width) / Vars.tilesize)), y1 = Math.min(Vars.world.height() - 1, (int)((view.y + view.height) / Vars.tilesize));
        for(int ty = y0; ty <= y1; ty++) for(int tx = x0; tx <= x1; tx++){
            Fire fire = Fires.get(tx, ty);
            if(fire == null || !fire.isAdded()) continue;
            Seen s = seen.get(fire.id);
            if(s == null){
                seen.put(fire.id, s = new Seen());
                s.fire = fire;
                s.since = t;
            }
            float age = t - s.since, life = fire.lifetime() <= 0f ? 1f : fire.time() / fire.lifetime();
            // it takes a moment to catch, and dies down at the end
            float k = Mathf.clamp(age / 20f) * (1f - Mathf.curve(life, 0.75f, 1f));
            if(k <= 0.01f) continue;
            float seed = (fire.id % 997) * 1.7f, flick = 0.8f + 0.2f * FurnaceFire.calm() * wave(t, seed);   // (steady zoomed out: as the furnaces, so the shadows round it keep still)
            float x = fire.x + Mathf.randomSeedRange((int)fire.y, 2f), y = fire.y + Mathf.randomSeedRange((int)fire.x, 2f);

            // the ground glows under it, flickering
            Draw.z(Layer.effect - 0.02f);
            Draw.blend(Blending.additive);
            Fill.light(x, y, 16, 17f * flick, tmp.set(glow).a(0.6f * k * flick), Color.clear);
            Draw.blend();

            if(mode == 2) tongues(fire.id, x, y, k, t, seed);
            embers(fire.id, x, y, k, t);

            // the air over it shimmers; a light that flickers along
            if(HeatHaze.on()) HeatHaze.extra(x, y + 4f, 16f, 0.55f * k);
            Drawf.light(x, y, 34f * flick, Pal.lightFlame, 0.25f * k);

            // where it burnt, a mark (once a fire)
            if(age > 40f && !s.marked){
                s.marked = true;
                Blasts.scorch(x, y, 12f);
            }
        }
        Draw.reset();
        // the fires that are gone, dropped (about twice a second)
        long frame = Core.graphics.getFrameId();
        if(frame - lastPrune > 30){
            lastPrune = frame;
            for(var it = seen.entries().iterator(); it.hasNext();){
                var e = it.next();
                if(!e.value.fire.isAdded() || e.value.fire.id != e.key) it.remove();
            }
        }
    }

    /**
     * Our own fire, seen from above as the game is (the maker, of a first try with flames standing up the screen: "a
     * top-down game, and the fire is seen from the side?"): a burning patch whose rim boils - three layers, deep red
     * outside, orange, a yellow core - each a ring of points whose distance from the middle wanders; and a few flames
     * licking out from it in every direction, turning slowly.
     */
    private static void tongues(int id, float x, float y, float k, float t, float seed){
        Draw.z(Layer.effect);
        float size = 0.65f + 0.35f * k;
        blob(x, y, 6.4f * size, t, seed, 0.30f, tmp.set(deep).a(0.88f * k));
        // flames licking outwards, under the brighter layers
        for(int i = 0; i < 6; i++){
            float s = seed + i * 11.3f;
            float dir = i * 60f + Mathf.randomSeedRange(id * 5 + i, 25f) + t * 0.35f + wave(t, s) * 25f;
            float lick = 0.5f + 0.5f * Mathf.sin(t * (0.14f + i * 0.025f) + s);
            float reach = (2.5f + 3.5f * lick) * size, w = (2.4f + 1.0f * (1f - lick)) * size;
            float bx = x + Angles.trnsx(dir, 2.5f * size), by = y + Angles.trnsy(dir, 2.5f * size);
            float tx = x + Angles.trnsx(dir + wave(t * 1.3f, s) * 18f, reach + 3f * size), ty = y + Angles.trnsy(dir + wave(t * 1.3f, s) * 18f, reach + 3f * size);
            float px = Angles.trnsx(dir + 90f, w), py = Angles.trnsy(dir + 90f, w);
            Draw.color(tmp.set(flame).lerp(deep, 0.35f).a(0.85f * k));
            Fill.tri(bx + px, by + py, bx - px, by - py, tx, ty);
        }
        blob(x, y, 4.6f * size, t * 1.2f, seed + 5f, 0.26f, tmp.set(flame).a(0.95f * k));
        blob(x + wave(t, seed) * 0.8f, y + wave(t, seed + 3f) * 0.8f, 2.4f * size, t * 1.5f, seed + 9f, 0.22f, tmp.set(hot).a(k));
    }

    /** A patch with a boiling rim: a fan of triangles to a ring of points, each point's distance wandering. */
    private static void blob(float x, float y, float radius, float t, float seed, float rough, Color color){
        Draw.color(color);
        int n = 18;
        float lx = 0f, ly = 0f, fx = 0f, fy = 0f;
        for(int i = 0; i <= n; i++){
            float a = i % n * 360f / n;
            float r = radius * (1f + rough * (0.6f * Mathf.sin(a * Mathf.degRad * 3f + t * 0.09f + seed) + 0.4f * Mathf.sin(a * Mathf.degRad * 5f - t * 0.13f + seed * 1.7f)));
            float px = x + Angles.trnsx(a, r), py = y + Angles.trnsy(a, r);
            if(i > 0) Fill.tri(x, y, lx, ly, px, py);
            lx = px;
            ly = py;
        }
    }

    /** One small flame of an effect, seen from above: a soft blob, a little stretched the way it drifts. */
    private static void tongue(float x, float y, float w, float h, float lean, Color color){
        Draw.color(color);
        Fill.circle(x, y, w);
        Fill.circle(x + lean * 0.4f, y + lean * 0.2f, w * 0.7f);
    }

    /**
     * Embers: sparks thrown up off the fire - from above, they rise towards the eye: they drift out a little (with the
     * wind of the fire), swell as they come up and shrink as they cool, yellow to red, then out.
     */
    private static void embers(int id, float x, float y, float k, float t){
        Draw.z(Layer.effect + 0.01f);
        Draw.blend(Blending.additive);
        for(int i = 0; i < 3; i++){
            float speed = 0.012f + Mathf.randomSeed(id * 31L + i, 0.010f);
            float cycle = t * speed + Mathf.randomSeed(id * 17L + i);
            float p = cycle % 1f;
            long round = (long)cycle;
            float dir = Mathf.randomSeed(id * 13L + i * 5L + round, 360f), out = 2f + p * (4f + Mathf.randomSeed(id * 7L + round, 6f));
            float ex = x + Angles.trnsx(dir, out), ey = y + Angles.trnsy(dir, out);
            float size = Mathf.slope(Math.min(p * 1.6f, 1f)) * 0.9f + 0.2f;
            Draw.color(tmp2.set(hot).lerp(deep, p), (1f - p) * k);
            Fill.circle(ex, ey, size);
        }
        Draw.blend();
    }

    /** The flame effects: with our own fire, small tongues rising in place of the game's round dots; hybrid adds a glow. */
    private static void effect(EffectContainer e, Cons<EffectContainer> original){
        int mode = mode();
        if(mode == 0){
            original.get(e);
            return;
        }
        if(mode == 1){
            original.get(e);
            // (just under the effect layer: all the glows sort together, one change of blending for them all)
            float z = Draw.z();
            Draw.z(z - 0.01f);
            Draw.blend(Blending.additive);
            Fill.light(e.x, e.y, 10, 5f + 4f * e.fin(), tmp.set(glow).a(0.22f * e.fout()), Color.clear);
            Draw.blend();
            Draw.z(z);
            Draw.reset();
            return;
        }
        // own: the same places the game would put its dots (randLenVectors with the effect's id), as rising tongues
        // (the light of the game's own flame effect, which is not drawn now)
        Drawf.light(e.x, e.y, 18f * e.fslope(), Pal.lightFlame, 0.4f);
        Angles.randLenVectors(e.id, 3, 2f + e.fin() * 8f, (dx, dy) -> {
            float h = 0f, w = 0.5f + e.fslope() * 1.3f;
            tmp.set(hot).lerp(flame, Mathf.clamp(e.fin() * 1.6f)).lerp(deep, Mathf.clamp(e.fin() * 2f - 1f));
            tongue(e.x + dx, e.y + dy, w, h, dx * 0.15f, tmp.a(e.fout()));
        });
        Draw.reset();
    }
}
