package mshaders;

import arc.*;
import arc.files.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.Effect.*;
import mindustry.entities.abilities.*;
import mindustry.game.*;
import mindustry.game.Teams.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.graphics.Shaders.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.ForceProjector.*;
import mindustry.world.meta.*;

/**
 * Shields. The game draws every shield of a frame - force projectors, the force fields of units, shield arcs - as a
 * flat shape in its colour into one buffer, and lays that over the screen with Shaders.shield (Renderer.draw): the
 * shape see-through, a line round its edge, stripes drifting across. That shader is swapped for mshaders-shield.frag,
 * which keeps all of it and adds:
 *   bubble   see-through in the middle, thicker and brighter at the edge, a glint where the edge faces the sun
 *   ripples  where a shot is stopped, a ring runs out across the shield (the game only lights the whole shield up)
 * and on a map with lighting, a shield gives light to the ground under it: the game draws shields under the darkness,
 * so on a dark map they were hardly there.
 *
 * Where a shot was stopped is read from the effect the game shows there (Fx.absorb): its drawing is wrapped, and the
 * first time an effect is drawn its place is taken. (Shots stopped out of view make no rings - nor need any.)
 *
 * Turning on and breaking ("when a shield comes on and when it breaks", the maker asked - "glass breaking, or the
 * honeycomb going out cell by cell"):
 *   on      the cells of the honeycomb come on one by one, from the middle out, each with a little flash (the shader:
 *           a shield that has just come on is told to the shader with its place and size)
 *   breaking the game's effect (Fx.shieldBreak, a widening outline) is drawn here instead: the whole shield flashes, then
 *           its cells go out one by one, from the middle out and a little at random, and each one that goes falls apart
 *           into shards of glass that fly outwards and fade
 */
public class Shields{
    /** The places where shots were stopped lately: x, y, the time (Time.time) - as many as the shader takes. */
    private static final int kept = 16;
    private static final float[] hitX = new float[kept], hitY = new float[kept], hitAt = new float[kept];
    private static final int[] hitId = new int[kept];
    private static int next;
    private static final float[] uniforms = new float[kept * 4];

    private static ShieldShader original, ours;

    /** Shields that have just come on: x, y, the time, the full radius. */
    // (as many as the shields in view: many coming on at once - a save loaded, the power back - all turn on; must
    // match MAX_SHIELDS in mshaders-shield.frag)
    private static final int startsKept = 32;
    private static final float[] startX = new float[startsKept], startY = new float[startsKept], startAt = new float[startsKept], startR = new float[startsKept];
    // the unit a start belongs to (-1 = a building): a unit walks on while its field comes on, and the start goes with it
    private static final int[] startUnit = new int[startsKept];
    private static int nextStart;
    private static final float[] startUniforms = new float[startsKept * 4];
    /** Whether each force projector (by building id) and each unit's force field (by unit id) was up when last looked at. */
    private static final IntMap<Boolean> buildsUp = new IntMap<>(), unitsUp = new IntMap<>();

    /** The shields in view this frame, for the waves of light, the cracks and the cut-stone faces: x, y, radius, a number
     * of its own; at most 32 (it was 8: with more on screen, the ones left out were shaded with the faces of others - the
     * maker: "past a certain number of shields the shading goes odd"). Must match MAX_SHIELDS in mshaders-shield.frag. */
    private static final int inViewKept = 32;
    private static final float[] inView = new float[inViewKept * 4];
    /** The rest of each: how many sides and the angle of its first corner (degrees), as the game draws it (Fill.poly);
     * how much of it is used up, 0 = whole, 1 = about to break (for the cracks). */
    private static final float[] info = new float[inViewKept * 4];
    private static int inViewCount;
    /** Every shield found in view (x, y, radius, number, sides, angle, used, distance to the view's middle): more than
     * inViewKept of them - the ones nearest the middle are kept. */
    private static final FloatSeq found = new FloatSeq();
    private static int foundSides;
    private static float foundAngle;
    private static final int stride = 8;

    /** The side of a cell of the honeycomb, world units: the same as in mshaders-shield.frag (hexLine). */
    static final float cell = 5.2f;

    private static Scene scene;
    private static final Runnable grabBackdrop = () -> {
        if(scene != null) scene.shieldBackdrop();
    };

