package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.abilities.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;

import java.lang.reflect.Field;

/**
 * Unit abilities made readable (a friend of the maker: "abilities feel implicit - show their cooldowns and areas").
 * The game shows a repair field, a status field (oxynoe's overclock) and a shield regen field only as a wave the moment
 * it fires, an energy or suppression field only as its orb, and a unit's force field or shield arc not at all while it
 * is broken. Each is drawn here as a hologram dial at the edge of its area (the style the maker chose, "B"):
 *   ticks     a ring of small ticks at the edge of the area, turning slowly
 *   charge    the edge fills clockwise from the top as the ability's timer runs, a bright dot at its head; full = ready
 *   fire      when the timer comes round (the ability went off), a ring runs out from the edge and the ticks flash
 *   badge     a small round sign next to the unit for each ability (cross = repair, chevron = status, hexagon = shield,
 *             bolt = energy, diamond = suppression)
 * A force field or shield arc shows only while it is broken (where the game shows nothing): a dial filling as the
 * shield grows back from its debt (on breaking the game takes cooldown * regen off the shield, below zero), and while
 * it is up and hurt, a thin arc of how much of it is left.
 * The dials of units the player is not near are faint (the strength setting); near the cursor or the player's own
 * unit they are full. Timers are read from the abilities' own (protected) fields: each unit has its own copy.
 */
public class Abilities{
    private static final Rect view = new Rect();
    private static final Color c = new Color(), dark = new Color(0f, 0f, 0f, 1f);
    /** Per unit and ability (unit id * 8 + index): the share of the timer last frame, and when it last went off. */
    private static final IntFloatMap lastShare = new IntFloatMap(), firedAt = new IntFloatMap();
    private static final IntSet seen = new IntSet();
    private static float cleanAt;

    private static Field repairTimer, statusTimer, regenTimer, energyTimer, suppressTimer;

    private static final int kRepair = 0, kStatus = 1, kRegen = 2, kEnergy = 3, kSuppress = 4, kForce = 5;

    public static boolean install(){
        repairTimer = field(RepairFieldAbility.class, "healTimer");
        statusTimer = field(StatusFieldAbility.class, "timer");
        regenTimer = field(ShieldRegenFieldAbility.class, "timer");
        energyTimer = field(EnergyFieldAbility.class, "timer");
        suppressTimer = field(SuppressionFieldAbility.class, "timer");
        Events.run(Trigger.draw, Abilities::draw);
        return repairTimer != null && statusTimer != null && regenTimer != null && energyTimer != null && suppressTimer != null;
    }

    /** Whether the health rule of a unit's team makes its force field larger: up to v160.8 of the game, where ForceFieldAbility.scaledMax said so. */
    private static final boolean scaledFields = hasScaledFields();

    private static boolean hasScaledFields(){
        for(var method : ForceFieldAbility.class.getDeclaredMethods()) if(method.getName().equals("scaledMax")) return true;
        return false;
    }

    /**
     * What a unit's force field holds when it is whole. Since v160.9 that is the ability's own number (the health rule
     * weakens the shots instead) and scaledMax is gone: calling it stopped the game (NoSuchMethodError), so it is
     * worked out here for both.
     */
    static float fullShield(ForceFieldAbility field, Unit unit){
        return scaledFields ? field.max * Vars.state.rules.unitHealth(unit.team) : field.max;
    }

    private static Field field(Class<?> type, String name){
        try{
            Field f = type.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }catch(Throwable t){
            Log.err("[mshaders] ability timer " + type.getSimpleName() + "." + name + " not readable", t);
            return null;
        }
    }

    private static float read(Field f, Object o){
        if(f == null) return 0f;
        try{
            return f.getFloat(o);
        }catch(Throwable t){
            return 0f;
        }
    }

