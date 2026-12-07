package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.Teams.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.type.weapons.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;

/**
 * Big shots, of turrets and of units: the muzzle flashes (a short real light, so the blocks round it are lit on the side
 * facing it and throw shadows away from it), and a bright crescent - the front of the blast - runs out the way the
 * shot went and fades, bending the picture a little at its front. A shot that is charged first (lancer, vela, corvus)
 * gathers light at the muzzle while it charges, and the space round it is pulled in, until it lets go.
 * (Asked for by players: "when a unit charges, the space round it warps; when it fires a big gun, a shock wave".)
 *
 * Nothing is hooked: the game simulates every turret and every unit's weapons on each client as well (only aim and
 * "shooting" are sent), so a shot is seen here as its heat jumping up to 1 (WeaponMount.heat, TurretBuild.heat - set by
 * the game for each bullet that comes out), and charging as WeaponMount.charge / TurretBuild.charge (0 .. 1 over the
 * charge time). Small guns are left out (shake and damage say how big a shot is), and so are fast-firing ones scaled
 * down, so a battle does not turn into a light show; beams that last (meltdown, lustre) and sprays are left out.
 */
public class ShotFx{
    /** The shots of late: x, y (the muzzle), the time (Time.time), how far the crescent runs, the direction (degrees), how big (0..1), the colour. */
    static final int kept = 16;
    private static final float[] shotX = new float[kept], shotY = new float[kept], shotAt = new float[kept], shotR = new float[kept],
        shotDir = new float[kept], shotS = new float[kept], shotH = new float[kept];
    /** How strong each shot is drawn for the crowd it came in (Crowd: many shots at once, each weaker). */
    private static final float[] shotDim = new float[kept];
    private static final Crowd crowd = new Crowd(30f);
    /** Shots that are a black hole letting go: a whole ring all round, not a crescent ahead. */
    private static final boolean[] shotRing = new boolean[kept];
    /** The black holes of the last frame (x, y, charge, reach) and their colours: one that was full and is gone has fired. */
    private static final float[] lastHoles = new float[16 * 4];
    private static final Color[] lastHoleColor = new Color[16];
    private static int lastHoleCount;
    private static final Color[] shotColor = new Color[kept];
    private static int next;
    private static final float[] uniforms = new float[kept * 4], dirs = new float[kept * 4];
    /** Charging in view this frame: x, y, charge 0..1, reach (world units); and their colours and heights. */
    static final int chargesKept = 16;
    private static final float[] charges = new float[chargesKept * 4], chargeH = new float[chargesKept], chargeDir = new float[chargesKept],
        chargeHole = new float[chargesKept];
    private static final Color[] chargeColor = new Color[chargesKept];
    private static int chargeCount;
    private static final float[] chargeUniforms = new float[chargesKept * 4], holeUniforms = new float[chargesKept * 4];

    /** Big laser beams in view this frame (corvus): x, y of the start, share of its life gone, length; and cos, sin, width. */
    static final int beamsKept = 4;
    private static final float[] beams = new float[beamsKept * 4], beamDirs = new float[beamsKept * 4];
    private static int beamCount;
    /** Test kit: a beam held at x, y, direction, share of its life gone, length, width. */
    static float[] holdBeam;

    /** Turrets near the view (looked up every few frames) and what was last seen of each: heat, the frame. */
    private static final Seq<Building> turrets = new Seq<>();
    private static long lastLook = -100;
    private static final IntMap<float[]> turretSeen = new IntMap<>();
    private static final ObjectMap<WeaponMount, float[]> mountSeen = new ObjectMap<>();
    private static long lastSweep;
    private static final Rect view = new Rect();
    private static final Color tmp = new Color(), tmp2 = new Color();
    /** Test kit (set by reflection): a shot held at x, y, direction, bigness, share of its life gone; a charge held at x, y, direction, charge, reach. */
    static float[] hold, holdCharge;
    /** Test kit: a count of the shots and charging frames seen. */
    static int seenShots, seenCharges;
    /** Test kit: which guns made them (block or unit name, count). */
    static final ObjectIntMap<String> seenBy = new ObjectIntMap<>();

    static{
        for(int i = 0; i < kept; i++) shotColor[i] = new Color();
        for(int i = 0; i < chargesKept; i++){ chargeColor[i] = new Color(); lastHoleColor[i] = new Color(); }
    }

    static boolean on(){
        return Core.settings.getBool(ShaderMod.shotsOn, true) && ShaderMod.inWorld();
    }

    static String install(){
        Events.run(Trigger.update, ShotFx::watch);
        Events.run(Trigger.draw, ShotFx::draw);
        Events.on(WorldLoadEvent.class, e -> {
            turretSeen.clear();
            mountSeen.clear();
            turrets.clear();
            for(int i = 0; i < kept; i++) shotR[i] = 0f;
            chargeCount = 0;
        });
        // (which guns charge long enough to be a black hole)
        StringBuilder holes = new StringBuilder();
        for(UnitType u : Vars.content.units()) for(Weapon w : u.weapons) if(w.shoot != null && hole(w.shoot.firstShotDelay) > 0f && holes.indexOf(u.name + " ") < 0) holes.append(u.name).append(' ');
        for(var b : Vars.content.blocks()) if(b instanceof Turret t && hole(t.shoot.firstShotDelay) > 0f) holes.append(b.name).append(' ');
        return "on (charges that become a black hole: " + (holes.length() == 0 ? "none" : holes.toString().trim()) + ")";
    }

