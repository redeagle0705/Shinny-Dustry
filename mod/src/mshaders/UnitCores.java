package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;

/**
 * Glowing cores spinning in the round rings of a unit, like the rotor of a reactor (asked for by the maker: "when a
 * unit has something round in it, like disrupt, have it spin round like a reactor"). Disrupt's body is three
 * octagonal rings, empty in the middle; in each now hangs a core: a bright heart, three curved blades turning round it
 * and a faint rim, in the colour of the unit's own markings. Neighbouring rings turn opposite ways. They spin up and
 * brighten while the unit fires, and slow down again after. Drawn above the dark of night (they are light of their
 * own) with a small real light each.
 *
 * Where the rings are is written down here, as shares of the sprite's width and height from its middle (found in the
 * game's sprites by looking for enclosed round holes: of the game's units only disrupt has any), so a unit drawn larger
 * or smaller keeps its cores in its rings.
 */
public class UnitCores{
    /** For each unit kind: ring x, ring y (shares of the sprite width / height from the middle, y towards the front), ring radius (share of the width). */
    private static final ObjectMap<String, float[]> rings = ObjectMap.of(
        "disrupt", new float[]{
            (113f - 113f) / 227f, (119.5f - 80f) / 239f, 26f / 227f,
            (70f - 113f) / 227f, (119.5f - 151f) / 239f, 27f / 227f,
            (157f - 113f) / 227f, (119.5f - 151f) / 239f, 27f / 227f
        }
    );
    private static final ObjectMap<String, Color> colours = ObjectMap.of("disrupt", Color.valueOf("bf92f8"));
    private static final ObjectMap<UnitType, float[]> byType = new ObjectMap<>();
    private static final ObjectMap<UnitType, Color> colourByType = new ObjectMap<>();
    /** Each unit's turn so far (degrees) and how fast it turns now. */
    private static final IntFloatMap phase = new IntFloatMap(), rate = new IntFloatMap();
    private static final IntSet alive = new IntSet();
    private static long lastSweep;
    private static final Rect view = new Rect();
    private static final Color tmp = new Color(), tmp2 = new Color();
    /** Test kit: cores drawn last frame. */
    static int drawn;

    static boolean on(){
        return Core.settings.getBool(ShaderMod.coresOn, true) && ShaderMod.inWorld();
    }

    static String install(){
        for(UnitType t : Vars.content.units()){
            float[] r = rings.get(t.name);
            if(r == null) continue;
            byType.put(t, r);
            colourByType.put(t, colours.get(t.name, Color.white));
        }
        Events.run(Trigger.draw, UnitCores::draw);
        Events.on(WorldLoadEvent.class, e -> {
            phase.clear();
            rate.clear();
        });
        return byType.size + " unit kind(s)";
    }

    private static void draw(){
        drawn = 0;
        if(!on() || byType.size == 0) return;
        Core.camera.bounds(view);
        view.grow(40f);
        LightTap tap = Vars.renderer.lights instanceof LightTap l ? l : null;
        float z = Draw.z();
        long frame = Core.graphics.getFrameId();
        for(Unit u : Groups.unit){
            float[] r = byType.get(u.type);
            if(r == null || !view.contains(u.x, u.y) || !u.isValid()) continue;
            Color col = colourByType.get(u.type);
            // firing: the cores spin up and brighten; after, they slow down again
            float heat = 0f;
            if(u.mounts != null) for(WeaponMount m : u.mounts) heat = Math.max(heat, m.heat);
            float want = 3f + 9f * Mathf.clamp(heat * 1.5f + (u.isShooting ? 0.3f : 0f));
            float now = Mathf.lerpDelta(rate.get(u.id, want), want, 0.04f);
            rate.put(u.id, now);
            float turn = phase.get(u.id, Mathf.randomSeed(u.id, 360f)) + now * Time.delta;
            phase.put(u.id, turn % 3600f);
            alive.add(u.id);
            float glow = 0.55f + 0.45f * Mathf.clamp((now - 3f) / 9f);
            float w = u.type.region.width * Draw.scl * Draw.xscl, h = u.type.region.height * Draw.scl * Draw.yscl;
            float side = u.rotation - 90f;
            // (above the dark of night, as the black hole: light of their own)
            Draw.z(Layer.light + 0.4f);
            Draw.blend(Blending.additive);
            for(int i = 0; i * 3 < r.length; i++){
                float cx = u.x + Angles.trnsx(side, r[i * 3] * w, r[i * 3 + 1] * h), cy = u.y + Angles.trnsy(side, r[i * 3] * w, r[i * 3 + 1] * h);
                float radius = r[i * 3 + 2] * w * 0.82f;
                float spin = (i % 2 == 0 ? turn : -turn * 1.15f) + i * 40f + side;
                core(cx, cy, radius, spin, col, glow, u.id * 7 + i);
                if(tap != null) tap.addAt(cx, cy, radius * 3.2f, col, 0.3f * glow, LightTap.upOf(u) * Scene.airLevel);
                drawn++;
            }
            Draw.blend();
        }
        Draw.reset();
        Draw.z(z);
        // forget units gone
        if(frame - lastSweep > 600){
            lastSweep = frame;
            IntSeq gone = new IntSeq();
            for(var it = phase.keys(); it.hasNext;){ int id = it.next(); if(!alive.contains(id)) gone.add(id); }
            for(int i = 0; i < gone.size; i++){ phase.remove(gone.get(i), 0f); rate.remove(gone.get(i), 0f); }
            alive.clear();
        }
    }