    private static void draw(){
        if(!Core.settings.getBool(ShaderMod.abilitiesOn, true) || !ShaderMod.inWorld()) return;
        int mode = Core.settings.getInt(ShaderMod.abilitiesMode, 2);
        if(mode <= 0) return;
        float far = mode == 1 ? 0f : ShaderMod.percent(ShaderMod.abilitiesStrength, 100) * 0.5f;
        Core.camera.bounds(view);
        float scale = Math.max(Vars.renderer.getDisplayScale(), 0.01f);
        Vec2 mouse = Core.input.mouseWorld();
        Unit own = Vars.player == null ? null : Vars.player.unit();
        Draw.draw(Layer.overlayUI - 0.5f, () -> {
            seen.clear();
            Groups.unit.each(u -> {
                if(!u.isValid() || u.abilities.length == 0) return;
                // only the player's own team (the maker: other teams' dials are not ours to read)
                if(u.team != Vars.player.team()) return;
                int ring = 0, badge = 0;
                for(int i = 0; i < u.abilities.length && i < 8; i++){
                    Ability a = u.abilities[i];
                    int kind;
                    float r, share;
                    boolean show = true;
                    Color col;
                    if(a instanceof RepairFieldAbility f){
                        kind = kRepair; r = f.range; share = read(repairTimer, f) / Math.max(f.reload, 1f); col = Pal.heal;
                    }else if(a instanceof StatusFieldAbility f){
                        kind = kStatus; r = f.range; share = read(statusTimer, f) / Math.max(f.reload, 1f);
                        col = f.effect != null && f.effect.color != null ? f.effect.color : Pal.accent;
                    }else if(a instanceof ShieldRegenFieldAbility f){
                        kind = kRegen; r = f.range; share = read(regenTimer, f) / Math.max(f.reload, 1f); col = u.type.shieldColor(u);
                    }else if(a instanceof EnergyFieldAbility f){
                        kind = kEnergy; r = f.range; share = read(energyTimer, f) / Math.max(f.reload, 1f); col = f.color;
                    }else if(a instanceof SuppressionFieldAbility f){
                        kind = kSuppress; r = f.range; share = read(suppressTimer, f) / Math.max(f.reload, 1f); col = f.color;
                    }else if(a instanceof ForceFieldAbility f){
                        kind = kForce; r = f.radius; col = u.type.shieldColor(u);
                        float debt = Math.max(f.cooldown * f.regen, 0.001f), max = Math.max(fullShield(f, u), 0.001f);
                        // broken: growing back from -debt to 0; up: what is left of it (shown only when hurt)
                        share = u.shield <= 0f ? 1f + u.shield / debt : -u.shield / max;
                        show = u.shield <= 0f || u.shield < max * 0.98f;
                    }else if(a instanceof ShieldArcAbility f){
                        kind = kForce; r = f.radius; col = f.color != null ? f.color : u.type.shieldColor(u);
                        float debt = Math.max(f.cooldown * f.regen, 0.001f), max = Math.max(f.scaledMax(u), 0.001f);
                        share = f.data <= 0f ? 1f + f.data / debt : -f.data / max;
                        show = f.data <= 0f || f.data < max * 0.98f;
                    }else continue;
                    if(col == null) col = Pal.accent;
                    int key = u.id * 8 + i;
                    seen.add(key);
                    // the timer came round: it went off
                    float before = lastShare.get(key, -1f);
                    if(share >= 0f && before >= 0.7f && share < before - 0.4f) firedAt.put(key, Time.time);
                    lastShare.put(key, share);
                    if(!show || r <= 0f) continue;
                    float reach = r + 2f + ring * 5f + 30f;
                    if(!view.overlaps(u.x - reach, u.y - reach, reach * 2f, reach * 2f)) continue;
                    // near the cursor or the player's own unit: full; else faint
                    float near = u == own ? 1f : Mathf.clamp(1f - (mouse.dst(u.x, u.y) - r) / 48f);
                    float alpha = Mathf.lerp(far, 1f, near);
                    if(alpha > 0.01f){
                        dial(u, kind, r + 2f + ring * 5f, share, col, alpha, near, scale, Time.time - firedAt.get(key, -1000f));
                        badge(u, kind, badge, col, alpha, scale, share);
                    }
                    ring++;
                    badge++;
                }
            });
            Draw.reset();
            // forget units that are gone, now and then (here, once this frame's units are counted)
            forget();
        });
    }

    private static void forget(){
        if(Time.time > cleanAt || Time.time < cleanAt - 600f){
            cleanAt = Time.time + 300f;
            IntSeq gone = new IntSeq();
            for(var e : lastShare.entries()) if(!seen.contains(e.key)) gone.add(e.key);
            for(int i = 0; i < gone.size; i++){
                lastShare.remove(gone.get(i), 0f);
                firedAt.remove(gone.get(i), 0f);
            }
        }
    }

    /** At least that many screen pixels wide, in world units. */
    private static float px(float world, float pixels, float scale){
        return Math.max(world, pixels / scale);
    }

