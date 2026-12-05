package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.unit.*;

/**
 * Vapour trails: a flying unit near its top speed draws two thin white lines from its wing tips, which spread out,
 * soften and fade behind it; hard turns make them thicker (the air is wrung out as the wings pull). Under the flying
 * units, over the ground and what walks on it; darkened by the night like anything else that is not a light.
 *
 * Each unit keeps the last points of its two tips (sampled every couple of ticks). A unit held in place by the test kit
 * but given a speed (fly=) has its points carried back by that speed instead, as if the air went by it.
 */
public class VaporTrails{
    static final int points = 64;
    /** A unit's trail: for each point, left x, y, right x, y, the time it was laid, how strong. */
    static final class Trail{
        final float[] p = new float[points * 6];
        int head, count;
        float lastX, lastY, lastRot, lastAt;
        long seen;
        float width;
        /** Where the tips are now and how strong the trail is there (joins the newest point to the wings). */
        final float[] cur = new float[4];
        float curS;
    }

    private static final IntMap<Trail> trails = new IntMap<>();
    private static final Seq<Trail> drop = new Seq<>();
    private static final Rect view = new Rect();
    private static final Color tmp = new Color();
    /** Test kit: how many units have a trail being laid now. */
    static int laying;

    static boolean on(){
        return Core.settings.getBool(ShaderMod.vaporOn, true) && ShaderMod.inWorld();
    }

    static String install(){
        Events.run(Trigger.update, VaporTrails::watch);
        Events.run(Trigger.draw, VaporTrails::draw);
        Events.on(WorldLoadEvent.class, e -> trails.clear());
        return "on";
    }

    static float life(){
        return 50f + 40f * Math.min(ShaderMod.percent(ShaderMod.vaporStrength, 100), 2f);
    }

    static boolean flies(Unit u){
        return u.type.flying && u.isFlying() && !(u.type instanceof MissileUnitType) && u.hitSize >= 7f;
    }

    private static void watch(){
        laying = 0;
        if(!on() || Vars.state.isMenu() || ShaderMod.percent(ShaderMod.vaporStrength, 100) <= 0f){
            if(trails.size > 0) trails.clear();
            return;
        }
        long frame = Core.graphics.getFrameId();
        Core.camera.bounds(view);
        view.grow(160f);
        float life = life();
        int n = 0;
        for(Unit u : Groups.unit){
            if(!flies(u) || !view.contains(u.x, u.y)) continue;
            if(n++ > 96) break;
            Trail t = trails.get(u.id);
            if(t == null){
                trails.put(u.id, t = new Trail());
                t.lastX = u.x;
                t.lastY = u.y;
                t.lastRot = u.rotation;
                t.lastAt = Time.time - 10f;
            }
            t.seen = frame;
            float speed = u.vel.len(), top = Math.max(u.speed(), 0.01f);
            // held by the test kit with a speed: carry the trail back by it, as if the air went by
            if(Mathf.dst(u.x, u.y, t.lastX, t.lastY) < 0.01f && speed > 0.1f){
                float dx = -u.vel.x * Time.delta, dy = -u.vel.y * Time.delta;
                for(int k = 0; k < t.count; k++){
                    int j = ((t.head - 1 - k) % points + points) % points * 6;
                    t.p[j] += dx; t.p[j + 1] += dy; t.p[j + 2] += dx; t.p[j + 3] += dy;
                }
            }
            float span = u.hitSize * 0.55f, back = -u.hitSize * 0.12f;
            t.cur[0] = u.x + Angles.trnsx(u.rotation, back, span);
            t.cur[1] = u.y + Angles.trnsy(u.rotation, back, span);
            t.cur[2] = u.x + Angles.trnsx(u.rotation, back, -span);
            t.cur[3] = u.y + Angles.trnsy(u.rotation, back, -span);
            float dt = Time.time - t.lastAt;
            if(dt < 1.5f) continue;
            float turn = Math.abs(Angles.angleDist(u.rotation, t.lastRot)) / dt;
            // near top speed only; a hard turn at speed makes more of it
            float fast = Mathf.clamp((speed / top - 0.55f) / 0.35f);
            float s = Mathf.clamp(fast * 0.55f + Mathf.clamp(turn / 3f) * Mathf.clamp(speed / top * 1.6f) * 0.8f);
            t.lastX = u.x;
            t.lastY = u.y;
            t.lastRot = u.rotation;
            t.lastAt = Time.time;
            t.width = 0.5f + u.hitSize * 0.025f;
            t.curS = s;
            if(s <= 0.02f && (t.count == 0 || t.p[((t.head - 1 + points) % points) * 6 + 5] <= 0.02f)){
                // nothing to lay, and the last point laid was nothing too: no need for another empty one
                continue;
            }
            if(s > 0.02f) laying++;
            // the wing tips: out to each side, a little behind the middle
            int j = t.head * 6;
            System.arraycopy(t.cur, 0, t.p, j, 4);
            t.p[j + 4] = Time.time;
            t.p[j + 5] = s;
            t.head = (t.head + 1) % points;
            if(t.count < points) t.count++;
        }
        // trails of units gone or out of view fade out where they are, then are dropped
        for(var e : trails){
            Trail t = e.value;
            if(t.count == 0 || Time.time - t.p[((t.head - 1 + points) % points) * 6 + 4] > life) drop.add(t);
        }
        if(drop.size > 0){
            for(var it = trails.values().iterator(); it.hasNext();) if(drop.contains(it.next(), true)) it.remove();
            drop.clear();
        }
    }

