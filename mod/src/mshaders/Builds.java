package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.blocks.*;

/**
 * Build beams (the maker: "building beam first"). The game draws a flat fan of yellow from the unit's front to the
 * block, two lines, and a flickering square on it (Drawf.buildBeam, UnitEntity.drawBuildingBeam) - red when it breaks.
 *
 * Second version (the maker, of the first: "a stick with a few dots going up and down"): a print head on the line the
 * build has come to (ConstructBuild progress), sweeping across it like a welding torch, laying a hot seam that cools
 * behind it and throwing sparks away from its motion; the beam bends to follow it. Above the line a ghost of the block
 * with scanlines (what is still to come), corner brackets that close in as it is built. Breaking: red, a dashed cut,
 * shards of the block sucked up the beam into the unit. Every part has a dark underlay so it holds on snow and sand.
 */
public class Builds{
    private static final Color tmp = new Color(), tmp2 = new Color(), tmp3 = new Color(), dark = new Color();
    private static final float[] hp = new float[2], bz = new float[2 * 13], sm = new float[2 * 8];
    private static final TextureRegion clip = new TextureRegion();

    /** Where the print head is at time tp: a ping-pong across the progress line, lingering at each end. */
    private static void head(float tp, float bx, float line, float amp, float period, float[] out){
        float m = (tp / period) % 2f;
        if(m < 0f) m += 2f;
        float tri = Math.abs(m - 1f);
        float e = tri * tri * (3f - 2f * tri);
        out[0] = bx - amp + 2f * amp * e;
        out[1] = line + 0.25f * Mathf.sin(tp * 0.9f);
    }

    private static float bez(float a, float b, float c, float s){
        float is = 1f - s;
        return is * is * a + 2f * is * s * b + s * s * c;
    }

    /** Clip so only the world-space top fraction f shows once drawn rotated by rot*90 (arc: v = image top). */
    private static TextureRegion clipTop(TextureRegion r, float f, int rot){
        clip.set(r);
        float du = r.u2 - r.u, dv = r.v2 - r.v;
        switch(rot & 3){
            case 0 -> clip.v2 = r.v + dv * f;
            case 1 -> clip.u = r.u2 - du * f;
            case 2 -> clip.v = r.v2 - dv * f;
            default -> clip.u2 = r.u + du * f;
        }
        return clip;
    }

    /** One spark: a streak flying out from (ox,oy) at ang, slowing like the game's Fx (pow2Out), dark tail under it. */
    private static void spark(float ox, float oy, float ang, float spd, float life, float age, float k, Color c){
        float p = Mathf.clamp(age / life);
        float d = spd * life * 0.5f * (1f - (1f - p) * (1f - p));
        float x = ox + Angles.trnsx(ang, d), y = oy + Angles.trnsy(ang, d);
        float L = 2f + spd * (1f - p) * 4.5f, w = 1.15f * (1f - p * 0.4f);
        float a = (float)Math.pow(1f - p, 1.5f) * k;
        Lines.stroke(w + 0.8f);
        Draw.color(0f, 0f, 0f, 0.25f * a);
        Lines.lineAngle(x, y, ang + 180f, L + 1f, false);
        tmp.set(Color.white).lerp(c, Mathf.clamp(p * 2f));
        if(p > 0.5f) tmp.lerp(tmp3.set(c).mul(0.5f, 0.5f, 0.5f, 1f), (p - 0.5f) * 2f);
        Lines.stroke(w);
        Draw.color(tmp, a);
        Lines.lineAngle(x, y, ang + 180f, L, false);
    }
    public static int drawn;

    static boolean on(){
        return Core.settings.getBool(ShaderMod.buildsOn, true);
    }

    public static boolean install(){
        try{
            Events.run(Trigger.draw, Builds::draw);
            return true;
        }catch(Throwable t){
            Log.err("[mshaders] build beams are left as they are", t);
            return false;
        }
    }