    // ---- how big a shot is ----

    /** 0 = leave it out .. 1 = a heavy gun. From the screen shake the game gives it, its damage, and how fast it fires. */
    static float bigness(float shake, BulletType b, float reload, float size){
        if(b == null) return 0f;
        float dmg = b.damage + b.splashDamage;
        float s = Math.max(shake / 4f, dmg / 300f) * (0.6f + 0.1f * Math.min(size, 5f));
        // a gun that fires several times a second: hardly any (spectre, cyclone, reign's rapid gun)
        s *= Mathf.clamp(reload / 25f, 0.3f, 1f);
        s = Mathf.clamp(s);
        return s < 0.2f ? 0f : s;
    }

    static boolean skipWeapon(Weapon w){
        return w instanceof PointDefenseWeapon || w instanceof PointDefenseBulletWeapon || w instanceof RepairBeamWeapon
            || w instanceof BuildWeapon || w instanceof MineWeapon || w.bullet == null;
    }

    static boolean skipTurret(Building b){
        return !(b instanceof TurretBuild) || b instanceof LaserTurret.LaserTurretBuild || b instanceof ContinuousTurret.ContinuousTurretBuild
            || b.block instanceof LiquidTurret;
    }

    static Color colourOf(BulletType b, Color out){
        Color c = b == null ? Color.white : b.hitColor != null && !b.hitColor.equals(Color.white) ? b.hitColor : b.lightColor != null ? b.lightColor : Color.white;
        // white-hot at the heart: half way to white, and never darker than a warm glow
        return out.set(c).lerp(Color.white, 0.45f).a(1f);
    }

    /** A shot seen (or made by the test kit): the crescent and the flash start now. */
    static void add(float x, float y, float dir, float s, Color c, float height, float size){
        int i = next;
        next = (next + 1) % kept;
        shotX[i] = x;
        shotY[i] = y;
        shotAt[i] = Time.time;
        shotR[i] = 10f + 34f * s + size * 3f;
        shotDir[i] = dir;
        shotS[i] = s;
        shotH[i] = height;
        shotColor[i].set(c);
        shotRing[i] = false;
        crowd.add();
        shotDim[i] = crowd.strength();
        seenShots++;
    }

    /** A black hole lets go: a ring of light all round, the space round it thrown out, a white flash at its heart. */
    static void release(float x, float y, float reach, Color c, float height){
        int i = next;
        next = (next + 1) % kept;
        shotX[i] = x;
        shotY[i] = y;
        shotAt[i] = Time.time;
        shotR[i] = reach * 2.4f;
        shotDir[i] = 0f;
        shotS[i] = 1f;
        shotDim[i] = 1f;
        shotH[i] = height;
        shotColor[i].set(c);
        shotRing[i] = true;
    }

    static float life(float far){
        return 10f + far * 0.16f;
    }

    // ---- watching for shots ----

