package mshaders;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.math.*;
import arc.math.geom.*;
import mindustry.graphics.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.entities.*;
import mindustry.entities.Effect.*;

/**
 * Explosions. The game shows an explosion with an effect from Fx (flakExplosion, blastExplosion, massiveExplosion,
 * dynamicExplosion for a building or unit that is destroyed, reactorExplosion ...). Their drawing is wrapped: the first
 * time such an effect is drawn, its place and size are taken, and the last step of the frame (mshaders-post.frag) bends
 * the picture in a ring that runs out from there - a shock wave.
 * (Explosions out of view make no wave - nor need any.)
 *
 * Scorch marks: the game leaves one where a unit dies or a generator blows up, none where a shell bursts. Every burst on
 * the ground (not the flak that bursts in the air) leaves a dark mark here, with a few streaks thrown outwards, that
 * fades over half a minute or so.
 *
 * And a flash: for a moment the explosion is a strong light on the ground (LightTap), so that the blocks around it are
 * lit on the side that faces it and throw their shadows away from it, on a bright map as on a dark one.
 */
public class Blasts{
    /** The explosions of late: x, y, the time (Time.time), how far the wave runs (world units). */
    private static final int kept = 16;
    private static final float[] blastX = new float[kept], blastY = new float[kept], blastAt = new float[kept], blastR = new float[kept];
    private static final int[] blastId = new int[kept];
    /** Whether each explosion has been put into the grid of WaveField yet. */
    private static final boolean[] blastFed = new boolean[kept];
    /** How strong each explosion is drawn for the crowd it came in (Crowd: a swarm's missiles bursting, each weaker). */
    private static final float[] blastDim = new float[kept];
    private static final Crowd crowd = new Crowd(40f);
    private static int next, tests;
    private static final float[] uniforms = new float[kept * 4], dims = new float[kept];

    /** How far the wave of each explosion runs, by the name of its effect in Fx; others named "...xplosion" get a third of how far they are drawn. */
    private static final ObjectFloatMap<String> reach = new ObjectFloatMap<>();
    static{
        reach.put("flakExplosion", 16f);
        reach.put("titanExplosionFrag", 16f);
        reach.put("plasticExplosion", 24f);
        reach.put("plasticExplosionFlak", 24f);
        reach.put("blastExplosion", 26f);
        reach.put("sapExplosion", 24f);
        reach.put("explosion", 30f);
        reach.put("massiveExplosion", 40f);
        reach.put("flakExplosionBig", 40f);
        reach.put("sparkExplosion", 40f);
        reach.put("titanExplosionSmall", 36f);
        reach.put("scatheExplosionSmall", 40f);
        reach.put("titanExplosion", 56f);
        reach.put("scatheExplosion", 56f);
        reach.put("titanExplosionLarge", 72f);
        reach.put("coreExplosion", 100f);
        reach.put("reactorExplosion", 170f);
        reach.put("impactReactorExplosion", 210f);
    }

    private static final Color flashColor = new Color(1f, 0.86f, 0.62f), tint = new Color();

    /** Scorch marks: x, y, the time, size (world units); more than the waves, as they last longer. */
    private static final int marksKept = 96;
    private static final float[] markX = new float[marksKept], markY = new float[marksKept], markAt = new float[marksKept], markR = new float[marksKept];
    private static int nextMark;
    /** How long a mark lasts, ticks: the setting, in seconds (5 by default - in a long battle they pile up). */
    private static float markLife(){
        return 60f * Math.max(Core.settings.getInt(ShaderMod.blastsScorchTime, 5), 1);
    }

    /**
     * Shells that burst where they come down: the bullets in flight that hit the ground with a blast (splash damage),
     * by id - where each was last seen and how wide its blast is. When one is gone, it burst there. (Artillery - the
     * shells of ripples, hails, howitzers - shows its burst with the effect Fx.flakExplosion, the same as flak bursting
     * in the air, so the effect alone cannot tell them apart: "the turrets' shots too", the maker asked.)
     */
    private static final IntMap<float[]> shells = new IntMap<>();
    private static final IntSet seenShells = new IntSet();