    public static void init(Scene world){
        scene = world;
        original = Shaders.shield;
        if(original == null) return;   // the game has no animated shields here (it could not load its shader)
        // Shaders.shield has the type ShieldShader, whose constructor loads "shaders/shield.frag" through the file tree:
        // that name points at our file just while the object is built (as ShadowFx does with the darkness)
        String name = "shaders/shield.frag";
        Fi before = Vars.tree.get(name);
        // the outline field (ShieldField) first: with it, the shader is built with its code in (and without, if that fails)
        ShieldField.init();
        for(int attempt = 0; attempt < 2 && ours == null; attempt++)
        try{
            Vars.tree.addFile(name, ShieldField.withField(Vars.tree.get("shaders/mshaders-shield.frag")));
            ours = new ShieldShader(){
                @Override
                public void apply(){
                    super.apply();
                    boolean on = Core.settings.getBool(ShaderMod.shieldsOn, true);
                    setUniformf("u_bubble", on ? ShaderMod.percent(ShaderMod.shieldsBubble, 100) : 0f);
                    float ripple = on ? ShaderMod.percent(ShaderMod.shieldsRipple, 100) : 0f;
                    setUniformf("u_ripple", ripple);
                    setUniformf("u_sun", ShaderMod.sunX(), ShaderMod.sunY());
                    for(int i = 0; i < kept; i++){
                        float age = Time.time - hitAt[i];
                        boolean live = ripple > 0f && hitId[i] != 0 && age >= 0f && age < 40f;
                        uniforms[i * 4] = hitX[i];
                        uniforms[i * 4 + 1] = hitY[i];
                        uniforms[i * 4 + 2] = age;
                        uniforms[i * 4 + 3] = live ? 1f : 0f;
                    }
                    if(hasUniform("u_hits[0]") || hasUniform("u_hits")) setUniform4fv("u_hits", uniforms, 0, kept * 4);
                    setUniformf("u_hex", on ? ShaderMod.percent(ShaderMod.shieldsHex, 100) : 0f);
                    // the refraction: the world as it was right before the shields, on texture unit 3
                    Texture back = on && scene != null ? scene.backdropNow() : null;
                    float refract = back != null ? ShaderMod.percent(ShaderMod.shieldsRefract, 100) : 0f;
                    if(back != null){
                        back.bind(3);
                        Gl.activeTexture(Gl.texture0);
                    }
                    setUniformi("u_backdrop", 3);
                    setUniformf("u_refract", refract);
                    // the outline field, made this frame from these very shapes (ShieldField), on unit 4
                    Texture field = on ? ShieldField.now() : null;
                    if(field != null){
                        field.bind(4);
                        Gl.activeTexture(Gl.texture0);
                    }
                    if(hasUniform("u_field")){
                        setUniformi("u_field", 4);
                        setUniformf("u_fieldOn", field != null ? 1f : 0f);
                        setUniformf("u_fieldCap", ShieldField.capIn, ShieldField.capOut);
                        setUniformf("u_fieldTexel", Math.max(ShieldField.texelWorld(), 0.001f));
                    }
                    boolean turns = on && Core.settings.getBool(ShaderMod.shieldsTurns, true);
                    for(int i = 0; i < startsKept; i++){
                        float age = Time.time - startAt[i];
                        boolean live = turns && startR[i] > 0f && age >= 0f && age < 60f;
                        if(live && startUnit[i] >= 0){
                            Unit u = Groups.unit.getByID(startUnit[i]);
                            if(u != null){
                                startX[i] = u.x;
                                startY[i] = u.y;
                            }
                        }
                        startUniforms[i * 4] = startX[i];
                        startUniforms[i * 4 + 1] = startY[i];
                        startUniforms[i * 4 + 2] = age;
                        startUniforms[i * 4 + 3] = live ? startR[i] : 0f;
                    }
                    if(hasUniform("u_starts[0]") || hasUniform("u_starts")) setUniform4fv("u_starts", startUniforms, 0, startsKept * 4);
                    setUniformf("u_sheen", on ? ShaderMod.percent(ShaderMod.shieldsSheen, 100) : 0f);
                    for(int i = inViewCount * 4; i < inView.length; i++) inView[i] = 0f;
                    for(int i = inViewCount * 4; i < info.length; i++) info[i] = 0f;
                    setUniformf("u_crack", on ? ShaderMod.percent(ShaderMod.shieldsCrack, 100) : 0f);
                    setUniformf("u_pxw", Core.camera.width / Math.max(Core.graphics.getWidth(), 1));
                    if(hasUniform("u_info[0]") || hasUniform("u_info")) setUniform4fv("u_info", info, 0, inViewKept * 4);
                    if(hasUniform("u_shields[0]") || hasUniform("u_shields")) setUniform4fv("u_shields", inView, 0, inViewKept * 4);
                }
            };
        }catch(Throwable t){
            ours = null;
            if(ShieldField.usable){
                Log.err("[mshaders] shield shader with the outline field failed, built again without it", t);
                ShieldField.usable = false;
            }else{
                Log.err("[mshaders] shield shader unavailable, shields stay as the game draws them", t);
                attempt = 2;
            }
        }finally{
            Vars.tree.addFile(name, before);
        }
        if(ours == null) return;

        // where shots are stopped: the effect the game shows there
        Cons<EffectContainer> draw = Fx.absorb.renderer;
        Fx.absorb.renderer = e -> {
            struck(e);
            draw.get(e);
        };

        // how shields break: drawn here instead of the game's widening outline (while this is on)
        Cons<EffectContainer> breakDraw = Fx.shieldBreak.renderer;
        float breakLife = Fx.shieldBreak.lifetime;
        Fx.shieldBreak.renderer = e -> {
            if(turnsOn() && Vars.renderer.animateShields) shatter(e);
            else breakDraw.get(e);
        };

        Events.run(Trigger.preDraw, () -> {
            boolean on = Core.settings.getBool(ShaderMod.shieldsOn, true);
            Shaders.shield = on ? ours : original;
            Fx.shieldBreak.lifetime = turnsOn() ? 60f : breakLife;
        });
        Events.run(Trigger.draw, () -> {
            ShieldField.frameStart();
            findInView();
            lights();
            // the outline field: right after the game has drawn the shapes, before it lays them over the screen
            if(ShieldField.on() && Shaders.shield == ours && Vars.renderer.animateShields
                && (ShaderMod.percent(ShaderMod.shieldsBubble, 100) > 0f || ShieldField.lightWanted) && (anyInView() || !round.isEmpty())){
                float z = Draw.z();
                Draw.draw(Layer.shields + 0.99f, ShieldField.build);
                Draw.z(z);
            }
            if(turnsOn()) watchStarts();
            // the shields are drawn into their buffer from Layer.shields - 1 (Draw.drawRange): just before that, the
            // world as it stands is copied for the refraction - only while some shield is in view
            if(Core.settings.getBool(ShaderMod.shieldsOn, true) && ShaderMod.percent(ShaderMod.shieldsRefract, 100) > 0f && anyInView()) Draw.draw(Layer.shields - 1.01f, grabBackdrop);
        });
    }