    private static void watch(){
        chargeCount = 0;
        if(!on() || Vars.state.isMenu()) return;
        if(hold != null){
            float s = hold[3], far = 10f + 34f * s + 9f;
            int i = kept - 1;
            shotX[i] = hold[0];
            shotY[i] = hold[1];
            shotR[i] = far;
            shotDir[i] = hold[2];
            shotS[i] = s;
            shotDim[i] = 1f;
            shotH[i] = 12f;
            shotAt[i] = Time.time - hold[4] * life(far);
            shotColor[i].set(1f, 0.85f, 0.55f, 1f);
            shotRing[i] = hold.length > 5 && hold[5] > 0.5f;
            if(shotRing[i]){
                shotR[i] = 43f * 2.4f;
                shotS[i] = 1f;
                shotDim[i] = 1f;
                shotAt[i] = Time.time - hold[4] * life(shotR[i]);
                shotColor[i].set(0.75f, 1f, 0.8f, 1f);
            }
        }
        if(holdCharge != null) charging(holdCharge[0], holdCharge[1], holdCharge[2], holdCharge[3], holdCharge[4], tmp.set(0.55f, 1f, 0.6f, 1f), 8f,
            holdCharge.length > 5 ? holdCharge[5] : 0f);
        long frame = Core.graphics.getFrameId();
        Core.camera.bounds(view);
        view.grow(64f);
        beamCount = 0;
        if(holdBeam != null) beam(holdBeam[0], holdBeam[1], holdBeam[2], holdBeam[3], holdBeam[4], holdBeam[5]);
        for(Bullet b : Groups.bullet){
            if(beamCount >= beamsKept) break;
            // a heavy laser (corvus): the beam itself is an instant line that lasts a moment
            if(!(b.type instanceof LaserBulletType l) || l.width < 30f) continue;
            float len = b.fdata > 0f ? b.fdata : l.length;
            float ex = b.x + Angles.trnsx(b.rotation(), len), ey = b.y + Angles.trnsy(b.rotation(), len);
            if(!view.overlaps(Math.min(b.x, ex) - l.width, Math.min(b.y, ey) - l.width, Math.abs(ex - b.x) + l.width * 2f, Math.abs(ey - b.y) + l.width * 2f)) continue;
            beam(b.x, b.y, b.rotation(), b.fin(), len, l.width);
        }
        if(frame - lastLook >= 10){
            lastLook = frame;
            turrets.clear();
            float cx = view.x + view.width / 2f, cy = view.y + view.height / 2f, reach = Mathf.dst(view.width, view.height) / 2f;
            for(TeamData data : Vars.state.teams.present){
                Vars.indexer.eachBlock(data.team, cx, cy, reach, b -> b instanceof TurretBuild, turrets::add);
            }
        }
        float chargeOn = ShaderMod.percent(ShaderMod.shotsCharge, 100);
        for(int i = 0; i < turrets.size; i++){
            Building b = turrets.get(i);
            if(!b.isValid() || !view.contains(b.x, b.y) || skipTurret(b)) continue;
            TurretBuild t = (TurretBuild)b;
            Turret block = (Turret)t.block;
            float[] m = turretSeen.get(t.id);
            if(m == null) turretSeen.put(t.id, m = new float[]{t.heat, frame, -999f});
            boolean fresh = m[1] >= frame - 1.5f;
            float rot = t.rotation;
            float mx = t.x + Angles.trnsx(rot - 90f, block.shootX, block.shootY), my = t.y + Angles.trnsy(rot - 90f, block.shootX, block.shootY);
            BulletType ammo = t.peekAmmo();
            float height = block.size * Vars.tilesize * 0.5f;
            // (one front at a time from a gun: a fast one makes one every 18 ticks at most)
            if(fresh && t.heat > m[0] + 0.25f && Time.time - m[2] >= 18f){
                float s = bigness(block.shake, ammo, block.reload, block.size);
                if(s > 0f){
                    m[2] = Time.time;
                    add(mx, my, rot, s, colourOf(ammo, tmp), height, block.size);
                    seenBy.increment(block.name);
                }
            }
            if(t.charge > 0.001f && chargeOn > 0f) charging(mx, my, rot, t.charge, 8f + block.size * 6f, colourOf(ammo, tmp), height, hole(block.shoot.firstShotDelay));
            m[0] = t.heat;
            m[1] = frame;
        }
        for(Unit u : Groups.unit){
            if(!view.contains(u.x, u.y) || u.mounts == null) continue;
            float height = LightTap.upOf(u) * Scene.airLevel + u.hitSize * 0.25f;
            for(WeaponMount mount : u.mounts){
                Weapon w = mount.weapon;
                if(skipWeapon(w)) continue;
                float[] m = mountSeen.get(mount);
                if(m == null) mountSeen.put(mount, m = new float[]{mount.heat, frame, -999f});
                boolean fresh = m[1] >= frame - 1.5f;
                boolean fired = fresh && mount.heat > m[0] + 0.25f && Time.time - m[2] >= 18f, charge = mount.charging && mount.charge > 0.001f && chargeOn > 0f;
                if(fired || charge){
                    float mountX = u.x + Angles.trnsx(u.rotation - 90f, w.x, w.y), mountY = u.y + Angles.trnsy(u.rotation - 90f, w.x, w.y);
                    float wRot = u.rotation - 90f + (w.rotate ? mount.rotation : w.baseRotation);
                    float mx = mountX + Angles.trnsx(wRot, w.shootX, w.shootY), my = mountY + Angles.trnsy(wRot, w.shootX, w.shootY);
                    float size = u.hitSize / Vars.tilesize;
                    if(fired){
                        float s = bigness(w.shake, w.bullet, w.reload, size);
                        if(s > 0f){
                            m[2] = Time.time;
                            add(mx, my, wRot + 90f, s, colourOf(w.bullet, tmp), height, size);
                            seenBy.increment(u.type.name);
                        }
                    }
                    if(charge) charging(mx, my, wRot + 90f, mount.charge, 8f + u.hitSize * 0.6f, colourOf(w.bullet, tmp), height, hole(w.shoot.firstShotDelay));
                }
                m[0] = mount.heat;
                m[1] = frame;
            }
        }
        // a black hole that was (nearly) full last frame and is gone now has let go
        for(int j = 0; j < lastHoleCount; j++){
            float lx = lastHoles[j * 4], ly = lastHoles[j * 4 + 1];
            if(lastHoles[j * 4 + 2] < 0.8f) continue;
            boolean still = false;
            for(int i = 0; i < chargeCount; i++) if(chargeHole[i] > 0f && Mathf.dst(charges[i * 4], charges[i * 4 + 1], lx, ly) < 10f) still = true;
            if(!still) release(lx, ly, lastHoles[j * 4 + 3], lastHoleColor[j], 8f);
        }
        lastHoleCount = 0;
        for(int i = 0; i < chargeCount; i++){
            if(chargeHole[i] <= 0f) continue;
            System.arraycopy(charges, i * 4, lastHoles, lastHoleCount * 4, 4);
            lastHoleColor[lastHoleCount++].set(chargeColor[i]);
        }
        // forget what has not been seen for a while (units that died, turrets taken down)
        if(frame - lastSweep > 600){
            lastSweep = frame;
            for(var it = mountSeen.values().iterator(); it.hasNext();) if(it.next()[1] < frame - 600) it.remove();
            for(var it = turretSeen.values().iterator(); it.hasNext();) if(it.next()[1] < frame - 600) it.remove();
        }
    }

