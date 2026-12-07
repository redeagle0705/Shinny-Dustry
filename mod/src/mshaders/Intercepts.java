package mshaders;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.Effect.*;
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
                if(on() && e.data instanceof Position target) draw(e, target);
                else beam.get(e);
            };
            // (drawn as far out as the beam reaches: the game clips an effect by its place, the mount, at its clip distance)
            Fx.pointBeam.clip = Math.max(Fx.pointBeam.clip, 400f);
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

    /** A band along the line, from "inner" to "outer" on both sides, colour a at the inner edge fading to b. */
    private static void band(float x, float y, float tx, float ty, float nx, float ny, float inner, float outer, Color a, Color b){
        float ca = a.toFloatBits(), cb = b.toFloatBits();
        for(int side = -1; side <= 1; side += 2){
            float ix = nx * inner * side, iy = ny * inner * side, ox = nx * outer * side, oy = ny * outer * side;
            Fill.quad(x + ix, y + iy, ca, tx + ix, ty + iy, ca, tx + ox, ty + oy, cb, x + ox, y + oy, cb);
        }
    }
}