    private static void watchShells(){
        if(Vars.state.isPaused() || !Core.settings.getBool(ShaderMod.blastsOn, true) || ShaderMod.percent(ShaderMod.blastsScorch, 100) <= 0f){
            if(!Vars.state.isPaused()) shells.clear();
            return;
        }
        seenShells.clear();
        for(mindustry.gen.Bullet b : mindustry.gen.Groups.bullet){
            var type = b.type;
            if(type == null || !type.collidesGround || type.splashDamageRadius <= 0f || type instanceof mindustry.entities.bullet.FlakBulletType) continue;
            seenShells.add(b.id);
            float[] at = shells.get(b.id);
            if(at == null) shells.put(b.id, at = new float[3]);
            at[0] = b.x;
            at[1] = b.y;
            at[2] = b.absorbed ? -1f : type.splashDamageRadius;
        }
        for(var it = shells.entries().iterator(); it.hasNext();){
            var entry = it.next();
            if(seenShells.contains(entry.key)) continue;
            float[] at = entry.value;
            // (stopped by a shield: no mark)
            if(at[2] > 0f) mark(at[0], at[1], Time.time, at[2] * 1.3f);
            it.remove();
        }
    }

    /**
     * Missiles that are units (scathe's, disrupt's, quell's...): they burst by dying, their blast a shot fired on death.
     * The game draws that burst small or not at all - a scathe missile as a massiveExplosion and seven more where its
     * pieces land (each a small wave, and together taken for a crowd and made fainter), a disrupt missile with nothing
     * (Fx.none) - so the mod saw no explosion there, or eight small ones. The maker passed on: "the after-blast of big
     * missiles - scathe's, disrupt's - should be bigger". Here the death of such a unit is one explosion as wide as its
     * blast, and the small ones the game draws in it a moment after are left out (missileBig).
     * How far the wave of each kind of unit runs (0: not a missile), worked out once.
     */
    private static final ObjectFloatMap<mindustry.type.UnitType> missileReach = new ObjectFloatMap<>();
    /** The missile blasts of late (x, y, Time.time, reach): explosions drawn inside one soon after are part of it. */
    private static final int bigKept = 8;
    private static final float[] bigX = new float[bigKept], bigY = new float[bigKept], bigAt = new float[bigKept], bigR = new float[bigKept];

    /** How far the blast of a missile unit of that kind runs; 0 for a unit that is no missile. */
    static float missileReach(mindustry.type.UnitType type){
        float r = missileReach.get(type, -1f);
        if(r >= 0f) return r;
        // (missiles only: a crawler too blows itself up with a blast fired on death, and every crawler of a wave had
        // become a missile's burst, swallowing the explosions around it - found in review)
        if(!(type instanceof mindustry.type.unit.MissileUnitType)){
            missileReach.put(type, 0f);
            return 0f;
        }
        float splash = 0f;
        for(var w : type.weapons){
            if(!w.shootOnDeath || w.bullet == null) continue;
            splash = Math.max(splash, w.bullet.splashDamageRadius);
            // (its pieces, which burst further out: as far as they fly, and their own blast)
            var frag = w.bullet.fragBullet;
            if(frag != null && frag.splashDamageRadius > 0f) splash = Math.max(splash, (frag.speed * frag.lifetime * 0.5f + frag.splashDamageRadius) * 0.8f);
        }
        // a blast wider than the damage it does (scathe's 65 -> 122, between a large titan shell and a core blowing up;
        // disrupt's 25 -> 58, a little more than a unit's death - at 40 it hardly differed from what was there)
        r = splash > 0f ? Mathf.clamp(splash * 1.6f + 18f, 24f, 200f) * Core.settings.getInt("mshaders-test-missilescale", 100) / 100f : 0f;
        missileReach.put(type, r);
        return r;
    }