    /**
     * How much a charge is a black hole (0 .. 1): a long, slow charge (corvus gathers for over a second) curls in on itself -
     * a dark heart, a bright disc spinning round it, the space round it bent and swirled; a quick one (lancer) only glows.
     */
    static float hole(float delay){
        return Mathf.clamp((delay - 50f) / 30f);
    }

    private static void beam(float x, float y, float dir, float k, float len, float width){
        if(beamCount >= beamsKept) return;
        int i = beamCount++;
        beams[i * 4] = x;
        beams[i * 4 + 1] = y;
        beams[i * 4 + 2] = k;
        beams[i * 4 + 3] = len;
        beamDirs[i * 4] = Mathf.cosDeg(dir);
        beamDirs[i * 4 + 1] = Mathf.sinDeg(dir);
        beamDirs[i * 4 + 2] = width;
        beamDirs[i * 4 + 3] = 0f;
    }

    private static void charging(float x, float y, float dir, float c, float reach, Color colour, float height, float hole){
        if(chargeCount >= chargesKept) return;
        int i = chargeCount++;
        // (a black hole reaches further: the swirl round it is the show)
        reach *= 1f + 0.8f * hole;
        chargeHole[i] = hole;
        charges[i * 4] = x;
        charges[i * 4 + 1] = y;
        charges[i * 4 + 2] = c;
        charges[i * 4 + 3] = reach;
        chargeH[i] = height;
        chargeDir[i] = dir;
        chargeColor[i].set(colour);
        seenCharges++;
    }

    // ---- drawing ----

    private static void draw(){
        if(!on()) return;
        float flash = ShaderMod.percent(ShaderMod.shotsFlash, 100), glow = ShaderMod.percent(ShaderMod.shotsGlow, 100), chargeOn = ShaderMod.percent(ShaderMod.shotsCharge, 100);
        LightTap tap = Vars.renderer.lights instanceof LightTap l ? l : null;
        Core.camera.bounds(view);
        float z = Draw.z();
        // (inside the range the game blooms - Layer.bullet .. Layer.effect - so the bright parts glow further)
        Draw.z(Layer.effect - 0.015f);
        Draw.blend(Blending.additive);
        for(int i = 0; i < kept; i++){
            float far = shotR[i];
            if(far <= 0f) continue;
            float age = Time.time - shotAt[i], life = life(far);
            if(age < 0f || age >= life){
                if(age >= life && !(hold != null && i == kept - 1)) shotR[i] = 0f;
                continue;
            }
            if(!view.overlaps(shotX[i] - far * 2f, shotY[i] - far * 2f, far * 4f, far * 4f)) continue;
            float k = age / life, s = shotS[i];
            // (a black hole letting go is one of its kind: never dimmed for a crowd)
            float dim = shotRing[i] ? 1f : shotDim[i];
            if(shotRing[i]){
                burst(shotX[i], shotY[i], far, k, age, shotColor[i], shotH[i], flash, glow, tap);
                continue;
            }
            // the flash: at once, gone in a few ticks
            float fl = Mathf.clamp(1f - age / (5f + 6f * s));
            if(fl > 0f){
                if(tap != null && flash > 0f){
                    tmp.set(Color.white).lerp(shotColor[i], Mathf.clamp(age / 4f));
                    tap.addAt(shotX[i] + Angles.trnsx(shotDir[i], 4f), shotY[i] + Angles.trnsy(shotDir[i], 4f), (24f + 70f * s) * (0.7f + 0.3f * fl) * (0.55f + 0.45f * dim), tmp, Mathf.clamp(fl * fl * flash * (0.5f + 0.5f * s) * dim), shotH[i]);
                }
                if(glow > 0f){
                    tmp.set(shotColor[i]).lerp(Color.white, 0.5f * fl).a(Mathf.clamp(0.75f * fl * glow * dim));
                    Fill.light(shotX[i], shotY[i], 20, 6f + 18f * s, tmp, tmp2.set(shotColor[i]).a(0f));
                }
            }
            if(glow > 0f) crescent(shotX[i], shotY[i], shotDir[i], far, k, s, shotColor[i], glow * dim);
        }
        if(chargeOn > 0f){
            // (many black holes at once - a pack of corvus - each dimmer, or together they burn the picture white)
            int holes = 0;
            for(int i = 0; i < chargeCount; i++) if(chargeHole[i] > 0f) holes++;
            float crowd = 1f / (1f + 0.3f * Math.max(holes - 1, 0));
            for(int i = 0; i < chargeCount; i++){
                float x = charges[i * 4], y = charges[i * 4 + 1], c = charges[i * 4 + 2], reach = charges[i * 4 + 3];
                if(!view.overlaps(x - reach, y - reach, reach * 2f, reach * 2f)) continue;
                Color col = chargeColor[i];
                float h = chargeHole[i];
                if(h > 0f){
                    // (above the dark of night: a black hole's disc and strands are light of their own, and dimmed by the night they were all but gone)
                    Draw.z(Layer.light + 0.5f);
                    blackHole(x, y, c, reach, h, col, chargeOn * crowd, i);
                    Draw.z(Layer.effect - 0.015f);
                    Draw.blend(Blending.additive);
                    // (a dimmer light than a plain charge: the dark round it is the point, and the strands show against it)
                    if(tap != null) tap.addAt(x, y, 10f + reach * 0.9f * c, col, Mathf.clamp((0.08f + 0.22f * c) * chargeOn * crowd), chargeH[i]);
                    continue;
                }
                // the heart: grows and brightens as the charge fills, with a quick flutter near the end
                float pulse = 1f + 0.12f * c * Mathf.sin(Time.time * 0.9f + i);
                tmp.set(col).lerp(Color.white, 0.35f * c).a(Mathf.clamp((0.25f + 0.55f * c) * chargeOn));
                Fill.light(x, y, 20, (4f + reach * 0.55f * c) * pulse, tmp, tmp2.set(col).a(0f));
                tmp.set(Color.white).a(Mathf.clamp(0.7f * c * chargeOn));
                Fill.light(x, y, 12, (1.5f + reach * 0.15f * c) * pulse, tmp, tmp2.set(col).a(0f));
                // motes drawn in along spirals from the edge of the reach
                for(int j = 0; j < 10; j++){
                    float phase = (Time.time / (34f - 14f * c) + j / 10f) % 1f;
                    float r = reach * (1f - phase) * (0.6f + 0.4f * c);
                    float ang = j * 36f + phase * 140f + i * 37f;
                    float a = Mathf.clamp(phase * 3f) * Mathf.clamp((1f - phase) * 4f) * (0.25f + 0.6f * c) * chargeOn;
                    // soft specks of light, brighter as they near the heart
                    tmp.set(col).lerp(Color.white, 0.5f).a(Mathf.clamp(a * (0.6f + 0.6f * phase)));
                    Fill.light(x + Angles.trnsx(ang, r), y + Angles.trnsy(ang, r), 8, 1.2f + 1.6f * c, tmp, tmp2.set(col).a(0f));
                }
                Draw.reset();
                if(tap != null) tap.addAt(x, y, 8f + reach * 1.3f * c, col, Mathf.clamp((0.1f + 0.35f * c) * chargeOn), chargeH[i]);
            }
        }
        Draw.blend();
        Draw.reset();
        Draw.z(z);
    }

