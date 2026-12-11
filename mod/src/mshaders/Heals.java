package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.weapons.*;
import mindustry.world.blocks.units.*;

/**
 * Repair beams: the repair point and repair turret, the beams of vela, retusa and cyerce that mend units, and those of
 * evoke, incite and emanate that mend buildings. The game draws them as a plain laser with a small pulse at the end.
 *
 * Here, over the game's beam (it is drawn by one static method for all of them, so it is left as it is): a soft glow
 * along it that swells and eases, a few bright motes of healing flowing from the source to what is mended, and on that
 * a soft glow, a ring spreading now and then, and small specks of light rising off it - and the ground lit in the beam's colour.
 * All of it grows and fades with the beam's own strength (the game eases it in and out).
 */
public class Heals{
    private static final Color tmp = new Color(), tmp2 = new Color();
    public static int drawn;

    static boolean on(){
        return Core.settings.getBool(ShaderMod.healsOn, true);
    }

    public static boolean install(){
        try{
            Events.run(Trigger.draw, Heals::draw);
            return true;
        }catch(Throwable t){
            Log.err("[mshaders] repair beams are left as they are", t);
            return false;
        }
    }

    private static void draw(){
        if(!on() || Vars.state.isMenu() && !MenuWorld.showing()) return;
        drawn = 0;
        float z = Draw.z();
        // units with a repair beam weapon
        Groups.unit.each(u -> {
            if(!u.isAdded() || u.mounts == null) return;
            for(var m : u.mounts){
                if(!(m instanceof RepairBeamWeapon.HealBeamMount h) || !(m.weapon instanceof RepairBeamWeapon w) || h.strength < 0.01f) continue;
                if(!(h.target instanceof Sized target)) continue;
                // where the game starts the beam: the weapon's place on the unit, then shootY along its aim
                float rot = u.rotation - 90f;
                float wx = u.x + Angles.trnsx(rot, w.x, w.y), wy = u.y + Angles.trnsy(rot, w.x, w.y);
                float aim = u.rotation + m.rotation;
                float sx = wx + Angles.trnsx(aim, w.shootY), sy = wy + Angles.trnsy(aim, w.shootY);
                beam(sx, sy, h.lastEnd.x, h.lastEnd.y, target.hitSize(), h.strength, w.healColor, u.id * 7 + (w.x < 0 ? 1 : 0));
            }
        });
        // repair points and turrets
        BuildScan.repairs().each(b -> {
            if(!(b instanceof RepairTurret.RepairPointBuild r) || r.strength < 0.01f || r.target == null) return;
            RepairTurret block = (RepairTurret)r.block;
            float sx = r.x + Angles.trnsx(r.rotation, block.length), sy = r.y + Angles.trnsy(r.rotation, block.length);
            beam(sx, sy, r.lastEnd.x, r.lastEnd.y, r.target.hitSize(), r.strength, block.laserColor, r.pos());
        });
        Draw.blend(Blending.normal);
        Draw.reset();
        Draw.z(z);
    }