    /**
     * The missile units in flight, by id: where each was last seen and how far its blast runs. One that is gone burst
     * there. (Watched like the shells: the game fires no event for a missile running out of time - UnitDestroyEvent
     * never came for one in the tests.)
     */
    private static final IntMap<float[]> missiles = new IntMap<>();
    /** The missile units themselves, by id: one that is gone but did not die (hidden by the fog on a client, taken into a payload) did not burst. */
    private static final IntMap<mindustry.gen.Unit> missileUnits = new IntMap<>();
    private static final IntSet seenMissiles = new IntSet();

    private static void watchMissiles(){
        if(Vars.state.isPaused()) return;
        if(!Core.settings.getBool(ShaderMod.blastsOn, true) || Core.settings.getBool("mshaders-test-nomissileblast", false) || !Vars.state.isPlaying() && !MenuWorld.showing()){
            missiles.clear();
            missileUnits.clear();
            return;
        }
        seenMissiles.clear();
        for(mindustry.gen.Unit u : mindustry.gen.Groups.unit){
            if(u.type == null) continue;
            float far = missileReach(u.type);
            if(far <= 0f) continue;
            seenMissiles.add(u.id);
            float[] at = missiles.get(u.id);
            if(at == null) missiles.put(u.id, at = new float[3]);
            missileUnits.put(u.id, u);
            at[0] = u.x;
            at[1] = u.y;
            at[2] = far;
        }
        if(missiles.size == seenMissiles.size) return;
        for(var it = missiles.entries().iterator(); it.hasNext();){
            var entry = it.next();
            if(seenMissiles.contains(entry.key)) continue;
            float[] at = entry.value;
            var unit = missileUnits.remove(entry.key);
            if(unit != null && (unit.dead() || unit.health <= 0f)) missileBurst(entry.key, at[0], at[1], at[2]);
            it.remove();
        }
    }

    private static void missileBurst(int id, float x, float y, float far){
        if(Core.settings.getBool("mshaders-test-missilelog", false)) Log.info("[mshaders] missile burst at @,@, reach @", (int)x, (int)y, far);
        // (out of view: as for any other explosion, nothing - its wave is not seen)
        Rect view = Core.camera.bounds(Tmp.r3);
        if(!view.overlaps(x - far, y - far, far * 2f, far * 2f)) return;
        // (into the slot of the oldest: in a heavy fight a burst still being kept went before its 45 ticks were up)
        int slot = 0;
        for(int i = 1; i < bigKept; i++) if(bigR[i] <= 0f && bigR[slot] > 0f || (bigR[i] > 0f) == (bigR[slot] > 0f) && bigAt[i] < bigAt[slot]) slot = i;
        bigX[slot] = x;
        bigY[slot] = y;
        bigAt[slot] = Time.time;
        bigR[slot] = far;
        // The game draws the missile's own death (its explosion, the shot fired on death) in the frame it dies - drawn
        // before this sees it gone (Trigger.update comes before the units are updated). Taken as explosions of their own,
        // they made a second, smaller wave inside this one: taken back.
        for(int i = 0; i < kept; i++){
            if(blastId[i] == 0 || blastId[i] <= -100000 || blastR[i] >= far * 0.75f) continue;
            float age = Time.time - blastAt[i];
            if(age >= -1f && age <= 4f && Mathf.within(blastX[i], blastY[i], x, y, far * 1.1f)) blastId[i] = 0;
        }
        add(-100000 - id, x, y, Time.time, far);
        // in the air or on the ground, it comes down where it bursts: a mark (none on water)
        mark(x, y, Time.time, far);
    }