    private static void struck(EffectContainer e){
        if(e.id == 0) return;
        for(int i = 0; i < kept; i++){
            if(hitId[i] == e.id) return;
        }
        hit(e.id, e.x, e.y, Time.time - e.time);
    }

    private static void hit(int id, float x, float y, float at){
        hitId[next] = id;
        hitX[next] = x;
        hitY[next] = y;
        hitAt[next] = at;
        next = (next + 1) % kept;
    }

    private static int tests;

    /** For the test kit: a shot stopped at that place at that time (Time.time), as if the game had shown its effect. */
    public static void testHit(float x, float y, float at){
        hit(-1 - tests++, x, y, at);
    }

    /**
     * The shields in view, for the waves of light and the cracks (u_shields, u_info): force projectors, then units with
     * a force field. How much of a shield is used up: a projector's buildup out of what it holds, a unit's shield out
     * of its most.
     */
    private static final Seq<BaseShield.BaseShieldBuild> round = new Seq<>();
    private static long roundLook = -100;
    private static float largestRound = -1f;

    private static float largestRound(){
        if(largestRound < 0f){
            largestRound = 0f;
            for(var block : Vars.content.blocks()){
                if(block instanceof BaseShield b) largestRound = Math.max(largestRound, b.radius);
            }
        }
        return largestRound;
    }

    private static void findInView(){
        inViewCount = 0;
        found.clear();
        collect();
        // the nearest to the middle of the view first, as many as there is room for
        int n = found.size / stride;
        float[] f = found.items;
        float cx = Core.camera.position.x, cy = Core.camera.position.y;
        for(int i = 0; i < n; i++) f[i * stride + 7] = Mathf.dst(f[i * stride], f[i * stride + 1], cx, cy) - f[i * stride + 2];
        int keep = Math.min(n, inViewKept);
        for(int k = 0; k < keep; k++){
            if(n > inViewKept){
                int best = k;
                for(int i = k + 1; i < n; i++) if(f[i * stride + 7] < f[best * stride + 7]) best = i;
                if(best != k){
                    for(int j = 0; j < stride; j++){
                        float t = f[k * stride + j];
                        f[k * stride + j] = f[best * stride + j];
                        f[best * stride + j] = t;
                    }
                }
            }
            int s = k * stride;
            inView[k * 4] = f[s];
            inView[k * 4 + 1] = f[s + 1];
            inView[k * 4 + 2] = f[s + 2];
            inView[k * 4 + 3] = f[s + 3];
            info[k * 4] = f[s + 4];
            info[k * 4 + 1] = f[s + 5];
            info[k * 4 + 2] = f[s + 6];
            info[k * 4 + 3] = 0f;
        }
        inViewCount = keep;
    }