    /** A black hole letting go: a white flash at the heart, a bright ring thrown out all round, a real light that dies fast. */
    private static void burst(float x, float y, float far, float k, float age, Color c, float height, float flash, float glow, LightTap tap){
        float fl = Mathf.clamp(1f - age / 12f);
        if(fl > 0f){
            if(tap != null && flash > 0f) tap.addAt(x, y, far * 1.6f * (0.7f + 0.3f * fl), tmp.set(Color.white).lerp(c, Mathf.clamp(age / 6f)), Mathf.clamp(fl * fl * flash), height);
            if(glow > 0f){
                tmp.set(Color.white).a(Mathf.clamp(0.75f * fl * fl * glow));
                Fill.light(x, y, 24, 4f + far * 0.1f * (1.5f - fl * 0.5f), tmp, tmp2.set(c).a(0f));
            }
        }
        if(glow <= 0f) return;
        float ease = 1f - (1f - k) * (1f - k) * (1f - k);
        float r = 2f + far * ease, fade = (1f - k) * (1f - k), thick = (3f + far * 0.12f) * (1f - 0.6f * k);
        float a = Mathf.clamp(fade * 0.9f * glow);
        ring(x, y, r, thick * 2.4f, tmp.set(c).a(a * 0.3f).toFloatBits(), tmp2.set(c).a(0f).toFloatBits());
        ring(x, y, r, thick, tmp.set(c).lerp(Color.white, 0.5f * (1f - k)).a(a).toFloatBits(), tmp2.set(c).a(0f).toFloatBits());
    }

    /** A soft full ring: bright along r, clear at both edges (the outer edge sharper). */
    private static void ring(float x, float y, float r, float thick, float mid, float clear){
        int segs = 48;
        float ri = Math.max(r - thick, 0f), ro = r + thick * 0.5f;
        for(int j = 0; j < segs; j++){
            float c0 = Mathf.cosDeg(360f * j / segs), s0 = Mathf.sinDeg(360f * j / segs), c1 = Mathf.cosDeg(360f * (j + 1) / segs), s1 = Mathf.sinDeg(360f * (j + 1) / segs);
            Fill.quad(x + c0 * ri, y + s0 * ri, clear, x + c0 * r, y + s0 * r, mid, x + c1 * r, y + s1 * r, mid, x + c1 * ri, y + s1 * ri, clear);
            Fill.quad(x + c0 * r, y + s0 * r, mid, x + c0 * ro, y + s0 * ro, clear, x + c1 * ro, y + s1 * ro, clear, x + c1 * r, y + s1 * r, mid);
        }
    }

    /** The edge of the dark heart of a black hole (world units); the last step of the frame darkens inside it. */
    static float horizon(float c, float reach, float h){
        return reach * (0.02f + 0.18f * c) * h;
    }