    /** Whether an explosion seen now at x, y reaching "far" is only a piece of a missile's blast taken already. */
    private static boolean missileBig(float x, float y, float far){
        for(int i = 0; i < bigKept; i++){
            if(bigR[i] <= 0f) continue;
            float age = Time.time - bigAt[i];
            if(age < -1f || age > 45f) continue;
            if(far < bigR[i] * 0.75f && Mathf.within(x, y, bigX[i], bigY[i], bigR[i] * 1.1f)) return true;
        }
        return false;
    }

    public static int install(){
        // a new world (a map, a save, a menu scene, a preview): the missiles of the one before are gone, they did not burst
        Events.on(ResetEvent.class, e -> {
            missiles.clear();
            missileUnits.clear();
            java.util.Arrays.fill(bigR, 0f);
        });
        Events.run(Trigger.update, Blasts::watchMissiles);
        Events.run(Trigger.update, Blasts::watchShells);
        Events.run(Trigger.draw, Blasts::flashes);
        Events.run(Trigger.draw, Blasts::scorches);
        Events.run(Trigger.draw, Blasts::dust);
        int wrapped = 0;
        for(java.lang.reflect.Field field : Fx.class.getFields()){
            if(field.getType() != Effect.class || !field.getName().toLowerCase().contains("xplosion")) continue;
            try{
                Effect effect = (Effect)field.get(null);
                if(effect == null) continue;
                String name = field.getName();
                boolean dynamic = name.equals("dynamicExplosion");
                // flak bursts in the air: no mark on the ground
                boolean marks = !name.toLowerCase().contains("flak");
                float far = reach.get(name, Mathf.clamp(effect.clip * 0.3f, 14f, 120f));
                Cons<EffectContainer> draw = effect.renderer;
                effect.renderer = e -> {
                    // the size of a dynamic explosion is in its rotation (how strong it is, about 1 .. 8)
                    if(e.id != 0) seen(e, dynamic ? Mathf.clamp(e.rotation * 14f, 18f, 140f) : far, marks);
                    draw.get(e);
                };
                wrapped++;
            }catch(Throwable t){
                Log.err("[mshaders] explosion effect " + field.getName() + " left as it is", t);
            }
        }
        return wrapped;
    }

    /**
     * The explosion effects seen already, by id, with when (Time.time): each is taken once. (They were looked for among
     * the 16 kept above - with more than 16 bursting at once, a swarm's missiles, each had been pushed out by the others
     * by its next frame and was taken again, every frame it was drawn: the same burst put into the waves over and over,
     * bending the picture beyond recognition.)
     */
    private static final IntFloatMap seenIds = new IntFloatMap();

    private static void seen(EffectContainer e, float far, boolean marks){
        if(seenIds.containsKey(e.id)) return;
        // (now and then: those long over - no explosion effect lasts four seconds)
        // Never emptied all at once: with more than that many seen in four seconds (a swarm) the effects still being
        // drawn were all taken again on their next frame - the very thing this map is for. Kept a shorter time instead.
        if(seenIds.size > 1024 && Core.graphics.getFrameId() % 30 == 0){
            float keep = seenIds.size > 8192 ? 90f : 240f;
            for(var it = seenIds.entries().iterator(); it.hasNext();) if(Time.time - it.next().value > keep) it.remove();
        }
        seenIds.put(e.id, Time.time);
        // (inside the blast of a missile just taken: part of it)
        if(missileBig(e.x, e.y, far)) return;
        add(e.id, e.x, e.y, Time.time - e.time, far);
        if(marks) mark(e.x, e.y, Time.time - e.time, far);
    }

    /** A scorch mark from elsewhere (a fire that burnt there, Burns.java), now, as from a blast that far. */
    static void scorch(float x, float y, float far){
        if(!Core.settings.getBool(ShaderMod.blastsOn, true) || ShaderMod.percent(ShaderMod.blastsScorch, 100) <= 0f) return;
        mark(x, y, Time.time, far);
    }