    private static void collect(){
        if(!Core.settings.getBool(ShaderMod.shieldsOn, true)
            || (ShaderMod.percent(ShaderMod.shieldsSheen, 100) <= 0f && ShaderMod.percent(ShaderMod.shieldsCrack, 100) <= 0f
                && ShaderMod.percent(ShaderMod.shieldsBubble, 100) <= 0f && !turnsOn())) return;
        Rect view = Core.camera.bounds(Tmp.r3);
        for(TeamData data : Vars.state.teams.present){
            for(var build : Vars.indexer.getFlagged(data.team, BlockFlag.shield)){
                if(!(build instanceof ForceBuild force) || force.broken) continue;
                float radius = force.realRadius();
                if(radius >= 1f && view.overlaps(force.x - radius, force.y - radius, radius * 2f, radius * 2f) && force.block instanceof ForceProjector type){
                    shape(type.sides, type.shieldRotation);
                    note(force.x, force.y, radius, force.pos(), force.buildup / Math.max(type.shieldHealth + type.phaseShieldBoost * force.phaseHeat, 1f));
                }
            }
        }
        // the round shields of Erekir (shield projector, large shield projector): left out at first, so they had none of
        // the dome, the waves of light or the cracks the others have ("the large shield projector doesn't fit with the
        // other shields")
        // (looked for every 10 frames, not every frame: the search around the view reaches as far as the largest of
        // them, and walked every building in that much)
        long frame = Core.graphics.getFrameId();
        if(frame - roundLook >= 10){
            roundLook = frame;
            round.clear();
            float cx = view.x + view.width / 2f, cy = view.y + view.height / 2f, reach = Mathf.dst(view.width, view.height) / 2f + largestRound();
            for(TeamData data : Vars.state.teams.present){
                Vars.indexer.eachBlock(data.team, cx, cy, reach, b -> b instanceof BaseShield.BaseShieldBuild, b -> round.add((BaseShield.BaseShieldBuild)b));
            }
        }
        for(int i = 0; i < round.size; i++){
            var base = round.get(i);
            float radius = base.radius();
            if(!base.isValid() || base.broken || radius < 1f || !view.overlaps(base.x - radius, base.y - radius, radius * 2f, radius * 2f)) continue;
            shape(((BaseShield)base.block).sides, 0f);
            note(base.x, base.y, radius, base.pos(), 0f);
        }
        for(Unit unit : Groups.unit){
            if(unit.shield <= 0f || unit.abilities.length == 0) continue;
            for(Ability ability : unit.abilities){
                if(ability instanceof ForceFieldAbility field && view.overlaps(unit.x - field.radius, unit.y - field.radius, field.radius * 2f, field.radius * 2f)){
                    shape(field.sides, field.rotation);
                    note(unit.x, unit.y, field.radius, unit.id, 1f - unit.shield / Math.max(Abilities.fullShield(field, unit), 1f));
                    break;
                }
            }
        }
    }

    private static void shape(int sides, float rotation){
        foundSides = sides;
        foundAngle = rotation;
    }

    private static void note(float x, float y, float radius, int id, float used){
        // a number of its own between 1 and 2 (0 = not in use): which way its waves go and when they come
        found.add(x, y, radius, 1f + crackSeed(id));
        found.add(foundSides, foundAngle, Mathf.clamp(used), 0f);
    }

    private static boolean turnsOn(){
        return Shaders.shield == ours && ours != null && Core.settings.getBool(ShaderMod.shieldsOn, true) && Core.settings.getBool(ShaderMod.shieldsTurns, true);
    }

    private static void started(float x, float y, float radius){
        started(x, y, radius, -1);
    }

    private static void started(float x, float y, float radius, int unit){
        startUnit[nextStart] = unit;
        startX[nextStart] = x;
        startY[nextStart] = y;
        startAt[nextStart] = Time.time;
        startR[nextStart] = radius;
        nextStart = (nextStart + 1) % startsKept;
    }