    /**
     * A charge that is a black hole: round its dark heart (made dark in the last step of the frame) a disc of light spins
     * fast - brighter on the side coming towards us, with streaks winding in - and specks are pulled in along tight
     * spirals, stretched as they fall, quicker as they near it.
     */
    private static void blackHole(float x, float y, float c, float reach, float h, Color col, float on, int i){
        float rh = horizon(c, reach, h);
        float spin = Time.time * (1.2f + 2.3f * c) + i * 61f;
        float r1 = rh * 1.15f, r2 = rh * (2.8f + 1.2f * c), rm = rh * 1.5f;
        int segs = 40;
        float base = Mathf.clamp((0.25f + 0.95f * c) * on);
        // first a soft shade round it (the light round it bent away), so the disc shows on bright ground too
        Draw.blend(Blending.normal);
        Fill.light(x, y, 32, r2 * 1.5f, tmp.set(0f, 0f, 0f, Mathf.clamp(0.45f * c * h * on)), tmp2.set(0f, 0f, 0f, 0f));
        Draw.blend(Blending.additive);
        for(int j = 0; j < segs; j++){
            float a0 = 360f * j / segs, a1 = 360f * (j + 1) / segs;
            float b0 = disc(a0, spin), b1 = disc(a1, spin);
            float hot0 = tmp.set(col).lerp(Color.white, 0.55f * b0).a(Mathf.clamp(base * b0)).toFloatBits();
            float hot1 = tmp.set(col).lerp(Color.white, 0.55f * b1).a(Mathf.clamp(base * b1)).toFloatBits();
            float clear = tmp2.set(col).a(0f).toFloatBits();
            float c0 = Mathf.cosDeg(a0), s0 = Mathf.sinDeg(a0), c1 = Mathf.cosDeg(a1), s1 = Mathf.sinDeg(a1);
            // inner edge sharp (the disc ends where nothing can stay round the hole), outer edge long and soft
            Fill.quad(x + c0 * r1, y + s0 * r1, clear, x + c0 * rm, y + s0 * rm, hot0, x + c1 * rm, y + s1 * rm, hot1, x + c1 * r1, y + s1 * r1, clear);
            Fill.quad(x + c0 * rm, y + s0 * rm, hot0, x + c0 * r2, y + s0 * r2, clear, x + c1 * r2, y + s1 * r2, clear, x + c1 * rm, y + s1 * rm, hot1);
        }
        // streams of light torn off and pulled in: a few long soft strands winding in to the disc, thinning and
        // brightening as they near it, a glow running along them inwards; each one is drawn in over its life (its outer
        // end follows it in) and a new one starts somewhere else
        streams(x, y, c, reach, r1, col, base, spin, i);
        // a faint wide halo of the disc's light
        tmp.set(col).a(Mathf.clamp(0.22f * base));
        Fill.light(x, y, 24, r2 * 1.8f, tmp, tmp2.set(col).a(0f));
        // specks falling in: from the edge of the reach, winding two turns, faster and brighter as they near the disc
        for(int j = 0; j < 16; j++){
            float phase = (Time.time / (80f - 30f * c) + j / 16f) % 1f;
            float fall = phase * phase;
            float r = Mathf.lerp(reach * (0.7f + 0.3f * c), r1, fall);
            float ang = j * 22.5f + i * 37f + fall * 720f + spin * 0.3f;
            float a = Mathf.clamp(phase * 4f) * Mathf.clamp((1f - phase) * 6f) * (0.3f + 0.6f * c) * on;
            tmp.set(col).lerp(Color.white, 0.35f).a(Mathf.clamp(a * 0.8f));
            float px = x + Angles.trnsx(ang, r), py = y + Angles.trnsy(ang, r);
            // stretched along their path as they fall (a short streak behind each speck)
            float ang2 = ang - (5f + 18f * fall), r2b = r + (reach * 0.05f) * (1f - fall);
            // (a thin wedge: as wide as the speck at its head, to nothing at its tail)
            float tx = x + Angles.trnsx(ang2, r2b), ty = y + Angles.trnsy(ang2, r2b);
            float nx = -(ty - py), ny = tx - px, nl = Math.max(Mathf.len(nx, ny), 0.001f), w = (0.35f + 0.45f * c) / nl;
            float head = tmp.toFloatBits(), tail = tmp2.set(col).a(0f).toFloatBits();
            Fill.quad(px + nx * w, py + ny * w, head, px - nx * w, py - ny * w, head, tx, ty, tail, tx, ty, tail);
            Fill.light(px, py, 8, 1f + 1.4f * c, tmp, tmp2.set(col).a(0f));
        }
        Draw.reset();
    }