    private static void draw(){
        if(!on() || trails.size == 0) return;
        float strength = ShaderMod.percent(ShaderMod.vaporStrength, 100), life = life();
        Core.camera.bounds(view);
        view.grow(80f);
        float z = Draw.z();
        // under the flying units (and their shadows go on the ground below), over all that walks
        Draw.z(Layer.flyingUnitLow - 1f);
        for(var e : trails){
            Trail t = e.value;
            if(t.count < 2) continue;
            boolean live = t.seen >= Core.graphics.getFrameId() - 1;
            for(int side = 0; side < 2; side++) ribbon(t, side * 2, life, strength, live);
        }
        Draw.reset();
        Draw.z(z);
    }

    /** One line from the newest point to the oldest: thin and solid at the tip, wider, softer and fainter as it ages. */
    private static void ribbon(Trail t, int off, float life, float strength, boolean live){
        float px = 0f, py = 0f, pw = 0f, pa = 0f, pnx = 0f, pny = 0f;
        boolean have = false;
        if(live){
            // from the wings as they are now
            int j = ((t.head - 1) % points + points) % points * 6;
            float dx = t.p[j + off] - t.cur[off], dy = t.p[j + off + 1] - t.cur[off + 1], len = Mathf.len(dx, dy);
            if(len > 0.001f){
                px = t.cur[off]; py = t.cur[off + 1];
                pnx = -dy / len; pny = dx / len;
                pw = t.width * (0.8f + 0.4f * t.curS);
                pa = Mathf.clamp(t.curS * 0.75f * Math.min(strength, 1.5f));
                have = true;
            }
        }
        for(int k = 0; k < t.count; k++){
            int j = ((t.head - 1 - k) % points + points) % points * 6;
            float x = t.p[j + off], y = t.p[j + off + 1], age = (Time.time - t.p[j + 4]) / life;
            if(age >= 1f) break;
            float left = 1f - age;
            float a = Mathf.clamp(t.p[j + 5] * left * left * 0.75f * Math.min(strength, 1.5f));
            float w = t.width * (1f + 3.5f * age) * (0.8f + 0.4f * t.p[j + 5]);
            // across the line, from the next point along it
            int jn = ((t.head - 2 - k) % points + points) % points * 6;
            float dx, dy;
            if(k + 1 < t.count){ dx = t.p[jn + off] - x; dy = t.p[jn + off + 1] - y; }
            else{ dx = x - px; dy = y - py; }
            float len = Mathf.len(dx, dy);
            float nx, ny;
            if(len < 0.001f){ if(!have) continue; nx = pnx; ny = pny; }
            else{ nx = -dy / len; ny = dx / len; }
            if(have && (a > 0.003f || pa > 0.003f) && view.contains(x, y)){
                float mid0 = tmp.set(1f, 1f, 1f, pa).toFloatBits(), mid1 = tmp.set(1f, 1f, 1f, a).toFloatBits(), clear = tmp.set(1f, 1f, 1f, 0f).toFloatBits();
                Fill.quad(px, py, mid0, px + pnx * pw, py + pny * pw, clear, x + nx * w, y + ny * w, clear, x, y, mid1);
                Fill.quad(px, py, mid0, px - pnx * pw, py - pny * pw, clear, x - nx * w, y - ny * w, clear, x, y, mid1);
            }
            px = x; py = y; pw = w; pa = a; pnx = nx; pny = ny;
            have = true;
        }
    }
}