    /**
     * Looks for shields that have just come on: a force projector whose shield is drawn again (after it broke, or got
     * power), a unit whose force field is back. One seen for the first time is only noted.
     */
    private static void watchStarts(){
        Rect view = Core.camera.bounds(Tmp.r2);
        if(buildsUp.size > 4000) buildsUp.clear();
        if(unitsUp.size > 4000) unitsUp.clear();
        for(TeamData data : Vars.state.teams.present){
            for(var build : Vars.indexer.getFlagged(data.team, BlockFlag.shield)){
                if(!(build instanceof ForceBuild force) || !(force.block instanceof ForceProjector type)) continue;
                boolean up = !force.broken && force.realRadius() > 1f;
                Boolean was = buildsUp.get(force.id);
                buildsUp.put(force.id, up);
                float full = type.radius + type.phaseRadiusBoost * force.phaseHeat;
                if(was != null && !was && up && view.overlaps(force.x - full, force.y - full, full * 2f, full * 2f)) started(force.x, force.y, full);
            }
        }
        for(Unit unit : Groups.unit){
            if(unit.abilities.length == 0) continue;
            for(Ability ability : unit.abilities){
                if(!(ability instanceof ForceFieldAbility field)) continue;
                boolean up = unit.shield > 0f;
                Boolean was = unitsUp.get(unit.id);
                unitsUp.put(unit.id, up);
                if(was != null && !was && up && view.overlaps(unit.x - field.radius, unit.y - field.radius, field.radius * 2f, field.radius * 2f)) started(unit.x, unit.y, field.radius, unit.id);
                break;
            }
        }
    }

    private static final Color shardColor = new Color(), cellColor = new Color(), edgeColor = new Color();
    /** The side of a piece of a breaking shield, world units: as large as the broad cracks (mshaders-shield.frag, crackCells). */
    static final float piece = 16f;
    private static final FloatSeq poly = new FloatSeq(), clipped = new FloatSeq();

    /** Cuts the polygon in "poly" down to where a * x + b * y <= c (Sutherland-Hodgman, one edge). */
    private static void clip(float a, float b, float c){
        clipped.clear();
        int n = poly.size / 2;
        for(int i = 0; i < n; i++){
            float x1 = poly.items[i * 2], y1 = poly.items[i * 2 + 1];
            float x2 = poly.items[((i + 1) % n) * 2], y2 = poly.items[((i + 1) % n) * 2 + 1];
            float d1 = a * x1 + b * y1 - c, d2 = a * x2 + b * y2 - c;
            if(d1 <= 0f) clipped.add(x1, y1);
            if((d1 < 0f) != (d2 < 0f)){
                float t = d1 / (d1 - d2);
                clipped.add(x1 + (x2 - x1) * t, y1 + (y2 - y1) * t);
            }
        }
        poly.clear();
        poly.addAll(clipped);
    }

    private static float fract(float x){
        return x - (float)Math.floor(x);
    }

    private static float hashX, hashY;

    /** crackHash of mshaders-shield.frag, in floats as the graphics card does it: the first two numbers into hashX, hashY. */
    private static void crackHash(float px, float py, float pz){
        float x = fract(px * 0.1031f), y = fract(py * 0.1030f), z = fract(pz * 0.0973f);
        float d = x * (y + 33.33f) + y * (x + 33.33f) + z * (z + 33.33f);
        x += d;
        y += d;
        z += d;
        hashX = fract((x + y) * z);
        hashY = fract((x + x) * y);
    }

    /** The shield's own number as the shader gets it (u_shields: 1 + it, less 1 there): which way its cracks run. */
    static float crackSeed(int id){
        return (1f + Mathf.randomSeed(id * 7919L + 13L)) - 1f;
    }

    /** The seed of the shield that broke with this effect, found the first time it is drawn. */
    private static final IntFloatMap breakSeeds = new IntFloatMap();
    private static float crackSeed;

    private static float seedOf(EffectContainer e){
        if(breakSeeds.containsKey(e.id)) return breakSeeds.get(e.id, 0f);
        if(breakSeeds.size > 200) breakSeeds.clear();
        int id = -1;
        if(e.data instanceof ForceProjector){
            var build = Vars.world.buildWorld(e.x, e.y);
            if(build != null) id = build.pos();
        }else{
            for(Unit unit : Groups.unit){
                if(unit.within(e.x, e.y, 6f)){
                    for(Ability ability : unit.abilities){
                        if(ability instanceof ForceFieldAbility) id = unit.id;
                    }
                    if(id >= 0) break;
                }
            }
        }
        float seed = id >= 0 ? crackSeed(id) : Mathf.randomSeed(e.id);
        breakSeeds.put(e.id, seed);
        return seed;
    }