    private static void mark(float x, float y, float at, float far){
        // only on ground that takes it (not on water or deep liquid, as the game's own decals)
        var tile = Vars.world.tileWorld(x, y);
        if(tile == null || !tile.floor().hasSurface()) return;
        markX[nextMark] = x;
        markY[nextMark] = y;
        markAt[nextMark] = at;
        float r = Math.min(far * 0.45f + 4f, 60f);
        // one burst seen twice (by its effect and by its shell): one mark, the larger
        for(int i = 0; i < marksKept; i++){
            if(markR[i] > 0f && Math.abs(markAt[i] - at) < 12f && Mathf.within(markX[i], markY[i], x, y, Math.max(r, markR[i]) * 0.5f)){
                markR[i] = Math.max(markR[i], r);
                return;
            }
        }
        markR[nextMark] = r;
        nextMark = (nextMark + 1) % marksKept;
    }

    private static final Color soot = new Color();

    /**
     * The scorch marks in view, on the layer of the game's own scorch marks (over the ground, under the buildings): a
     * soft dark patch, darker in the middle, and streaks of soot thrown outwards, each mark its own; they fade out.
     */
    private static void scorches(){
        if(!Core.settings.getBool(ShaderMod.blastsOn, true)) return;
        float strength = ShaderMod.percent(ShaderMod.blastsScorch, 100);
        if(strength <= 0f) return;
        TextureRegion soft = Core.atlas.find("circle-shadow");
        if(!soft.found()) return;
        Rect view = Core.camera.bounds(Tmp.r2);
        float markLife = markLife();
        Draw.z(Layer.scorch + 0.1f);
        for(int i = 0; i < marksKept; i++){
            float r = markR[i];
            if(r <= 0f) continue;
            float age = Time.time - markAt[i];
            if(age < 0f || age > markLife){
                if(age > markLife) markR[i] = 0f;
                continue;
            }
            float x = markX[i], y = markY[i];
            if(!view.overlaps(x - r * 2f, y - r * 2f, r * 4f, r * 4f)) continue;
            // dark at once, then fading: slowly at first, faster towards the end
            float k = age / markLife, a = Mathf.clamp(age / 4f) * (1f - k * k) * Math.min(strength, 2f);
            long seed = (long)(x * 31f) * 73856093L ^ (long)(y * 17f) * 19349663L;
            // the patch: two soft blobs, the inner one darker
            soot.set(0.05f, 0.04f, 0.035f, 0.42f * a);
            Draw.color(soot);
            Draw.rect(soft, x, y, r * 2.6f, r * 2.6f, Mathf.randomSeed(seed) * 360f);
            soot.a = 0.35f * a;
            Draw.color(soot);
            // (placed by the mark's own numbers: placed at random anew every frame, it shook - "it flickers a little")
            Draw.rect(soft, x + (Mathf.randomSeed(seed + 2L) - 0.5f) * r * 0.3f, y + (Mathf.randomSeed(seed + 3L) - 0.5f) * r * 0.3f, r * 1.3f, r * 1.3f);
            // streaks of soot thrown outwards
            int streaks = 5 + (int)(Mathf.randomSeed(seed + 1L) * 5f);
            // (soft, stretched blobs: drawn as sharp triangles they made a black star)
            soot.a = 0.28f * a;
            Draw.color(soot);
            for(int s = 0; s < streaks; s++){
                float angle = Mathf.randomSeed(seed + 10L + s) * 360f, len = r * (0.8f + 0.9f * Mathf.randomSeed(seed + 40L + s));
                float w = r * (0.30f + 0.20f * Mathf.randomSeed(seed + 70L + s));
                Draw.rect(soft, x + Angles.trnsx(angle, len * 0.5f), y + Angles.trnsy(angle, len * 0.5f), len * 1.1f, w, angle);
            }
        }
        Draw.color();
    }

    private static final Color dustColor = new Color();