    /** One core: a faint field filling the ring, three curved blades turning round a bright heart, a thin rim. */
    private static void core(float x, float y, float radius, float spin, Color col, float glow, int seed){
        float pulse = 0.9f + 0.1f * Mathf.sin(Time.time * 0.08f + seed);
        float clear = tmp2.set(col).a(0f).toFloatBits();
        // the field, filling the ring softly
        tmp.set(col).a(0.18f * glow);
        Fill.light(x, y, 24, radius, tmp, tmp2.set(col).a(0.05f * glow));
        // the blades: each a curve from near the heart out towards the rim, bending back against the turn
        int segs = 8;
        for(int b = 0; b < 3; b++){
            float base = spin + b * 120f;
            for(int j = 0; j < segs; j++){
                float u0 = j / (float)segs, u1 = (j + 1) / (float)segs;
                float r0 = Mathf.lerp(radius * 0.22f, radius * 0.9f, u0), r1 = Mathf.lerp(radius * 0.22f, radius * 0.9f, u1);
                float a0 = base - 70f * u0, a1 = base - 70f * u1;
                // wide in the middle of the blade, to nothing at its tip
                float w0 = radius * 0.16f * Mathf.sin((0.15f + 0.85f * u0) * Mathf.PI) + 0.2f, w1 = radius * 0.16f * Mathf.sin((0.15f + 0.85f * u1) * Mathf.PI) + 0.2f;
                float al0 = Mathf.clamp(glow * pulse * (1f - 0.6f * u0)), al1 = Mathf.clamp(glow * pulse * (1f - 0.6f * u1));
                float m0 = tmp.set(col).lerp(Color.white, 0.45f * (1f - u0)).a(al0).toFloatBits(), m1 = tmp.set(col).lerp(Color.white, 0.45f * (1f - u1)).a(al1).toFloatBits();
                float x0 = x + Angles.trnsx(a0, r0), y0 = y + Angles.trnsy(a0, r0), x1 = x + Angles.trnsx(a1, r1), y1 = y + Angles.trnsy(a1, r1);
                // across the blade
                float n0x = Angles.trnsx(a0, 1f), n0y = Angles.trnsy(a0, 1f), n1x = Angles.trnsx(a1, 1f), n1y = Angles.trnsy(a1, 1f);
                float s0x = -n0y * w0, s0y = n0x * w0, s1x = -n1y * w1, s1y = n1x * w1;
                Fill.quad(x0, y0, m0, x0 + s0x, y0 + s0y, clear, x1 + s1x, y1 + s1y, clear, x1, y1, m1);
                Fill.quad(x0, y0, m0, x0 - s0x, y0 - s0y, clear, x1 - s1x, y1 - s1y, clear, x1, y1, m1);
            }
        }
        // a thin rim just inside the ring, brighter on a part that runs round with the blades
        int rs = 32;
        float ri = radius * 0.86f, ro = radius * 0.98f;
        for(int j = 0; j < rs; j++){
            float a0 = 360f * j / rs, a1 = 360f * (j + 1) / rs;
            float b0 = 0.35f + 0.65f * Math.max(Mathf.cosDeg(a0 - spin * 1.5f), 0f), b1 = 0.35f + 0.65f * Math.max(Mathf.cosDeg(a1 - spin * 1.5f), 0f);
            float c0 = tmp.set(col).a(Mathf.clamp(0.5f * glow * b0)).toFloatBits(), c1 = tmp.set(col).a(Mathf.clamp(0.5f * glow * b1)).toFloatBits();
            float rm = (ri + ro) / 2f;
            Fill.quad(x + Mathf.cosDeg(a0) * ri, y + Mathf.sinDeg(a0) * ri, clear, x + Mathf.cosDeg(a0) * rm, y + Mathf.sinDeg(a0) * rm, c0,
                x + Mathf.cosDeg(a1) * rm, y + Mathf.sinDeg(a1) * rm, c1, x + Mathf.cosDeg(a1) * ri, y + Mathf.sinDeg(a1) * ri, clear);
            Fill.quad(x + Mathf.cosDeg(a0) * rm, y + Mathf.sinDeg(a0) * rm, c0, x + Mathf.cosDeg(a0) * ro, y + Mathf.sinDeg(a0) * ro, clear,
                x + Mathf.cosDeg(a1) * ro, y + Mathf.sinDeg(a1) * ro, clear, x + Mathf.cosDeg(a1) * rm, y + Mathf.sinDeg(a1) * rm, c1);
        }
        // the heart
        tmp.set(col).lerp(Color.white, 0.5f).a(Mathf.clamp(0.9f * glow * pulse));
        Fill.light(x, y, 16, radius * 0.38f, tmp, tmp2.set(col).a(0f));
        tmp.set(Color.white).a(Mathf.clamp(0.85f * glow));
        Fill.light(x, y, 12, radius * 0.15f, tmp, tmp2.set(Color.white).a(0f));
    }
}