    /** Where the point of the piece at (i, j) of a breaking shield lies: as the shader's cracks have it (crackCells). */
    private static float siteX(float cx, int i, int j, long salt){
        crackHash(i, j, crackSeed * 97f);
        return cx + (i + hashX) * piece;
    }

    private static float siteY(float cy, int i, int j, long salt){
        crackHash(i, j, crackSeed * 97f);
        return cy + (j + hashY) * piece;
    }

    /**
     * A shield breaking (in place of Fx.shieldBreak). It falls apart along cracks into pieces of glass as large as the
     * broad cracks a worn shield shows (the cells of scattered points, cut to the shield's polygon). First the whole
     * shield flashes, already cut by thin cracks (the pieces are drawn into the shields' buffer a little apart, and the
     * shader draws its edge line round each); then the pieces come loose one by one, the middle first, and fly outwards
     * as panes of glass - turning, shrinking a little, fading. (Before, the honeycomb cells went out and only a third of
     * them threw small shards: "the shards should be about as big as the cracks", a player said.)
     */
    private static void shatter(EffectContainer e){
        int sides = e.data instanceof ForceProjector f ? f.sides : e.data instanceof ForceFieldAbility a ? a.sides : 6;
        float turn = e.data instanceof ForceProjector f ? f.shieldRotation : e.data instanceof ForceFieldAbility a ? a.rotation : 6f;
        float radius = e.rotation, fin = e.fin();
        if(radius < 2f) return;
        long salt = e.id * 977L;
        // the same cracks the worn shield showed (mshaders-shield.frag): it breaks along them
        crackSeed = seedOf(e);
        // the pieces are the same every frame of the break (where, how large, which shield, its cracks): worked out
        // once and kept (the clipping cost up to a millisecond a frame on a large shield, for a whole second)
        // (test kit: mshaders-test-noshattercache worked out anew every frame, as before)
        boolean fresh = Core.settings.getBool("mshaders-test-noshattercache", false);
        evictBroken();
        Broken b = fresh ? null : broken.get(e.id);
        if(b == null || b.x != e.x || b.y != e.y || b.radius != radius || b.sides != sides || b.turn != turn || b.seed != crackSeed){
            b = build(e.x, e.y, radius, sides, turn, salt, b != null ? b : brokenPool.isEmpty() ? new Broken() : brokenPool.pop());
            if(!fresh) broken.put(e.id, b);
        }
        b.used = Core.graphics.getFrameId();
        float flash = Mathf.clamp(1f - fin / 0.10f);
        for(int p = 0; p < b.count.size; p++){
            int n = b.count.get(p);
            poly.clear();
            poly.addAll(b.verts.items, b.start.get(p), n * 2);
            float gx = b.gx.get(p), gy = b.gy.get(p), goes = b.goes.get(p), r1 = b.r1.get(p), r2 = b.r2.get(p);
            if(fin < goes){
                // still in place, a little apart from its neighbours: white in the flash and just before it goes
                float blink = Mathf.clamp(1f - (goes - fin) / 0.05f);
                cellColor.set(e.color).lerp(Color.white, Math.max(flash, blink) * 0.8f);
                Draw.z(Layer.shields);
                Draw.color(cellColor);
                drawPiece(gx, gy, 0f, 0f, 0f, 1f, 0.7f, n, true);
            }else{
                float t = (fin - goes) / 0.55f;
                if(t >= 1f) continue;
                float ease = 1f - (1f - t) * (1f - t);
                float away = Angles.angle(e.x, e.y, gx, gy) + (r1 - 0.5f) * 40f, far = (8f + 18f * r2) * ease;
                float ox = Mathf.cosDeg(away) * far, oy = Mathf.sinDeg(away) * far;
                float spin = (r1 - 0.5f) * 140f * ease, scale = 1f - 0.25f * t;
                Draw.z(Layer.effect + 0.5f);
                // a pane of glass: faintly tinted, with a bright edge
                shardColor.set(e.color).lerp(Color.white, 0.4f);
                shardColor.a = 0.38f * (1f - t);
                Draw.color(shardColor);
                drawPiece(gx, gy, ox, oy, spin, scale, 0f, n, true);
                edgeColor.set(e.color).lerp(Color.white, 0.7f);
                edgeColor.a = 0.9f * (1f - t);
                Draw.color(edgeColor);
                Lines.stroke(1.1f);
                drawPiece(gx, gy, ox, oy, spin, scale, 0f, n, false);
            }
        }
        if(fresh) brokenPool.add(b);
        Draw.color();
        Draw.z(Layer.effect);
    }

/** The pieces of one breaking shield (shatter): their corners, middles, when each comes loose and how it flies. */
    private static final class Broken{
        float x, y, radius, turn, seed;
        int sides;
        long used;
        final FloatSeq verts = new FloatSeq(), gx = new FloatSeq(), gy = new FloatSeq(), goes = new FloatSeq(), r1 = new FloatSeq(), r2 = new FloatSeq();
        final IntSeq start = new IntSeq(), count = new IntSeq();
    }