    /**
     * The dial: share 0..1 = the timer (1 = ready), below 0 = what is left of a shield that is up (a thin arc only).
     * since = ticks since it last went off. near = 1 by the cursor or the player's own unit: away from them the area's
     * disc is left out and the ticks are faint, so that a crowd of units does not cover the screen with rings.
     */
    private static void dial(Unit u, int kind, float r, float share, Color col, float alpha, float near, float scale, float since){
        float x = u.x, y = u.y;
        float flash = since >= 0f && since < 30f ? 1f - since / 30f : 0f;
        if(share < 0f){
            // a shield that is up and hurt: a thin arc of what is left, no ticks
            float left = -share;
            Lines.stroke(px(2.2f, 3f, scale));
            Draw.color(dark, 0.35f * alpha);
            Lines.circle(x, y, r);
            Lines.stroke(px(1.2f, 1.6f, scale));
            Draw.color(c.set(col).a(0.75f * alpha));
            Lines.arc(x, y, r, left, 90f - left * 360f, 72);
            return;
        }
        share = Mathf.clamp(share);
        boolean ready = share >= 0.999f;
        // a faint disc over the area
        float disc = (0.045f * near + 0.06f * flash) * alpha;
        if(disc > 0.002f){
            Draw.color(c.set(col).a(disc));
            Fill.circle(x, y, r);
        }
        // the ticks, turning slowly (broken shields: the other way, and dashed)
        int n = Mathf.clamp((int)(r / 3f) / 4 * 4, 24, 96);
        float turn = (kind == kForce ? -1f : 1f) * Time.time * 0.15f + Math.floorMod(u.id, 1000) * 7.3f;
        float tickA = Mathf.clamp(0.5f + 0.5f * flash + (ready ? 0.15f * Mathf.absin(Time.time, 8f, 1f) : 0f)) * alpha * Mathf.lerp(0.3f, 1f, near);
        for(int i = 0; i < n; i++){
            if(kind == kForce && i % 2 == 1) continue;
            boolean major = i % 4 == 0;
            float ang = turn + i * 360f / n;
            float len = major ? px(Math.min(7f, r * 0.1f), 7f, scale) : px(Math.min(3f, r * 0.05f), 3.5f, scale);
            float cx = Mathf.cosDeg(ang), cy = Mathf.sinDeg(ang);
            Lines.stroke(px(major ? 1.1f : 0.8f, major ? 1.8f : 1.2f, scale));
            Draw.color(c.set(col).a(tickA * (major ? 1f : 0.65f)));
            Lines.line(x + cx * (r - len), y + cy * (r - len), x + cx * r, y + cy * r, false);
        }
        // the charge: a dark bed under the whole edge, the bright part filling clockwise from the top
        float ro = r + px(2.4f, 3f, scale);
        Lines.stroke(px(2f, 3.4f, scale));
        Draw.color(dark, 0.22f * alpha);
        Lines.circle(x, y, ro);
        Lines.stroke(px(1.6f, 2.4f, scale));
        Draw.color(c.set(col).a((ready ? 0.95f : 0.8f) * alpha));
        if(share > 0.002f) Lines.arc(x, y, ro, share, 90f - share * 360f, Math.max(12, (int)(ro / 2f)));
        // the head of the fill
        if(!ready && share > 0.002f){
            float ang = 90f - share * 360f;
            Draw.color(dark, 0.5f * alpha);
            Fill.circle(x + Mathf.cosDeg(ang) * ro, y + Mathf.sinDeg(ang) * ro, px(2.2f, 3.4f, scale));
            Draw.color(c.set(Color.white).lerp(col, 0.25f).a(alpha));
            Fill.circle(x + Mathf.cosDeg(ang) * ro, y + Mathf.sinDeg(ang) * ro, px(1.4f, 2.2f, scale));
        }
        // a mark at the top: where the fill starts
        Draw.color(c.set(col).a(0.9f * alpha));
        Lines.stroke(px(1f, 1.5f, scale));
        Lines.line(x, y + ro - 3.5f, x, y + ro + 3.5f);
        // went off: a ring running out from the edge
        if(flash > 0f){
            float out = Interp.pow2Out.apply(1f - flash);
            Lines.stroke(px(2.4f, 3f, scale) * flash);
            Draw.color(c.set(col).a(flash * alpha));
            Lines.circle(x, y, ro + out * 26f);
        }
    }

    /** The sign of the ability next to the unit (above it, to the right; several stack to the right). */
    private static void badge(Unit u, int kind, int index, Color col, float alpha, float scale, float share){
        float s = px(3.4f, 6f, scale);
        float bx = u.x + u.hitSize * 0.55f + s + index * s * 2.3f, by = u.y + u.hitSize * 0.55f + s;
        Draw.color(dark, 0.55f * alpha);
        Fill.circle(bx, by, s + px(0.6f, 1f, scale));
        // a small ring round the sign: how far the timer has come
        Lines.stroke(px(0.7f, 1.2f, scale));
        Draw.color(c.set(col).a(0.35f * alpha));
        Lines.circle(bx, by, s);
        if(share > 0f){
            Draw.color(c.set(col).a(0.95f * alpha));
            Lines.arc(bx, by, s, Mathf.clamp(share), 90f - Mathf.clamp(share) * 360f, 24);
        }
        Draw.color(c.set(col).a(alpha));
        Lines.stroke(px(0.7f, 1.3f, scale));
        float h = s * 0.55f;
        switch(kind){
            case kRepair -> {
                Lines.line(bx - h, by, bx + h, by);
                Lines.line(bx, by - h, bx, by + h);
            }
            case kStatus -> {
                Lines.line(bx - h, by - h * 0.3f, bx, by + h * 0.5f);
                Lines.line(bx, by + h * 0.5f, bx + h, by - h * 0.3f);
                Lines.line(bx - h, by - h * 0.9f, bx, by - h * 0.1f);
                Lines.line(bx, by - h * 0.1f, bx + h, by - h * 0.9f);
            }
            case kRegen, kForce -> Lines.poly(bx, by, 6, h, 30f);
            case kEnergy -> {
                Lines.line(bx + h * 0.3f, by + h, bx - h * 0.35f, by);
                Lines.line(bx - h * 0.35f, by, bx + h * 0.35f, by);
                Lines.line(bx + h * 0.35f, by, bx - h * 0.3f, by - h);
            }
            case kSuppress -> Lines.poly(bx, by, 4, h, 0f);
        }
    }
}