    private static void draw(){
        if(!on() || Vars.state.isMenu() && !MenuWorld.showing()) return;
        drawn = 0;
        float z = Draw.z();
        Groups.unit.each(u -> {
            if(!u.isAdded() || !u.type.drawBuildBeam || u.buildAlpha < 0.01f || !u.activelyBuilding()) return;
            BuildPlan plan = u.buildPlan();
            if(plan == null) return;
            var tile = Vars.world.tile(plan.x, plan.y);
            if(tile == null) return;
            // (as the game: out of range only with resources that never run out)
            if(!Vars.state.rules.infiniteResources && !u.within(plan, u.type.buildRange)) return;
            int size = plan.breaking ? tile.block().size : plan.block.size;
            float progress = -1f;
            if(tile.build instanceof ConstructBlock.ConstructBuild cb) progress = cb.progress;
            else if(!plan.breaking) progress = 0f;
            else progress = 1f;
            // where the game starts its beam (UnitEntity.drawBuilding)
            float off = u.type.buildBeamOffset + Mathf.absin(Time.time, 3f, 0.6f);
            float sx = u.x + Angles.trnsx(u.rotation, off), sy = u.y + Angles.trnsy(u.rotation, off);
            var blk = plan.breaking ? tile.block() : plan.block;
            if(tile.build instanceof ConstructBlock.ConstructBuild cb && cb.current != null) blk = cb.current;
            int rot = blk.rotate ? (tile.build != null ? tile.build.rotation : plan.rotation) : 0;
            boolean shaded = tile.build instanceof ConstructBlock.ConstructBuild && ConstructFx.blocksActive();
            if(shaded) progress = Assembly.headProgress(blk, Mathf.clamp(progress));
            beam(sx, sy, plan.drawx(), plan.drawy(), size * Vars.tilesize, Mathf.clamp(progress), plan.breaking, u.buildAlpha, u.id, blk.fullIcon, rot, shaded);
        });
        Draw.blend(Blending.normal);
        Draw.reset();
        Draw.z(z);
    }