    /** The breaks being drawn, by effect id. */
    private static final IntMap<Broken> broken = new IntMap<>();
    private static final Seq<Broken> brokenPool = new Seq<>();
    private static final IntSeq stale = new IntSeq();

    /** Breaks not drawn for a few frames (over, or out of view - worked out again if they come back) let go. */
    private static void evictBroken(){
        if(broken.size < 8) return;
        long now = Core.graphics.getFrameId();
        stale.clear();
        for(IntMap.Entry<Broken> en : broken) if(en.value.used < now - 2) stale.add(en.key);
        for(int k = 0; k < stale.size; k++) brokenPool.add(broken.remove(stale.get(k)));
        if(broken.size > 64) broken.clear();
    }

    /** The pieces of a break, as shatter drew them (the same sums in the same order: the very same numbers). */
    private static Broken build(float cx, float cy, float radius, int sides, float turn, long salt, Broken out){
        out.x = cx;
        out.y = cy;
        out.radius = radius;
        out.sides = sides;
        out.turn = turn;
        out.seed = crackSeed;
        out.verts.clear();
        out.gx.clear();
        out.gy.clear();
        out.goes.clear();
        out.r1.clear();
        out.r2.clear();
        out.start.clear();
        out.count.clear();
        int span = (int)Math.ceil(radius / piece) + 1;
        for(int i = -span; i < span; i++){
            for(int j = -span; j < span; j++){
                float sx = siteX(cx, i, j, salt), sy = siteY(cy, i, j, salt);
                if(Mathf.dst(sx, sy, cx, cy) > radius + piece) continue;
                // the piece: the square around its point, cut by the halfway lines to the points around, then by the
                // shield's polygon
                poly.clear();
                poly.add(sx - piece * 2f, sy - piece * 2f, sx + piece * 2f, sy - piece * 2f);
                poly.add(sx + piece * 2f, sy + piece * 2f, sx - piece * 2f, sy + piece * 2f);
                for(int di = -2; di <= 2 && poly.size >= 6; di++){
                    for(int dj = -2; dj <= 2 && poly.size >= 6; dj++){
                        if(di == 0 && dj == 0) continue;
                        float nx = siteX(cx, i + di, j + dj, salt), ny = siteY(cy, i + di, j + dj, salt);
                        float a = nx - sx, b = ny - sy;
                        clip(a, b, a * (sx + nx) / 2f + b * (sy + ny) / 2f);
                    }
                }
                for(int k = 0; k < sides && poly.size >= 6; k++){
                    float a0 = turn + 360f * k / sides, a1 = turn + 360f * (k + 1) / sides;
                    float v0x = cx + Mathf.cosDeg(a0) * radius, v0y = cy + Mathf.sinDeg(a0) * radius;
                    float ex = Mathf.cosDeg(a1) * radius - Mathf.cosDeg(a0) * radius, ey = Mathf.sinDeg(a1) * radius - Mathf.sinDeg(a0) * radius;
                    clip(ey, -ex, ey * v0x - ex * v0y);
                }
                int n = poly.size / 2;
                if(n < 3) continue;
                float gx = 0f, gy = 0f;
                for(int k = 0; k < n; k++){
                    gx += poly.items[k * 2];
                    gy += poly.items[k * 2 + 1];
                }
                gx /= n;
                gy /= n;

                long seed = salt ^ (long)i * 19349663L ^ (long)j * 73856093L;
                float h = Mathf.randomSeed(seed), r1 = Mathf.randomSeed(seed + 1L), r2 = Mathf.randomSeed(seed + 2L);
                float dist = Mathf.dst(gx, gy, cx, cy) / radius;
                // when this piece comes loose: after the flash, the middle first
                float goes = 0.10f + 0.30f * (0.5f * dist + 0.5f * h);
                out.start.add(out.verts.size);
                out.count.add(n);
                out.verts.addAll(poly.items, 0, n * 2);
                out.gx.add(gx);
                out.gy.add(gy);
                out.goes.add(goes);
                out.r1.add(r1);
                out.r2.add(r2);
            }
        }
        return out;
    }