    private static void streams(float x, float y, float c, float reach, float r1, Color col, float base, float spin, int i){
        float period = 160f - 50f * c, rOut = reach * (1.3f + 0.5f * c);
        int n = 36;
        for(int k = 0; k < 4; k++){
            float run = Time.time / period + k / 4f + i * 0.37f, t = run % 1f;
            float life = Mathf.sin(t * Mathf.PI);
            if(life <= 0.01f) continue;
            // (the strand stays where it is - it does not turn as a whole, which looked like a line spinning; what moves is the
            // gas along it, in clumps, faster as it nears the hole)
            float a0 = k * 90f + i * 53f + (int)run * 137f;
            float start = t * 0.3f;   // the outer end follows it in, a little
            float px = 0f, py = 0f, pnx = 0f, pny = 0f, pa = 0f, pw = 0f;
            for(int j = 0; j <= n; j++){
                float u = Mathf.lerp(start, 1f, j / (float)n);
                float r = Mathf.lerp(rOut, r1, (float)Math.pow(u, 0.8f));
                float ang = a0 + 250f * (float)Math.pow(u, 1.5f) + 7f * Mathf.sin(u * 9f + k * 2.1f + Time.time * 0.02f) * (1f - u);
                float qx = x + Angles.trnsx(ang, r), qy = y + Angles.trnsy(ang, r);
                float w = (2f + 4f * c) * (1f - 0.6f * u) * (0.65f + 0.45f * Mathf.sin(u * 13f + k * 3.3f + Time.time * 0.03f));
                // clumps of gas running in: a wave along the strand whose crests move inwards, quicker near the hole (u squared),
                // with a second, slower one so the clumps are uneven; between them the strand is thin and faint
                float flow = u * u * 7f - Time.time * (0.012f + 0.01f * c) + k * 0.31f;
                float clump = Mathf.clamp((Mathf.sin(flow * Mathf.PI2) * 0.6f + Mathf.sin(flow * 2.7f + k) * 0.4f) * 1.4f + 0.35f);
                float glowAlong = 0.15f + 0.85f * clump * clump;
                float al = Mathf.clamp(life * Math.min(base * 2f, 1f) * (0.6f + 0.4f * u) * glowAlong * Mathf.clamp((u - start) * 8f) * Mathf.clamp((1f - u) * 12f));
                // across the strand: the sideways direction at this point
                float nx = -Mathf.sinDeg(ang), ny = Mathf.cosDeg(ang);
                if(j > 0){
                    float m0 = tmp.set(col).lerp(Color.white, 0.3f + 0.5f * u).a(pa).toFloatBits();
                    float m1 = tmp.set(col).lerp(Color.white, 0.3f + 0.5f * u).a(al).toFloatBits();
                    float cl = tmp2.set(col).a(0f).toFloatBits();
                    // a wide soft glow round the strand first
                    float g0 = tmp.set(col).a(pa * 0.35f).toFloatBits(), g1 = tmp.set(col).a(al * 0.35f).toFloatBits(), pw3 = pw * 3f, w3 = w * 3f;
                    Fill.quad(px, py, g0, px + pnx * pw3, py + pny * pw3, cl, qx + nx * w3, qy + ny * w3, cl, qx, qy, g1);
                    Fill.quad(px, py, g0, px - pnx * pw3, py - pny * pw3, cl, qx - nx * w3, qy - ny * w3, cl, qx, qy, g1);
                    Fill.quad(px, py, m0, px + pnx * pw, py + pny * pw, cl, qx + nx * w, qy + ny * w, cl, qx, qy, m1);
                    Fill.quad(px, py, m0, px - pnx * pw, py - pny * pw, cl, qx - nx * w, qy - ny * w, cl, qx, qy, m1);
                }
                px = qx; py = qy; pnx = nx; pny = ny; pa = al; pw = w;
            }
        }
    }

    /** How bright the disc is at that angle: one side brighter (coming towards us), with two streaks winding round. */
    private static float disc(float ang, float spin){
        float beam = 0.55f + 0.45f * Mathf.cosDeg(ang - spin);
        float streak = 0.75f + 0.25f * Mathf.sinDeg(2f * ang + spin * 1.7f);
        return beam * streak;
    }

    /**
     * The front of the blast: an arc in front of the muzzle, widest straight ahead and tapering to nothing at its ends,
     * soft on both edges (bright along its middle). It runs out fast and slows, thins and fades.
     */
    private static void crescent(float x, float y, float dir, float far, float k, float s, Color c, float glow){
        float ease = 1f - (1f - k) * (1f - k) * (1f - k);
        float r = 3f + far * ease;
        float fade = (1f - k) * (1f - k);
        float thick = (2f + 6f * s) * (1f - 0.55f * k);
        float half = 55f - 15f * k;   // degrees either side of straight ahead
        float a = Mathf.clamp(fade * (0.65f + 0.35f * s) * glow);
        // a wide soft halo first, then the bright front
        band(x, y, dir, r, thick * 2.6f, half + 8f, tmp.set(c).a(a * 0.28f).toFloatBits(), tmp2.set(c).a(0f).toFloatBits());
        float mid = tmp.set(c).lerp(Color.white, 0.4f * (1f - k)).a(a).toFloatBits(), clear = tmp2.set(c).a(0f).toFloatBits();
        band(x, y, dir, r, thick, half, mid, clear);
    }