    /**
     * Dust thrown up off the ground by a large explosion: a ring of soft clouds in the colour of the ground there,
     * that runs outwards from the blast, slowing, and settles. (Small bursts throw none.)
     */
    private static void dust(){
        if(!Core.settings.getBool(ShaderMod.blastsOn, true)) return;
        float strength = ShaderMod.percent(ShaderMod.blastsDust, 100);
        if(strength <= 0f) return;
        TextureRegion soft = Core.atlas.find("circle-shadow");
        if(!soft.found()) return;
        Rect view = Core.camera.bounds(Tmp.r2);
        Draw.z(Layer.debris + 0.5f);
        for(int i = 0; i < kept; i++){
            float far = blastR[i];
            if(blastId[i] == 0 || far < 30f) continue;
            float age = Time.time - blastAt[i], life = 70f + far * 0.6f;
            if(age < 0f || age > life) continue;
            float x = blastX[i], y = blastY[i], reach = far * 0.8f;
            if(!view.overlaps(x - reach * 1.3f, y - reach * 1.3f, reach * 2.6f, reach * 2.6f)) continue;
            var tile = Vars.world.tileWorld(x, y);
            // none over water and other liquids (no dust to throw up there)
            if(tile == null || tile.floor().isLiquid) continue;
            float k = age / life;
            // out fast, then slowing (ease out), and fading as it settles
            float r = reach * (0.25f + 0.85f * (1f - (1f - k) * (1f - k) * (1f - k)));
            float a = Mathf.clamp(age / 5f) * (1f - k) * (1f - k) * Math.min(strength, 2f);
            // (lighter than the ground: the map colour alone is a shade darker than the tiles, and the ring read as soot)
            dustColor.set(tile.floor().mapColor).lerp(0.93f, 0.89f, 0.80f, 1f, 0.7f);
            long seed = (long)(x * 31f) * 73856093L ^ (long)(y * 17f) * 19349663L;
            int clouds = 24 + (int)(far / 4f);
            for(int c = 0; c < clouds; c++){
                float ang = c * 360f / clouds + (Mathf.randomSeed(seed + c) - 0.5f) * 20f;
                float rr = r * (0.85f + 0.3f * Mathf.randomSeed(seed + 100L + c));
                float size = (10f + far * 0.25f) * (0.7f + 0.6f * Mathf.randomSeed(seed + 200L + c)) * (0.8f + 0.7f * k);
                dustColor.a = 0.55f * a * (0.6f + 0.4f * Mathf.randomSeed(seed + 300L + c));
                Draw.color(dustColor);
                Draw.rect(soft, x + Angles.trnsx(ang, rr), y + Angles.trnsy(ang, rr), size * 1.6f, size, ang + 90f);
            }
        }
        Draw.color();
    }

    private static void add(int id, float x, float y, float at, float far){
        blastId[next] = id;
        blastX[next] = x;
        blastY[next] = y;
        blastAt[next] = at;
        blastR[next] = far;
        blastFed[next] = false;
        crowd.add();
        blastDim[next] = crowd.strength();
        next = (next + 1) % kept;
    }

    /**
     * The flashes of this frame, as lights: each explosion flares up at once and dies away fast, the bigger the slower;
     * white-hot at first, then the orange of fire.
     */
    private static void flashes(){
        if(!(Vars.renderer.lights instanceof LightTap tap) || !Core.settings.getBool(ShaderMod.blastsOn, true)) return;
        float flash = ShaderMod.percent(ShaderMod.blastsFlash, 100);
        if(flash <= 0f) return;
        Rect view = Core.camera.bounds(Tmp.r1);
        for(int i = 0; i < kept; i++){
            if(blastId[i] == 0) continue;
            float far = blastR[i], age = Time.time - blastAt[i], life = 8f + far * 0.12f;
            if(age < 0f || age >= life) continue;
            // (in a crowd each flash smaller too, not only fainter: every flash is a light that casts shadows, and a
            // swarm's bursts on top of one another made the light passes crawl)
            float radius = (far * 1.8f + 24f) * (0.55f + 0.45f * blastDim[i]);
            if(!view.overlaps(blastX[i] - radius, blastY[i] - radius, radius * 2f, radius * 2f)) continue;
            float k = age / life, left = (1f - k) * (1f - k);
            tint.set(Color.white).lerp(flashColor, Mathf.clamp(k * 2.5f));
            // on the ground, where it burst: the blocks around throw long shadows away from it
            tap.addAt(blastX[i], blastY[i], radius * (0.85f + 0.15f * left), tint, Mathf.clamp(left * flash * blastDim[i]), 0f);
        }
    }