    private static void beam(float sx, float sy, float bx, float by, float side, float progress, boolean breaking, float k, int seed,
                             TextureRegion icon, int rot, boolean shaded){
        // (only near the screen)
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f + 60f, hh = Core.camera.height / 2f + 60f;
        if(Math.max(sx, bx) < cx - hw || Math.min(sx, bx) > cx + hw || Math.max(sy, by) < cy - hh || Math.min(sy, by) > cy + hh) return;
        drawn++;
        Color c = breaking ? Pal.remove : Pal.accent;
        dark.set(c).mul(0.45f, 0.45f, 0.45f, 1f);
        float t = Time.time + Math.floorMod(seed, 1000) * 37f;   // (ids grow huge in long saves: id * 37 would swallow the clock in float)
        float half = side / 2f, left = bx - half, right = bx + half, bottom = by - half, top = by + half;
        float line = bottom + side * progress, unbuilt = 1f - progress;
        float flick = 0.85f + 0.15f * Mathf.absin(t, 2.3f, 1f);
        float flicker = 0.75f + 0.25f * Mathf.randomSeed(seed * 7L + (long)(t / 3f));
        float clear = tmp2.set(c).a(0f).toFloatBits();

        // ---- the print head, sweeping the line ----
        float amp = Math.max(half - 0.6f, 2.5f);
        float period = Mathf.clamp(10f + side * 1.1f, 22f, 60f) * (breaking ? 0.75f : 1f);
        head(t, bx, line, amp, period, hp);
        float hx = hp[0], hy = hp[1];
        head(t - 1f, bx, line, amp, period, hp);
        float moveDir = hx - hp[0] >= 0f ? 1f : -1f;
        head(t - 8f, bx, line, amp, period, hp);
        float lagX = hp[0] - hx;
        float sinceTurn = ((t / period) % 1f) * period;      // ticks since the head last reached an end
        boolean turning = sinceTurn < 4f || sinceTurn > period - 1f;

        // seam samples: where the head was (about half a pass back, at any block size)
        float dt = period * 0.06f;
        for(int i = 0; i < 8; i++){
            head(t - i * dt, bx, line, amp, period, hp);
            sm[i * 2] = hp[0];
            sm[i * 2 + 1] = hp[1];
        }

        // bent beam: unit -> head, bowed behind the head's motion (continuous through turnarounds)
        float len = Mathf.dst(sx, sy, hx, hy);
        boolean hasBeam = len > 2f;
        float nx = 0f, ny = 0f, ctx = 0f, cty = 0f;
        if(hasBeam){
            nx = -(hy - sy) / len;
            ny = (hx - sx) / len;
            // straight, no bow behind the head (the maker, of players laughing at the beam squirming: "a straight
            // line might be better")
            ctx = (sx + hx) / 2f;
            cty = (sy + hy) / 2f;
            for(int i = 0; i <= 12; i++){
                float s = i / 12f;
                bz[i * 2] = bez(sx, ctx, hx, s);
                bz[i * 2 + 1] = bez(sy, cty, hy, s);
            }
        }

        // ghost of the block above the line (what is still to come / what is already gone)
        boolean ghost = !shaded && unbuilt > 0.01f && icon != null && icon.found();
        TextureRegion gr = null;
        float gw = 0f, gh = 0f, gy = 0f, gshift = 0f, gk = 1f;
        if(ghost){
            gr = clipTop(icon, unbuilt, rot);
            float h = side * unbuilt;
            gy = top - h / 2f;
            gw = (rot & 1) == 0 ? side : h;
            gh = (rot & 1) == 0 ? h : side;
            long slot = (long)(t / 6f);
            if(breaking && Mathf.randomSeed(seed * 11L + slot) < 0.25f){
                gshift = (Mathf.randomSeed(seed * 3L + slot) - 0.5f) * 3f;
                gk = 0.5f;
            }
        }
        float scroll = ((t * 0.08f * (breaking ? -1f : 1f)) % 2f + 2f) % 2f, sbase = bottom + scroll;
        int n0 = (int)Math.ceil((line - sbase) / 2f);

        Draw.z(Layer.buildBeam + 0.1f);

        // ======== A: normal blend - dark layers that hold on snow and sand ========
        Draw.blend(Blending.normal);
        if(ghost){
            Draw.mixcol(dark, 1f);
            Draw.color(1f, 1f, 1f, 0.30f * k * gk);
            Draw.rect(gr, bx + gshift, gy, gw, gh, rot * 90f);
            Draw.mixcol();
            Draw.color(dark, 0.18f * k * gk);
            for(int n = n0; sbase + n * 2f < top - 0.3f; n++) Fill.rect(bx + gshift, sbase + n * 2f, side, 0.6f);
        }

        // corner brackets: close in as it is built, open as it is broken
        boolean done = !breaking && progress > 0.95f;
        float off = Mathf.lerp(4f, 1f, Interp.smooth.apply(progress)) + 0.3f * Mathf.sin(t, 9f, 1f);
        float arm = Math.max(2.5f, side * 0.22f), ba = (breaking ? Mathf.lerp(0.45f, 0.9f, progress) : 0.9f) * k;
        for(int pass = 0; pass < 2; pass++){
            if(pass == 0){
                Lines.stroke(2.2f);
                Draw.color(0f, 0f, 0f, 0.4f * ba);
            }else{
                Lines.stroke(1.1f);
                Draw.color(done ? tmp.set(Color.white) : tmp.set(c).lerp(Color.white, 0.15f), ba);
            }
            for(int q = 0; q < 4; q++){
                float qx = (q & 1) == 0 ? -1f : 1f, qy = (q & 2) == 0 ? -1f : 1f;
                float x0 = bx + qx * (half + off), y0 = by + qy * (half + off);
                Lines.line(x0, y0, x0 - qx * arm, y0);
                Lines.line(x0, y0, x0, y0 - qy * arm);
            }
        }

        // dim guide line + diamond markers just outside the edges at the line's height
        Lines.stroke(0.8f);
        Draw.color(c, 0.30f * k);
        Lines.line(left, line, right, line);
        float np = 0.25f * Mathf.absin(t, 4f, 1f);
        for(int s = -1; s <= 1; s += 2){
            float x = bx + s * (half + 1.8f);
            Draw.color(0f, 0f, 0f, 0.4f * k);
            Fill.square(x, line, 1.5f + np, 45f);
            Draw.color(tmp.set(c).lerp(Color.white, 0.25f), k);
            Fill.square(x, line, 1.0f + np, 45f);
        }

        // beam underlay
        if(hasBeam){
            Draw.color(0f, 0f, 0f, 0.28f * k);
            for(int i = 1; i <= 12; i++){
                Lines.stroke(Mathf.lerp(2.4f, 3.6f, i / 12f));
                Lines.line(bz[i * 2 - 2], bz[i * 2 - 1], bz[i * 2], bz[i * 2 + 1], false);
            }
        }
        // seam underlay
        for(int i = 1; i < 8; i++){
            if(breaking && i % 2 == 0) continue;
            Lines.stroke(3.4f);
            Draw.color(0f, 0f, 0f, 0.25f * k * (1f - i / 8f));
            Lines.line(sm[i * 2 - 2], sm[i * 2 - 1], sm[i * 2], sm[i * 2 + 1], false);
        }

        // ======== B: additive - glow, a bonus on dark ground ========
        Draw.blend(Blending.additive);
        if(ghost){
            Draw.mixcol(c, 1f);
            Draw.color(1f, 1f, 1f, 0.22f * k * flick * gk);
            Draw.rect(gr, bx + gshift, gy, gw, gh, rot * 90f);
            Draw.mixcol();
            for(int n = n0; sbase + n * 2f < top - 0.3f; n++){
                float boost = Math.floorMod(n, 4) == 0 ? 1.6f : 1f;
                Draw.color(c, 0.20f * k * flick * gk * boost);
                Fill.rect(bx + gshift, sbase + n * 2f, side, 0.5f);
            }
        }
        if(hasBeam){
            float g = tmp.set(c).a(0.30f * k).toFloatBits();
            for(int i = 1; i <= 12; i++){
                float x0 = bz[i * 2 - 2], y0 = bz[i * 2 - 1], x1 = bz[i * 2], y1 = bz[i * 2 + 1];
                for(int s = -1; s <= 1; s += 2){
                    Fill.quad(x0, y0, g, x1, y1, g, x1 + nx * 4f * s, y1 + ny * 4f * s, clear, x0 + nx * 4f * s, y0 + ny * 4f * s, clear);
                }
            }
        }
        for(int i = 1; i < 8; i++){
            if(breaking && i % 2 == 0) continue;
            float g = tmp.set(c).a(0.4f * k * (1f - i / 8f)).toFloatBits();
            float x0 = sm[i * 2 - 2], y0 = sm[i * 2 - 1], x1 = sm[i * 2], y1 = sm[i * 2 + 1];
            for(int s = -1; s <= 1; s += 2){
                Fill.quad(x0, y0, g, x1, y1, g, x1, y1 + 2.8f * s, clear, x0, y0 + 2.8f * s, clear);
            }
        }
        Fill.light(hx, hy, 12, 11f + 2.5f * flicker, tmp.set(c).lerp(Color.white, 0.5f).a(0.8f * k), tmp3.set(c).a(0f));

        // ======== C: normal blend - solid cores, sparks, the head ========
        Draw.blend(Blending.normal);
        if(hasBeam){
            Draw.color(tmp.set(c).lerp(Color.white, 0.55f), 0.95f * k);
            for(int i = 1; i <= 12; i++){
                Lines.stroke(Mathf.lerp(1.0f, 2.1f, i / 12f));
                Lines.line(bz[i * 2 - 2], bz[i * 2 - 1], bz[i * 2], bz[i * 2 + 1], false);
            }
            // feed pulses: 4-unit capsules along the bent beam (to the tip when building, back when breaking)
            Lines.stroke(2.4f);
            float plen = 4f / Math.max(len, 4f);
            for(int j = 0; j < 2; j++){
                float p = ((t / 18f) + j * 0.5f) % 1f, p2 = Mathf.clamp(p - plen);
                if(breaking){
                    p = 1f - p;
                    p2 = Mathf.clamp(p + plen);
                }
                Draw.color(tmp.set(Color.white).lerp(c, 0.2f), Mathf.slope(p) * k);
                Lines.line(bez(sx, ctx, hx, p2), bez(sy, cty, hy, p2), bez(sx, ctx, hx, p), bez(sy, cty, hy, p));
            }
        }

        // the weld seam: hot at the head, cooling behind it (dashed and scorched when breaking)
        for(int i = 1; i < 8; i++){
            if(breaking && i % 2 == 0) continue;
            float f = 1f - i / 8f;
            tmp.set(Color.white).lerp(c, i / 7f);
            float cool = breaking ? 0.5f : 0.6f;
            if(i >= 5) tmp.lerp(tmp3.set(c).mul(cool, cool, cool, 1f), (i - 4) / 3f);
            Lines.stroke(2.1f);
            Draw.color(tmp, 0.95f * k * f);
            Lines.line(sm[i * 2 - 2], sm[i * 2 - 1], sm[i * 2], sm[i * 2 + 1], false);
        }

        if(!breaking){
            // spark spray: each spark born where the head was, flung away from its motion
            int n = 12 + Math.min((int)(side / 8f), 3) * 3;
            if(drawn > 4) n = Math.min(n, 6);
            float life = 16f;
            for(int i = 0; i < n; i++){
                float ph = t + i * life / n, age = ph % life;
                long round = (long)(ph / life);
                head(t - age, bx, line, amp, period, hp);
                float ox = hp[0], oy = hp[1];
                head(t - age - 1f, bx, line, amp, period, hp);
                float base = ox - hp[0] >= 0f ? 180f : 0f;
                float ang = base + (Mathf.randomSeed(seed * 13L + i + round * 7L) - 0.5f) * 120f;
                float spd = 0.7f + 0.8f * Mathf.randomSeed(seed * 19L + i + round * 11L);
                spark(ox, oy, ang, spd, life, age, k, c);
            }
            // one burst both ways at each turnaround
            if(sinceTurn < 12f){
                head(t - sinceTurn, bx, line, amp, period, hp);
                float ex = hp[0], ey = hp[1];
                long turn = (long)(t / period);
                for(int i = 0; i < 4; i++){
                    float ang = (i < 2 ? 0f : 180f) + (Mathf.randomSeed(seed * 29L + i + turn * 5L) - 0.5f) * 80f;
                    float spd = (0.5f + 0.6f * Mathf.randomSeed(seed * 23L + i + turn * 3L)) * 1.3f;
                    spark(ex, ey, ang, spd, 12f, sinceTurn, k, c);
                }
            }
        }else if(hasBeam){
            // shards of the block: off the seam, a little pop, then sucked up the beam into the unit
            for(int j = 0; j < 6; j++){
                float ph = t / 22f + j / 6f, p = ph % 1f;
                long round = (long)ph;
                float s = 1f - p * p;
                float startX = left + 1f + (side - 2f) * Mathf.randomSeed(seed * 31L + j + round * 5L);
                float m = Mathf.curve(p, 0f, 0.3f);
                float x = Mathf.lerp(startX, bez(sx, ctx, hx, s), m);
                float y = Mathf.lerp(line, bez(sy, cty, hy, s), m) + 2.5f * Mathf.slope(Mathf.clamp(p / 0.3f));
                float a = Mathf.curve(p, 0f, 0.08f) * (1f - Mathf.curve(p, 0.85f, 1f)) * k;
                float r = (1.0f + 0.6f * Mathf.randomSeed(seed * 37L + j + round)) * (1f - 0.5f * p);
                float rr = t * (5f + 4f * Mathf.randomSeed(seed * 41L + j)) * (j % 2 == 0 ? 1f : -1f);
                for(int pass = 0; pass < 2; pass++){
                    float q = pass == 0 ? r * 1.4f : r;
                    if(pass == 0) Draw.color(0f, 0f, 0f, 0.35f * a);
                    else Draw.color(tmp.set(Pal.darkMetal).lerp(c, 0.35f).lerp(Color.white, 0.15f), a);
                    Fill.tri(x + Angles.trnsx(rr, q), y + Angles.trnsy(rr, q),
                        x + Angles.trnsx(rr + 130f, q), y + Angles.trnsy(rr + 130f, q),
                        x + Angles.trnsx(rr + 245f, q * 0.8f), y + Angles.trnsy(rr + 245f, q * 0.8f));
                }
            }
        }

        // the hot contact point: dark ring, stuttering flare, white-hot core
        Lines.stroke(0.9f);
        Draw.color(0f, 0f, 0f, 0.35f * k);
        Lines.circle(hx, hy, 3f);
        float frot = breaking ? 45f : (Mathf.randomSeed(seed * 3L + (long)(t / 3f)) < 0.5f ? 0f : 45f);
        float lh = 7f + 3f * flicker, lv = 4f + 1.5f * flicker;
        Draw.color(tmp.set(Color.white).lerp(c, 0.25f), 0.9f * k);
        for(int i = 0; i < 4; i++){
            float r = breaking ? lh * 0.7f : (i % 2 == 0 ? lh : lv), ang = frot + i * 90f;
            Fill.tri(hx + Angles.trnsx(ang + 90f, 0.35f), hy + Angles.trnsy(ang + 90f, 0.35f),
                hx + Angles.trnsx(ang - 90f, 0.35f), hy + Angles.trnsy(ang - 90f, 0.35f),
                hx + Angles.trnsx(ang, r), hy + Angles.trnsy(ang, r));
        }
        Draw.color(breaking ? tmp.set(c).lerp(Color.white, 0.6f) : tmp.set(Color.white), k);
        Fill.circle(hx, hy, turning ? 2.3f : 1.9f);
        Draw.color();

        // the ground lit where the work is
        if(Vars.renderer.lights instanceof LightTap tap){
            tap.addAt(hx, hy, 14f + side * 0.4f, c, 0.45f * k * flicker, 0f);
        }
    }
}