    private static void beam(float sx, float sy, float ex, float ey, float size, float k, Color c, int seed){
        float len = Mathf.dst(sx, sy, ex, ey);
        if(len < 1f) return;
        // (only near the screen)
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f + 60f, hh = Core.camera.height / 2f + 60f;
        if(Math.max(sx, ex) < cx - hw || Math.min(sx, ex) > cx + hw || Math.max(sy, ey) < cy - hh || Math.min(sy, ey) > cy + hh) return;
        drawn++;
        float dx = (ex - sx) / len, dy = (ey - sy) / len, nx = -dy, ny = dx;
        float t = Time.time + Math.floorMod(seed, 1000) * 37f;   // (ids grow huge in long saves: id * 37 would swallow the clock in float)
        k = Mathf.clamp(k);

        Draw.z(Layer.flyingUnit + 1.2f);
        Draw.blend(Blending.additive);

        // a soft glow along the beam, slowly swelling and easing
        float swell = 0.75f + 0.25f * Mathf.absin(t, 9f, 1f);
        float gw = (2.6f + 1.4f * swell) * k;
        tmp.set(c).a(0.12f * k * swell);
        tmp2.set(c).a(0f);
        float ca = tmp.toFloatBits(), cb = tmp2.toFloatBits();
        for(int side = -1; side <= 1; side += 2){
            Fill.quad(sx, sy, ca, ex, ey, ca, ex + nx * gw * side, ey + ny * gw * side, cb, sx + nx * gw * side, sy + ny * gw * side, cb);
        }

        // motes of healing flowing along it, from the source to what is mended, wavering a little
        int motes = 2 + Math.min((int)(len / 22f), 6);
        for(int i = 0; i < motes; i++){
            float p = ((t / 50f) + i / (float)motes + Mathf.randomSeed(seed * 31L + i) * 0.3f) % 1f;
            float wave = Mathf.sin(p * 9f + i * 2.1f) * 1.3f * Mathf.slope(p);
            float mx = sx + dx * len * p + nx * wave, my = sy + dy * len * p + ny * wave;
            float a = Mathf.slope(p) * k;
            float r = 0.8f + 0.6f * Mathf.slope(p);
            tmp.set(Color.white).lerp(c, 0.7f).a(0.6f * a);
            tmp2.set(c).a(0f);
            Fill.light(mx, my, 8, r * 2.2f, tmp, tmp2);
            // a short streak behind it
            float back = 4f + 3f * Mathf.slope(p);
            tmp.set(c).a(0.3f * a);
            float c1 = tmp.toFloatBits();
            Fill.quad(mx + nx * 0.6f, my + ny * 0.6f, c1, mx - nx * 0.6f, my - ny * 0.6f, c1,
                mx - dx * back, my - dy * back, cb, mx - dx * back, my - dy * back, cb);
        }

        // on what is mended: a soft glow, a ring now and then, small crosses rising off it
        float rad = Math.max(size * 0.55f, 5f);
        tmp.set(c).a(0.08f * k * swell);
        Fill.light(ex, ey, 16, rad * 1.2f, tmp, tmp2.set(c).a(0f));
        float ringP = (t / 55f) % 1f;
        Lines.stroke(1.2f * (1f - ringP) * k);
        Draw.color(c, (1f - ringP) * 0.4f * k);
        Lines.circle(ex, ey, rad * (0.3f + 0.9f * ringP));
        // small soft specks of light drifting up off it, wavering (crosses at first - "the cross shape looks odd", the
        // maker); drawn plainly, not adding light: on snow light added to white is only white
        Draw.blend(Blending.normal);
        for(int i = 0; i < 4; i++){
            float p = ((t / 80f) + i / 4f) % 1f;
            long round = (long)(t / 80f + i / 4f);
            float ox = (Mathf.randomSeed(seed * 13L + i + round * 7L) - 0.5f) * rad * 1.4f;
            float px = ex + ox + Mathf.sin(t * 0.08f + i * 1.7f) * 1.2f, py = ey + rad * 0.1f + p * (9f + rad * 0.5f);
            float a = Mathf.slope(p) * k, s = 0.7f + 0.5f * Mathf.slope(p);
            tmp.set(c).a(0.7f * a);
            Fill.light(px, py, 8, s * 1.8f, tmp, tmp2.set(c).a(0f));
            Draw.color(tmp.set(c).lerp(Color.white, 0.3f), 0.8f * a);
            Fill.circle(px, py, s * 0.55f);
        }
        Draw.color();
        Draw.blend(Blending.normal);

        // the ground lit in the beam's colour, at what is mended
        if(Vars.renderer.lights instanceof LightTap tap){
            tap.addAt(ex, ey, 24f + rad, c, 0.35f * k * swell, 0f);
        }
    }
}