    /** The piece in "poly" (n corners, middle gx, gy): moved, turned about its middle, scaled, pulled in by "inset" world units; filled or as an outline. */
    private static void drawPiece(float gx, float gy, float ox, float oy, float spin, float scale, float inset, int n, boolean fill){
        float cos = Mathf.cosDeg(spin), sin = Mathf.sinDeg(spin);
        float px = 0f, py = 0f, fx = 0f, fy = 0f;
        for(int k = 0; k <= n; k++){
            int q = k % n;
            float rx = poly.items[q * 2] - gx, ry = poly.items[q * 2 + 1] - gy;
            float len = (float)Math.sqrt(rx * rx + ry * ry);
            float shrink = len > 0.001f ? Math.max(len - inset, 0f) / len * scale : scale;
            rx *= shrink;
            ry *= shrink;
            float x = gx + ox + rx * cos - ry * sin, y = gy + oy + rx * sin + ry * cos;
            if(k > 0){
                if(fill) Fill.tri(gx + ox, gy + oy, px, py, x, y);
                else Lines.line(px, py, x, y);
            }else{
                fx = x;
                fy = y;
            }
            px = x;
            py = y;
        }
    }

    /** Is any shield in view? (Force projectors and units with a force field; the shield arcs are not looked for.) */
    private static boolean anyInView(){
        Rect view = Core.camera.bounds(Tmp.r1);
        for(TeamData data : Vars.state.teams.present){
            for(var build : Vars.indexer.getFlagged(data.team, BlockFlag.shield)){
                if(!(build instanceof ForceBuild force) || force.broken) continue;
                float radius = force.realRadius();
                if(radius >= 1f && view.overlaps(force.x - radius, force.y - radius, radius * 2f, radius * 2f)) return true;
            }
        }
        for(Unit unit : Groups.unit){
            if(unit.shield <= 0f || unit.abilities.length == 0) continue;
            for(Ability ability : unit.abilities){
                if(ability instanceof ForceFieldAbility field && view.overlaps(unit.x - field.radius, unit.y - field.radius, field.radius * 2f, field.radius * 2f)) return true;
            }
        }
        return false;
    }

    /** On a map with lighting: the shields in view give light to what is under them. */
    private static void lights(){
        if(!Vars.state.rules.lighting || Vars.renderer.lights == null || !Core.settings.getBool(ShaderMod.shieldsOn, true)) return;
        float strength = ShaderMod.percent(ShaderMod.shieldsLight, 100);
        if(strength <= 0f) return;
        // shaped as the shields are drawn (ShieldField), every kind of shield, merged ones as one
        if(ShieldField.on() && Shaders.shield == ours && Vars.renderer.animateShields && Vars.enableLight
            && !Core.settings.getBool("mshaders-test-shieldlight-round", false)){
            ShieldField.lightStrength = strength;
            ShieldField.lightWanted = true;
            Vars.renderer.lights.add(ShieldField.lightRun);
            return;
        }
        Rect view = Core.camera.bounds(Tmp.r1);
        for(TeamData data : Vars.state.teams.present){
            for(var build : Vars.indexer.getFlagged(data.team, BlockFlag.shield)){
                if(!(build instanceof ForceBuild force) || force.broken) continue;
                float radius = force.realRadius();
                if(radius < 1f || !view.overlaps(force.x - radius, force.y - radius, radius * 2f, radius * 2f)) continue;
                glow(force.x, force.y, radius, force.team.color, force.hit, strength);
            }
        }
        for(Unit unit : Groups.unit){
            if(unit.shield <= 0f || unit.abilities.length == 0) continue;
            for(Ability ability : unit.abilities){
                if(ability instanceof ForceFieldAbility field){
                    float radius = field.radius;
                    if(!view.overlaps(unit.x - radius, unit.y - radius, radius * 2f, radius * 2f)) continue;
                    glow(unit.x, unit.y, radius, unit.team.color, 0f, strength);
                }
            }
        }
    }

    private static final Color tint = new Color();

    private static void glow(float x, float y, float radius, Color team, float hit, float strength){
        tint.set(team).lerp(Color.white, Mathf.clamp(hit) * 0.5f);
        float opacity = Mathf.clamp((0.35f + 0.35f * Mathf.clamp(hit)) * strength);
        // from the dome, not from a point on the ground: high enough that the blocks under it throw no long shadows
        if(Vars.renderer.lights instanceof LightTap tap) tap.addAt(x, y, radius * 1.25f, tint, opacity, Math.min(radius * 0.5f, 48f));
        else Vars.renderer.lights.add(x, y, radius * 1.25f, tint, opacity);
    }
}