    /** One soft arc: bright along r, clear at both edges, widest straight ahead and tapering to nothing at the ends. */
    private static void band(float x, float y, float dir, float r, float thick, float half, float mid, float clear){
        int segs = 18;
        for(int j = 0; j < segs; j++){
            float t0 = -1f + 2f * j / segs, t1 = -1f + 2f * (j + 1) / segs;
            float a0 = dir + t0 * half, a1 = dir + t1 * half;
            // taper: full ahead, none at the tips
            float w0 = thick * Mathf.cos(t0 * Mathf.halfPi), w1 = thick * Mathf.cos(t1 * Mathf.halfPi);
            // (the middle line bulges ahead a little: a crescent, not a plain arc)
            float r0 = r + w0 * 0.5f, r1 = r + w1 * 0.5f;
            float cx0 = Mathf.cosDeg(a0), sy0 = Mathf.sinDeg(a0), cx1 = Mathf.cosDeg(a1), sy1 = Mathf.sinDeg(a1);
            // inner half: clear -> bright
            Fill.quad(x + cx0 * (r0 - w0), y + sy0 * (r0 - w0), clear,
                x + cx0 * r0, y + sy0 * r0, mid,
                x + cx1 * r1, y + sy1 * r1, mid,
                x + cx1 * (r1 - w1), y + sy1 * (r1 - w1), clear);
            // outer half: bright -> clear (thinner: the front is sharp)
            float o0 = w0 * 0.55f, o1 = w1 * 0.55f;
            Fill.quad(x + cx0 * r0, y + sy0 * r0, mid,
                x + cx0 * (r0 + o0), y + sy0 * (r0 + o0), clear,
                x + cx1 * (r1 + o1), y + sy1 * (r1 + o1), clear,
                x + cx1 * r1, y + sy1 * r1, mid);
        }
    }

    // ---- the last step of the frame: the picture bent at the crescent's front, and pulled in round a charge ----

    /** u_shots (x, y, age, reach; reach 0 = not in use), u_shotDirs (cos, sin, how big, life), u_charges (x, y, charge, reach), u_shotWave, u_chargeWarp. */
    static void apply(Shader s){
        boolean on = on();
        float wave = on ? ShaderMod.percent(ShaderMod.shotsWave, 100) : 0f, warp = on && !Core.settings.getBool("mshaders-test-nowarp", false) ? ShaderMod.percent(ShaderMod.shotsCharge, 100) : 0f;
        int live = 0;
        for(int i = 0; i < kept; i++){
            float age = Time.time - shotAt[i], far = shotR[i], life = life(far);
            boolean ok = far > 0f && age >= 0f && age < life;
            if(ok) live++;
            uniforms[i * 4] = shotX[i];
            uniforms[i * 4 + 1] = shotY[i];
            uniforms[i * 4 + 2] = age;
            uniforms[i * 4 + 3] = ok ? far : 0f;
            // (a ring all round: no direction)
            dirs[i * 4] = shotRing[i] ? 0f : Mathf.cosDeg(shotDir[i]);
            dirs[i * 4 + 1] = shotRing[i] ? 0f : Mathf.sinDeg(shotDir[i]);
            // how strongly the front bends the picture: 0.8 for the smallest, 3 for the biggest, all of it weaker in a crowd
            // (only the part above 0.8 was: a swarm of small shots still bent everything - found in review)
            dirs[i * 4 + 2] = (0.8f + 2.2f * shotS[i]) * (shotRing[i] || Core.settings.getBool("mshaders-test-nocrowdpost", false) ? 1f : shotDim[i]);
            dirs[i * 4 + 3] = life;
        }
        System.arraycopy(charges, 0, chargeUniforms, 0, chargeCount * 4);
        java.util.Arrays.fill(chargeUniforms, chargeCount * 4, chargesKept * 4, 0f);
        java.util.Arrays.fill(holeUniforms, 0f);
        for(int i = 0; i < chargeCount; i++){
            float h = chargeHole[i];
            if(h <= 0f) continue;
            holeUniforms[i * 4] = horizon(charges[i * 4 + 2], charges[i * 4 + 3], h);
            holeUniforms[i * 4 + 1] = chargeColor[i].r;
            holeUniforms[i * 4 + 2] = chargeColor[i].g;
            holeUniforms[i * 4 + 3] = chargeColor[i].b;
        }
        if(s.hasUniform("u_shotWave")) s.setUniformf("u_shotWave", live > 0 || beamCount > 0 ? wave : 0f);
        for(int i = beamCount; i < beamsKept; i++) beams[i * 4 + 3] = 0f;
        if(s.hasUniform("u_beams[0]") || s.hasUniform("u_beams")) s.setUniform4fv("u_beams", beams, 0, beamsKept * 4);
        if(s.hasUniform("u_beamDirs[0]") || s.hasUniform("u_beamDirs")) s.setUniform4fv("u_beamDirs", beamDirs, 0, beamsKept * 4);
        if(s.hasUniform("u_chargeWarp")) s.setUniformf("u_chargeWarp", chargeCount > 0 ? warp : 0f);
        if(s.hasUniform("u_shots[0]") || s.hasUniform("u_shots")) s.setUniform4fv("u_shots", uniforms, 0, kept * 4);
        if(s.hasUniform("u_shotDirs[0]") || s.hasUniform("u_shotDirs")) s.setUniform4fv("u_shotDirs", dirs, 0, kept * 4);
        if(s.hasUniform("u_charges[0]") || s.hasUniform("u_charges")) s.setUniform4fv("u_charges", chargeUniforms, 0, chargesKept * 4);
        if(s.hasUniform("u_chargeHoles[0]") || s.hasUniform("u_chargeHoles")) s.setUniform4fv("u_chargeHoles", holeUniforms, 0, chargesKept * 4);
    }
}