    /**
     * The explosions that have gone off since the last look, for the grid of WaveField: those in the window x0, y0 .. x1,
     * y1 as x, y, width of the bump, how high (up to 16); each is handed over once. The bump is as wide as the old ring
     * was thick (a little narrower), and at least about a cell. Returns how many.
     */
    static int feed(float[] out, float x0, float y0, float x1, float y1, float cell){
        int n = 0;
        for(int i = 0; i < kept; i++){
            if(blastId[i] == 0 || blastFed[i]) continue;
            float age = Time.time - blastAt[i];
            // (a test explosion set to go off a little later)
            if(age < 0f) continue;
            blastFed[i] = true;
            if(age > 30f || n >= 16) continue;
            float x = blastX[i], y = blastY[i];
            if(x < x0 || y < y0 || x > x1 || y > y1) continue;
            float far = blastR[i];
            float width = Math.max(2f + far * 0.07f, cell * 1.2f);
            out[n * 4] = x;
            out[n * 4 + 1] = y;
            out[n * 4 + 2] = width;
            // (at most 200: the grid holds heights of -256 .. 256, and a reactor's bump was cut flat at that)
            out[n * 4 + 3] = Math.min((1.5f + far * 0.05f) * width * 4f, 200f) * blastDim[i];
            n++;
        }
        return n;
    }

    /** For the test kit: an explosion at that place at that time (Time.time), reaching that far. */
    public static void testBlast(float x, float y, float at, float far){
        add(-1 - tests++, x, y, at, far);
        mark(x, y, at, far);
    }

    /** The explosions for the last step of the frame: u_blasts (x, y, age in ticks, reach; reach 0 = not in use) and u_shock. */
    static void apply(Shader s){
        float shock = Core.settings.getBool(ShaderMod.blastsOn, true) ? ShaderMod.percent(ShaderMod.blastsShock, 100) : 0f;
        for(int i = 0; i < kept; i++){
            float age = Time.time - blastAt[i], far = blastR[i];
            // the wave lives for as long as the shader lets it run (mshaders-post.frag, blastWarp)
            boolean live = blastId[i] != 0 && age >= 0f && age < 20f + far * 0.25f;
            uniforms[i * 4] = blastX[i];
            uniforms[i * 4 + 1] = blastY[i];
            uniforms[i * 4 + 2] = age;
            uniforms[i * 4 + 3] = live ? far : 0f;
            dims[i] = Core.settings.getBool("mshaders-test-nocrowdpost", false) ? 1f : blastDim[i];
        }
        if(s.hasUniform("u_blastDims[0]") || s.hasUniform("u_blastDims")) s.setUniform1fv("u_blastDims", dims, 0, kept);
        if(s.hasUniform("u_shock")) s.setUniformf("u_shock", shock);
        if(s.hasUniform("u_flash")) s.setUniformf("u_flash", Core.settings.getBool(ShaderMod.blastsOn, true) ? ShaderMod.percent(ShaderMod.blastsFlash, 100) : 0f);
        if(s.hasUniform("u_blasts[0]") || s.hasUniform("u_blasts")) s.setUniform4fv("u_blasts", uniforms, 0, kept * 4);
    }
}
