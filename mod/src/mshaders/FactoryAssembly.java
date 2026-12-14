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
import mindustry.world.blocks.units.*;

/**
 * Units put together inside their factory, part by part (the maker: "as if assembled inside the factory top"; "legs,
 * body, weapons stacked one after another, the cell put on last"). The print (ConstructFx) shows the whole unit as its
 * blueprint; on it come, in turn: the feet (a mech's legs and base, a tank's treads), the body lowered on from above,
 * each weapon carried in from its side on an arm out from under the top, and last the team-coloured cell. Each seats
 * with a flash and a few sparks. Drawn between the unit (Layer.blockOver) and the factory top (blockOver + 0.1).
 * Client-side drawing only, worked out from the factory's progress each frame.
 */
public class FactoryAssembly{
    static final float dropTime = 30f, slideTime = 30f, seatTime = 8f, armRest = 18f;
    static final IntMap<State> states = new IntMap<>();
    /** The icons of the units being put together in view this frame: the print shows them as blueprint (ConstructFx). */
    static final ObjectSet<TextureRegion> framed = new ObjectSet<>();
    static final ObjectMap<UnitType, Seq<Piece>> recipes = new ObjectMap<>();
    static final Vec2 v = new Vec2(), w = new Vec2();
    static final Color armDark = new Color(0.20f, 0.20f, 0.23f, 1f), armLight = new Color(0.50f, 0.50f, 0.55f, 1f), tmp = new Color();
    static int frame;

    /** One part of a unit: drawn in order (layer), coming in at progress `at`. */
    static class Piece{
        /** 0 feet, 1 body, 2 weapon, 3 cell, 4 a spider's legs (all of them, drawn as the game draws them), 5 the
         * moment those legs unfold (not drawn), 6 a weapon that is the body itself (no sprite, only its heat glow -
         * vela, corvus): its barrel test-fired last */
        int kind;
        TextureRegion region, outline;
        /** where it sits, in the unit's own frame (x right, y forward), and drawn mirrored */
        float x, y;
        boolean flip, mech;
        /** the layer the game draws its sprite and its outline on (UnitType.draw: z, z + Weapon.layerOffset), and the
         * order it draws them in where the layer is the same */
        float layer, outLayer, at;
        int seq, outSeq;
        /** 1: the second of a mirrored pair, coming right after the first */
        int lag;
        /** a spider's legs: the piece that unfolds them */
        int link = -1;
        /** a spider's legs, per leg (x, y pairs in the unit's frame): the hip, the foot and knee standing (as the
         * game puts them at rest), and folded under the body */
        float[] hip, foot, knee, foldFoot, foldKnee;
        boolean[] side;
        /** a weapon on a turning mount on the body (Weapon.rotate): welded round, not along a side */
        boolean turret;
        /** a barrel test-fired: its heat glow colour */
        Color heat;
    }

    static class State{
        final Building build;
        final UnitType type;
        final Seq<Piece> pieces;
        /** when each piece comes in (progress 0..1): the recipe's own, or the upgrade's */
        final float[] at;
        final boolean[] in;
        final float[] since;
        /** whether an arm has taken this carried piece yet: one with no arm free waits for one (holdForArm) */
        final boolean[] held;
        /** sprites and outlines in the order the game draws them: piece index * 2 (+ 1 for its outline) */
        final int[] draw;
        int seen;
        /** the unit's facing - 90 */
        float rot;
        /** The weld bead (weldFx): which piece it is on, how long the torch has been at it (it grows only from then - the
         * maker: "a weld trail shows up before it even started"), and where a seam's bead begins on this pass. */
        int beadK = -1, beadPass = -1;
        float beadAge, beadX, beadY;

        State(Building b, UnitType type, float p, float[] at){
            build = b;
            this.type = type;
            pieces = recipe(type);
            if(at == null){
                at = new float[pieces.size];
                for(int k = 0; k < at.length; k++) at[k] = pieces.get(k).at;
            }
            this.at = at;
            in = new boolean[pieces.size];
            since = new float[pieces.size];
            held = new boolean[pieces.size];
            draw = drawOrder(pieces);
            for(int k = 0; k < in.length; k++){
                in[k] = p >= at[k];
                since[k] = -1000f;
            }
        }

        /** Bring the pieces in (or take them off again, at once) by progress p. */
        void step(float p){
            for(int k = 0; k < in.length; k++){
                boolean want = p >= at[k];
                if(want != in[k]){
                    in[k] = want;
                    // (taken off again: the plan reset - the unit went out - drops them at once)
                    since[k] = want ? Time.time : -1000f;
                    held[k] = false;
                }
            }
        }
    }

    /** How units are built now (ShaderMod.unitsLook): 0 the game's own look (also with the construction print off), 1
     * the printer (PrintGantry: "like a printer, a long bar passes over and makes it"), 2 the robot arms. */
    static int look(){
        return ConstructFx.unitsActive() ? Mathf.clamp(Core.settings.getInt(ShaderMod.unitsLook, 1), 0, 2) : 0;
    }

    /** Any of the mod's looks: the game's weld line hidden, its print only a blueprint, Factories' sweep left out. */
    static boolean on(){
        return look() != 0;
    }

    /** The robot arms (this class and ReconAssembly's swap). */
    static boolean arms(){
        return look() == 2;
    }

    /** The printer's bar (PrintGantry). */
    static boolean printer(){
        return look() == 1;
    }

    /** Sprites and outlines of these pieces in the order the game draws them: piece index * 2 (+ 1 for its outline). */
    static int[] drawOrder(Seq<Piece> pieces){
        Seq<Integer> o = new Seq<>();
        for(int k = 0; k < pieces.size; k++){
            o.add(k * 2);
            if(pieces.get(k).outline != null) o.add(k * 2 + 1);
        }
        o.sort((a, c) -> {
            Piece pa = pieces.get(a / 2), pc = pieces.get(c / 2);
            float la = a % 2 == 1 ? pa.outLayer : pa.layer, lc = c % 2 == 1 ? pc.outLayer : pc.layer;
            if(la != lc) return Float.compare(la, lc);
            return Integer.compare(a % 2 == 1 ? pa.outSeq : pa.seq, c % 2 == 1 ? pc.outSeq : pc.seq);
        });
        int[] draw = new int[o.size];
        for(int k = 0; k < o.size; k++) draw[k] = o.get(k);
        return draw;
    }

    public static boolean install(){
        try{
            Events.run(Trigger.draw, FactoryAssembly::draw);
            ReconAssembly.install();
            // (after both sites are drawn: it knows which buildings had their arms out this frame)
            Events.run(Trigger.draw, FactoryAssembly::drawRetracting);
            Events.on(WorldLoadEvent.class, e -> {
                states.clear();
                hands.clear();
                outs.clear();
            });
            return true;
        }catch(Throwable t){
            Log.err("[mshaders] units put together in their factory are left out", t);
            return false;
        }
    }

    /** Whether the unit-build shader is now drawing a unit put together here: then it shows only its blueprint. */
    static boolean frameFor(TextureRegion region){
        return region != null && framed.contains(region);
    }

    static boolean found(TextureRegion r){
        return r != null && r.found();
    }

    /** The parts of a unit type, in the order they come in. */
    static Seq<Piece> recipe(UnitType type){
        Seq<Piece> got = recipes.get(type);
        if(got != null) return got;
        got = new Seq<>();
        boolean mech = false, tank = false;
        Piece spider = null;
        try{
            Unit sample = type.constructor.get();
            mech = sample instanceof Mechc;
            tank = sample instanceof Tankc;
            if(sample instanceof Legsc && type.legCount > 0 && found(type.legRegion)) spider = spiderLegs(type);
        }catch(Throwable t){
            Log.err("[mshaders] parts of " + type.name, t);
        }
        // in steps, evenly over the build: the feet (a mirrored pair together: one, then the other right after), the
        // body, each weapon (pairs together likewise), the cell last (the maker: the weapons took too long to come)
        IntSeq step = new IntSeq(), lag = new IntSeq();
        int steps = 0;
        if(mech && found(type.legRegion)){
            for(int s = -1; s <= 1; s += 2){
                Piece p = piece(0, type.legRegion, null, 0f, 0f, s < 0, -0.02f, 0f);
                p.seq = s < 0 ? 0 : 1;
                p.mech = true;
                got.add(p);
                step.add(steps);
                lag.add(s < 0 ? 0 : 1);
            }
            steps++;
        }
        if(mech && found(type.baseRegion)){
            got.add(piece(0, type.baseRegion, null, 0f, 0f, false, -0.02f, 0f)).peek().seq = 2;
            step.add(steps++);
            lag.add(0);
        }
        if(tank && found(type.treadRegion)){
            got.add(piece(0, type.treadRegion, null, 0f, 0f, false, -0.02f, 0f)).peek().seq = 2;
            step.add(steps++);
            lag.add(0);
        }
        // a spider's legs: folded under the body, lowered on with it
        if(spider != null){
            got.add(spider);
            step.add(steps);
            lag.add(0);
        }
        // the body, lowered on
        Piece body = piece(1, type.region, found(type.outlineRegion) ? type.outlineRegion : null, 0f, 0f, false, 0f, 0f);
        body.outLayer = 0f;
        body.outSeq = 10;
        body.seq = 100;
        got.add(body);
        step.add(steps++);
        lag.add(0);
        // the weapons (a mirrored copy - Weapon.mirror - comes right after its first)
        Seq<Weapon> guns = type.weapons.select(wp -> found(wp.region));
        for(int i = 0; i < guns.size; i++){
            Weapon wp = guns.get(i);
            Piece p = piece(2, wp.region, found(wp.outlineRegion) ? wp.outlineRegion : null, wp.x, wp.y, wp.flipSprite, wp.layerOffset, 0f);
            p.outLayer = wp.layerOffset;
            p.turret = wp.rotate;
            // (an outline under the body for most; a top weapon draws its own just before itself)
            p.outSeq = wp.top ? 200 + i * 2 : 11 + i;
            p.seq = 201 + i * 2;
            got.add(p);
            Weapon prev = i > 0 ? guns.get(i - 1) : null;
            boolean partner = prev != null && prev.region == wp.region && prev.x == -wp.x && prev.y == wp.y && lag.peek() == 0 && step.peek() == steps - 1;
            if(partner){
                step.add(steps - 1);
                lag.add(1);
            }else{
                step.add(steps++);
                lag.add(0);
            }
        }
        // and last the cell
        if(found(type.cellRegion)){
            got.add(piece(3, type.cellRegion, null, 0f, 0f, false, 0f, 0f)).peek().seq = 101;
            step.add(steps++);
            lag.add(0);
        }
        // and a spider stands up: its legs unfold, a pair at a time
        if(spider != null){
            spider.link = got.size;
            got.add(piece(5, type.legRegion, null, 0f, 0f, false, 0f, 0f)).peek().seq = 300;
            step.add(steps++);
            lag.add(0);
        }
        // and the body's own guns (no sprite, a heat glow only: the maker - vela and corvus have no other weapon)
        // fired up for a test, all together, last of all
        boolean fired = false;
        for(int i = 0; i < type.weapons.size; i++){
            Weapon wp = type.weapons.get(i);
            if(found(wp.region) || !found(wp.heatRegion)) continue;
            Piece p = piece(6, wp.heatRegion, null, wp.x, wp.y, wp.flipSprite, 50f, 0f);
            p.seq = 400 + i;
            p.heat = wp.heatColor;
            got.add(p);
            step.add(steps);
            lag.add(0);
            fired = true;
        }
        if(fired) steps++;
        float first = 0.06f, last = 0.94f;
        for(int k = 0; k < got.size; k++){
            got.get(k).lag = lag.get(k);
            got.get(k).at = Math.min((steps <= 1 ? last : first + (last - first) * step.get(k) / (steps - 1f)) + 0.025f * lag.get(k), 0.985f);
        }
        if(Core.settings.getBool("mshaders-test-recipelog", false)){
            StringBuilder sb = new StringBuilder();
            for(Piece p : got) sb.append(" ").append(p.kind).append(":").append(p.region).append("@").append(Strings.autoFixed(p.at, 2)).append("/").append(p.x).append(",").append(p.y).append(p.turret ? "T" : "");
            Log.info("[mshaders] recipe @ (weapons @):@", type.name, type.weapons.size, sb);
            if(spider != null) Log.info("[mshaders] legs @: hip @ foot @ knee @ fold @/@ len @", type.name, java.util.Arrays.toString(spider.hip), java.util.Arrays.toString(spider.foot), java.util.Arrays.toString(spider.knee), java.util.Arrays.toString(spider.foldFoot), java.util.Arrays.toString(spider.foldKnee), type.legLength);
        }
        recipes.put(type, got);
        return got;
    }

    /** A spider's legs (Legsc): where each one's hip, knee and foot are, standing (LegsComp at rest: the foot
     * legLength * legLengthScl out along legAngle, the knee by InverseKinematics with its side) and folded (the knee
     * drawn up close to the hip, the foot tucked in under the body). */
    static Piece spiderLegs(UnitType type){
        Unit u = type.create(mindustry.game.Team.derelict);
        u.set(0f, 0f);
        u.rotation = 90f;
        Legsc lu = (Legsc)u;
        lu.baseRotation(90f);
        // (the legs themselves: legAngle divides by their count)
        lu.resetLegs();
        int n = type.legCount;
        Piece p = piece(4, type.legRegion, null, 0f, 0f, false, -0.02f, 0f);
        p.seq = 0;
        p.hip = new float[n * 2];
        p.foot = new float[n * 2];
        p.knee = new float[n * 2];
        p.foldFoot = new float[n * 2];
        p.foldKnee = new float[n * 2];
        p.side = new boolean[n];
        float len = type.legLength, body = Math.min(type.region.width, type.region.height) * Draw.scl / 2f;
        Vec2 hip = new Vec2(), foot = new Vec2(), knee = new Vec2(), dir = new Vec2();
        for(int i = 0; i < n; i++){
            lu.legOffset(hip, i);
            float ang = lu.legAngle(i);
            foot.trns(ang, len * type.legLengthScl).add(hip);
            boolean side = i < n / 2;
            if(Math.abs(i + 0.5f - n / 2f) <= 0.501f && type.flipBackLegs) side = !side;
            if(type.flipLegSide) side = !side;
            InverseKinematics.solve(len / 2f, len / 2f, Tmp.v6.set(foot).sub(hip), side, knee);
            knee.add(hip);
            p.side[i] = side;
            p.hip[i * 2] = hip.x;
            p.hip[i * 2 + 1] = hip.y;
            p.foot[i * 2] = foot.x;
            p.foot[i * 2 + 1] = foot.y;
            p.knee[i * 2] = knee.x;
            p.knee[i * 2 + 1] = knee.y;
            dir.set(foot).sub(hip).nor();
            // folded (the maker's drawing: legs tucked under the body): the knee drawn up to the body's edge, just
            // showing, the foot in under the body (seen from above, a leg drawn up looks short)
            float kr = Math.min(Math.max(body * 0.92f, hip.len() + 1f), foot.len() * 0.85f), fr = Math.min(body * 0.45f, kr * 0.6f);
            p.foldKnee[i * 2] = dir.x * kr;
            p.foldKnee[i * 2 + 1] = dir.y * kr;
            p.foldFoot[i * 2] = dir.x * fr;
            p.foldFoot[i * 2 + 1] = dir.y * fr;
        }
        return p;
    }

    static Piece piece(int kind, TextureRegion region, TextureRegion outline, float x, float y, boolean flip, float layer, float at){
        Piece p = new Piece();
        p.kind = kind;
        p.region = region;
        p.outline = outline;
        p.x = x;
        p.y = y;
        p.flip = flip;
        p.layer = layer;
        p.at = at;
        return p;
    }

    private static void draw(){
        framed.clear();
        if(Surfaces.live != null) Surfaces.live.beginPieces();
        if(!on() || Vars.state.isMenu() && !MenuWorld.showing()){
            if(states.size > 0) states.clear();
            if(hands.size > 0) hands.clear();
            if(outs.size > 0) outs.clear();
            return;
        }
        // (the look switched mid-build: each site laid out again for it - pieces the arms had brought in would
        // otherwise all come in at once, or a printer's state be taken for the arms')
        int now = look();
        if(now != lastLook){
            lastLook = now;
            states.clear();
            hands.clear();
        }
        printing = now == 1;
        frame++;
        float z = Draw.z();
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f + 64f, hh = Core.camera.height / 2f + 64f;
        BuildScan.factories().each(b -> {
            if(!(b instanceof UnitFactory.UnitFactoryBuild fb) || fb.currentPlan < 0) return;
            var plans = ((UnitFactory)fb.block).plans;
            if(fb.currentPlan >= plans.size) return;
            if(Math.abs(fb.x - cx) > hw || Math.abs(fb.y - cy) > hh) return;
            // (one the game does not draw - in the fog, never seen - gets nothing either)
            if(fb.inFogTo(Vars.player.team()) && !fb.wasVisible) return;
            UnitType type = plans.get(fb.currentPlan).unit;
            State st = states.get(fb.id);
            if(st == null || st.build != fb || st.type != type){
                st = new State(fb, type, fb.fraction(), null);
                states.put(fb.id, st);
            }
            st.seen = frame;
            st.rot = fb.rotdeg() - 90f;
            framed.add(type.fullIcon);
            Draw.z(Layer.blockOver + 0.05f);
            if(printing){
                // (the printer needs no pieces brought in: the bar prints them all as it passes)
                PrintGantry.factory(st, fb.fraction());
            }else{
                st.step(fb.fraction());
                drawSite(st);
            }
        });
        var keys = states.keys();
        IntSeq gone = null;
        while(keys.hasNext){
            int key = keys.next();
            if(states.get(key).seen != frame){
                if(gone == null) gone = new IntSeq();
                gone.add(key);
            }
        }
        if(gone != null) for(int i = 0; i < gone.size; i++) states.remove(gone.get(i));
        Draw.reset();
        Draw.z(z);
    }

    static float shift;
    /** the look the sites were laid out for, and whether this frame's is the printer */
    static int lastLook = -1;
    static boolean printing;

    private static void drawSite(State st){
        shift = Core.settings.getInt("mshaders-test-assemblyshift", 0);
        float rot = st.rot, edge = edge(st.build, st.type, st.type);
        armsBegin(st.build, rot, st.build.x + shift, st.build.y, st, true, st.type);
        // in the game's own order (UnitType.draw); pass 1: a weapon still being carried in rides over the rest, outline
        // and all, and takes its place in that order once set
        for(int pass = 0; pass < 2; pass++){
            for(int e : st.draw){
                int k = e / 2;
                if(!st.in[k]) continue;
                Piece p = st.pieces.get(k);
                boolean carried = p.kind == 2 && Time.time - st.since[k] < slideTime + seatTime * 0.5f;
                if(carried != (pass == 1)) continue;
                boolean outline = e % 2 == 1;
                drawPiece(st, k, p, outline ? p.outline : p.region, outline, rot, edge);
            }
        }
        weld(st, rot, edge, st.build.x + shift, st.build.y, true);
        drawArms();
        weldFx();
        Draw.color();
    }

    /** How far out the arms reach from: under the top's ring, or the unit's own edge if it is bigger. */
    static float edge(Building b, UnitType a, UnitType c){
        float half = b.block.size * Vars.tilesize / 2f;
        return Math.max(half * 0.44f, Math.max(Math.max(a.fullIcon.width, a.fullIcon.height), Math.max(c.fullIcon.width, c.fullIcon.height)) * Draw.scl / 2f);
    }

    /** Where a weapon drawPiece carries in starts from (world), if not from under the top at its side: a reconstructor's
     * printed weapon set down beside the unit (ReconAssembly). NaN: from the side, as in a factory. */
    static float carryFromX = Float.NaN, carryFromY = Float.NaN;

    static void drawPiece(State st, int k, Piece p, TextureRegion r, boolean outline, float rot, float edge){
        var fb = st.build;
        float age = Time.time - st.since[k];
        // (test: mshaders-test-assemblyshift moves the unit that many world units right, out of the factory, to set
        // beside a real one)
        v.set(p.x, p.y).rotate(rot).add(fb.x + shift, fb.y);
        float sx = v.x, sy = v.y;
        float px = sx, py = sy, scale = 1f, alpha = 1f, armAt = -1f, ox = 0f, oy = 0f;
        if(p.kind == 5) return;
        if(p.kind == 6){
            drawIgnite(st, k, p, rot, sx, sy, age);
            return;
        }
        float in = p.kind == 2 ? slideTime : dropTime;
        if(p.kind == 4){
            // lowered on folded, with the body
            float q = Mathf.clamp(age / in);
            drawSpider(st, k, p, rot, sx, sy, 1f + 0.45f * Interp.pow2Out.apply(1f - q), Mathf.clamp(q * 3f), false);
            return;
        }
        if(age < in){
            float q = age / in;
            if(p.kind == 2){
                // a weapon: carried in from its own side, out from under the top - or from where it was set down
                // beside the unit (carryFromX, Y: a reconstructor's printed weapon)
                if(Float.isNaN(carryFromX)){
                    float side = p.x < 0f || p.x == 0f && p.flip ? -1f : 1f;
                    w.set(side, 0f).rotate(rot);
                    float along = Math.max(edge - ((sx - fb.x - shift) * w.x + (sy - fb.y) * w.y), 0f);
                    ox = w.x * along;
                    oy = w.y * along;
                }else{
                    ox = carryFromX - sx;
                    oy = carryFromY - sy;
                }
                float slide = 1f - Interp.pow3Out.apply(q);
                px = sx + ox * slide;
                py = sy + oy * slide;
                armAt = 1f;
            }else{
                // lowered on from above: big and faint, settling to its place; its shadow closing in under it
                float drop = 1f - q;
                scale = 1f + 0.45f * Interp.pow2Out.apply(1f - q) * (p.kind == 3 ? 1.4f : 1f);
                alpha = Mathf.clamp(q * 3f);
                if(!outline){
                    Draw.color(0f, 0f, 0f, 0.3f * q);
                    rect(r, sx + 2.5f * drop, sy - 2.5f * drop, rot, p, 1f + 0.2f * drop);
                }
            }
        }else if(p.kind == 2){
            float back = 1f - Mathf.clamp((age - in - seatTime) / armRest);
            if(back > 0f) armAt = back;
        }
        if(armAt > 0f && !outline){
            // the corner arm on its side carries it
            float side = p.x < 0f || p.x == 0f && p.flip ? -1f : 1f;
            boolean got = job(side, p.y, px, py, armAt, 0);
            if(age < in && holdForArm(st, k, got)){
                // (still waiting under the top - or where it was set down - for the arm: where its carry starts)
                age = 0f;
                px = sx + ox;
                py = sy + oy;
            }
        }
        float seatAge = age - in;
        float flash = seatAge >= 0f && seatAge < seatTime ? 0.75f * (1f - seatAge / seatTime) : 0f;
        if(p.kind == 3 && !outline){
            // the cell: the team's colour, glowing up as it goes in
            Draw.color(tmp.set(fb.team.color).lerp(Color.white, 0.25f * Mathf.clamp(1f - seatAge / 30f)), alpha);
        }else{
            Draw.color(1f, 1f, 1f, alpha);
        }
        if(flash > 0f && !outline) Draw.mixcol(Color.white, flash);
        rect(r, px, py, rot, p, scale);
        Draw.mixcol();
        if(!outline && seatAge >= 0f && seatAge < seatTime + 6f){
            float size = Math.max(r.width, r.height) * Draw.scl;
            sparks(st, k, px, py, seatAge / (seatTime + 6f), Math.max(size * 0.35f, 2f), p.kind == 3 ? fb.team.color : Pal.accent);
        }
    }

    static final float unfoldTime = 16f, unfoldGap = 5f, fillTime = 36f, fireHold = 12f, coolTime = 50f;
    static final TextureRegion lit = new TextureRegion();

    /** A barrel test-fired: its heat glow fills from the back to the muzzle (a bright edge running ahead), flares,
     * throws sparks off the muzzle, and cools away. */
    static void drawIgnite(State st, int k, Piece p, float rot, float sx, float sy, float age){
        float fill = Mathf.clamp(age / fillTime), hold = age - fillTime;
        float glow = hold < fireHold ? 1f : 1f - Mathf.clamp((hold - fireHold) / coolTime);
        if(glow <= 0f || age < 0f) return;
        TextureRegion r = p.region;
        float wd = r.width * Draw.scl, h = r.height * Draw.scl;
        lit.set(r);
        lit.v = r.v2 - (r.v2 - r.v) * fill;
        float t = Time.time + k * 13f;
        float flick = 0.8f + 0.2f * Mathf.absin(t, 2.1f, 1f);
        Draw.blend(Blending.additive);
        Color c = p.heat == null ? Pal.turretHeat : p.heat;
        // the flare when it is full
        float flare = hold >= 0f ? Mathf.clamp(1f - hold / 18f) : 0f;
        Draw.color(tmp.set(c).lerp(Color.white, 0.35f * flare), glow * flick);
        v.set(p.x, p.y - h / 2f + h * fill / 2f).rotate(rot).add(st.build.x + shift, st.build.y);
        Draw.rect(lit, v.x, v.y, wd * (p.flip ? -1f : 1f), h * fill, rot);
        if(fill < 1f){
            v.set(p.x, p.y - h / 2f + h * fill).rotate(rot).add(st.build.x + shift, st.build.y);
            Draw.color(Color.white, c, 0.3f);
            Draw.alpha(0.9f);
            Lines.stroke(0.8f);
            Lines.lineAngleCenter(v.x, v.y, rot, wd * 0.5f);
        }
        if(hold >= 0f && hold < 22f){
            v.set(p.x, p.y + h / 2f).rotate(rot).add(st.build.x + shift, st.build.y);
            Draw.color(c, 0.5f * (1f - hold / 22f));
            Fill.circle(v.x, v.y, 2.5f * (1f + hold / 22f));
            Draw.blend(Blending.normal);
            sparks(st, 900 + k, v.x, v.y, hold / 22f, 3.5f, c);
        }
        Draw.blend(Blending.normal);
        Draw.color();
    }

    static final Vec2 hp = new Vec2(), ft = new Vec2(), kn = new Vec2(), ext = new Vec2();

    /** A spider's legs as UnitType.drawLegs draws them (front first; per leg the foot, the leg hip to knee, the leg
     * base knee to foot - under it if legBaseUnder -, the knee joint; then the hip joints and the base), folded or
     * unfolding (the piece p.link brings them out a pair at a time, the knee arching out; folding: the other way),
     * centred at (cx, cy), scaled about it. */
    /** While a reconstructor prints a spider (ReconAssembly): the print line, in the unit's frame (up = its nose); each
     * leg, hip joint and the base come in only once the line has reached their lowest point, hot, cooling as it goes on
     * (the maker: the folded legs showed as a faint grey lump over the bay before the print got there). NaN: all at once. */
    static float legLine = Float.NaN;
    static final float legFade = 3f;
    static final Color legHot = new Color(1f, 0.55f, 0.2f, 1f);

    /** How far the print line is past y (the unit's frame): 0 not reached, 1 done (always 1 without a line). */
    static float shown(float y){
        if(Float.isNaN(legLine)) return 1f;
        // (legAbove: the old unit's legs in a printer, the other way - there until the bar comes to them, gone under it)
        float s = Mathf.clamp((legLine - y) / legFade);
        return legAbove ? 1f - s : s;
    }

    /** With legLine: the legs drawn are the old ones, above the printer's bar (PrintGantry); reset right after use. */
    static boolean legAbove;

    /** With legLine, the printer (PrintGantry): each leg cut at the line as the body is - the new one below it, the old
     * one above (legAbove) - instead of switched whole at its lowest point (a reviewer: a folded leg popped in whole,
     * sticking out above the bar ahead of the print; an old one vanished while most of it was still above the bar);
     * the feet, joints switched by their middles; the base left to PrintGantry (cut as a body piece). Reset after use. */
    static boolean legCrop;

    /** the spider being drawn: its middle, turn and scale, to read a point back into its own frame (legCrop) */
    static float spX, spY, spRot, spScale = 1f;
    static final TextureRegion legCut = new TextureRegion();

    /** World point (x, y) in the spider's own frame: how far up (towards its nose). */
    static float frameY(float x, float y){
        return (-(x - spX) * Mathf.sinDeg(spRot) + (y - spY) * Mathf.cosDeg(spRot)) / spScale;
    }

    /** The colour for a cut leg whose highest point is at top (the spider's frame): the new one warm until the line is
     * past all of it, the old one as it is. */
    static void legCropColour(float alpha, float top){
        Draw.color(1f, 1f, 1f, alpha);
        float s = legAbove ? 1f : Mathf.clamp((legLine - top) / legFade);
        if(s < 1f) Draw.mixcol(legHot, 0.75f * (1f - s));
        else Draw.mixcol();
    }

    /** A leg segment, region r from (x1, y1) to (x2, y2) as Lines.line draws it (its picture along the length), cut at
     * legLine while legCrop; its normal map noted (the legs had none: the bay floor's showed through them). */
    static void legSeg(TextureRegion r, float x1, float y1, float x2, float y2){
        float t0 = 0f, t1 = 1f;
        if(legCrop && !Float.isNaN(legLine)){
            // (kept where s < 0: below the line for the new leg, above it for the old)
            float sa = frameY(x1, y1) - legLine, sc = frameY(x2, y2) - legLine;
            if(legAbove){
                sa = -sa;
                sc = -sc;
            }
            if(sa >= 0f && sc >= 0f) return;
            if(sa > 0f) t0 = sa / (sa - sc);
            else if(sc > 0f) t1 = sa / (sa - sc);
        }
        float ax = Mathf.lerp(x1, x2, t0), ay = Mathf.lerp(y1, y2, t0), bx = Mathf.lerp(x1, x2, t1), by = Mathf.lerp(y1, y2, t1);
        float len = Mathf.dst(ax, ay, bx, by);
        if(len < 0.01f) return;
        legCut.set(r);
        legCut.u = r.u + (r.u2 - r.u) * t0;
        legCut.u2 = r.u + (r.u2 - r.u) * t1;
        Lines.line(legCut, ax, ay, bx, by, false);
        if(Surfaces.live != null) Surfaces.live.unitPiece(r, t0, 0f, t1, 1f, (ax + bx) / 2f, (ay + by) / 2f, len, Lines.getStroke(), Mathf.angle(bx - ax, by - ay));
    }

    /** The colour for a part shown that far: alpha, and the print's heat while it is new. */
    static void legColour(float alpha, float show){
        Draw.color(1f, 1f, 1f, alpha * show);
        if(show < 1f) Draw.mixcol(legHot, 0.75f * (1f - show));
        else Draw.mixcol();
    }

    static void drawSpider(State st, int k, Piece p, float rot, float cx, float cy, float scale, float alpha, boolean folding){
        UnitType t = st.type;
        int n = p.hip.length / 2;
        // a new spider keeps its legs folded in the factory: it stands up once out (the maker: "spreading them in the
        // factory looks odd"); only an old one being taken apart folds them in
        boolean go = folding && p.link >= 0 && st.in[p.link];
        float since = go ? Time.time - st.since[p.link] : 0f;
        boolean crop = legCrop && !Float.isNaN(legLine);
        spX = cx;
        spY = cy;
        spRot = rot;
        spScale = scale;
        for(int j = n - 1; j >= 0; j--){
            int i = j % 2 == 0 ? j / 2 : n - 1 - j / 2;
            int g = Math.min(i, n - 1 - i);
            float u = go ? Mathf.clamp((since - g * unfoldGap) / unfoldTime) : 0f;
            if(folding) u = 1f - u;
            float e = Interp.pow2InInverse.apply(u);
            at(hp, p.hip, i, rot, cx, cy, scale);
            ft.set(Mathf.lerp(p.foldFoot[i * 2], p.foot[i * 2], e), Mathf.lerp(p.foldFoot[i * 2 + 1], p.foot[i * 2 + 1], e));
            kn.set(Mathf.lerp(p.foldKnee[i * 2], p.knee[i * 2], e), Mathf.lerp(p.foldKnee[i * 2 + 1], p.knee[i * 2 + 1], e));
            // the knee arches out while the leg swings over
            float arch = Mathf.sin(u * Mathf.PI) * t.legLength * 0.12f;
            w.set(kn.x - p.hip[i * 2], kn.y - p.hip[i * 2 + 1]).nor().scl(arch);
            kn.add(w);
            ft.scl(scale).rotate(rot).add(cx, cy);
            kn.scl(scale).rotate(rot).add(cx, cy);
            int flips = Mathf.sign(i >= n / 2f);
            ext.set(ft).sub(kn).inv().setLength(t.legExtension * scale);
            float land = go && !folding ? since - g * unfoldGap - unfoldTime : -1f;
            // (printed in: from its lowest point, folded as it lies)
            // (cut at the line - legCrop -: the leg itself whole here, each bit of it cut or switched below)
            float show = crop ? 1f : shown(Math.min(p.hip[i * 2 + 1], Math.min(p.foldFoot[i * 2 + 1], p.foldKnee[i * 2 + 1])) * scale);
            if(show <= 0f) continue;
            float footShow = crop ? shown(frameY(ft.x, ft.y)) : show;
            if(found(t.footRegion) && footShow > 0f){
                Draw.color(1f, 1f, 1f, alpha * footShow);
                if(u > 0.5f || folding) Drawf.shadow(ft.x, ft.y, t.footRegion.width * t.footRegion.scl() * 1.5f * scale, alpha * footShow * (folding ? u : 1f));
                legColour(alpha, footShow);
                if(land >= 0f && land < 8f) Draw.mixcol(Color.white, 0.7f * (1f - land / 8f));
                unitRect(t.footRegion, ft.x, ft.y, t.footRegion.width * Draw.scl * scale, t.footRegion.height * Draw.scl * scale, hp.angleTo(ft));
                Draw.mixcol();
            }
            if(crop) legCropColour(alpha, Math.max(frameY(hp.x, hp.y), Math.max(frameY(kn.x, kn.y), frameY(ft.x, ft.y))));
            else legColour(alpha, show);
            if(t.legBaseUnder){
                legBase(t, flips, scale);
                legTop(t, flips, scale);
            }else{
                legTop(t, flips, scale);
                legBase(t, flips, scale);
            }
            float jointShow = crop ? shown(frameY(kn.x, kn.y)) : show;
            if(found(t.jointRegion) && jointShow > 0f){
                legColour(alpha, jointShow);
                unitRect(t.jointRegion, kn.x, kn.y, t.jointRegion.width * Draw.scl * scale, t.jointRegion.height * Draw.scl * scale, 0f);
            }
            Draw.mixcol();
            if(land >= 0f && land < seatTime + 6f) sparks(st, k * 16 + i, ft.x, ft.y, land / (seatTime + 6f), 2.5f * scale, Pal.accent);
        }
        Draw.color(1f, 1f, 1f, alpha);
        if(found(t.baseJointRegion)){
            for(int j = n - 1; j >= 0; j--){
                int i = j % 2 == 0 ? j / 2 : n - 1 - j / 2;
                // (cut at the line: by its middle, a small sprite - not shown whole above the bar ahead of the print)
                float show = shown((p.hip[i * 2 + 1] - (crop ? 0f : t.baseJointRegion.height * Draw.scl / 2f)) * scale);
                if(show <= 0f) continue;
                legColour(alpha, show);
                at(hp, p.hip, i, rot, cx, cy, scale);
                unitRect(t.baseJointRegion, hp.x, hp.y, t.baseJointRegion.width * Draw.scl * scale, t.baseJointRegion.height * Draw.scl * scale, rot + 90f);
            }
        }
        // (cut at the line: the base is PrintGantry's, printed or cut as a body piece)
        if(found(t.baseRegion) && !crop){
            float show = shown(-t.baseRegion.height * Draw.scl * scale / 2f);
            if(show > 0f){
                legColour(alpha, show);
                unitRect(t.baseRegion, cx, cy, t.baseRegion.width * Draw.scl * scale, t.baseRegion.height * Draw.scl * scale, rot);
            }
        }
        Draw.mixcol();
        Draw.color();
    }

    static void legTop(UnitType t, int flips, float scale){
        Lines.stroke(t.legRegion.height * t.legRegion.scl() * flips * scale);
        legSeg(t.legRegion, hp.x, hp.y, kn.x, kn.y);
    }

    static void legBase(UnitType t, int flips, float scale){
        Lines.stroke(t.legBaseRegion.height * t.legRegion.scl() * flips * scale);
        legSeg(t.legBaseRegion, kn.x + ext.x, kn.y + ext.y, ft.x, ft.y);
    }

    static Vec2 at(Vec2 out, float[] xy, int i, float rot, float cx, float cy, float scale){
        return out.set(xy[i * 2], xy[i * 2 + 1]).scl(scale).rotate(rot).add(cx, cy);
    }

    /** The welding arm (in place of the game's line swept to and fro across the unit, which ReconAssembly hides): out
     * from the back wall to the piece set in last, its torch wandering over it - a bright flickering point and sparks.
     * Pieces still coming in are left to their own arms; scanDone: the feet and body are on (an upgrade: once they are
     * printed and their panels welded - ReconAssembly). */
    static final float weldSpot = 72f, weldMove = 20f, seamTime = 110f;

    static void weld(State st, float rot, float edge, float bx, float by, boolean scanDone){
        int k = -1, body = -1;
        float best = 0f;
        for(int i = 0; i < st.pieces.size; i++){
            Piece p = st.pieces.get(i);
            if(p.kind == 1) body = i;
            if(p.kind >= 4) continue;
            boolean on = st.at[i] > 1.5f ? scanDone : st.in[i];
            if(!on) continue;
            float set = st.since[i] + (p.kind == 2 ? slideTime : dropTime) + seatTime;
            if(set > Time.time) continue;
            if(k < 0 || set > best){
                k = i;
                best = set;
            }
        }
        // (nothing set lately - all on long since: the body)
        if(k >= 0 && best < Time.time - 600f && body >= 0 && (st.at[body] > 1.5f ? scanDone : st.in[body])) k = body;
        if(k < 0) return;
        Piece p = st.pieces.get(k);
        fxState = st;
        fxK = k;
        fxArrive = 0f;
        float t = Time.time + (st.build.id * 37f) % (weldSpot * 64f);
        float hw = p.region.width * Draw.scl * 0.3f, hh = p.region.height * Draw.scl * 0.3f;
        // a seam at a time: hop to a spot (eased), hold there welding, hop on
        int spot = (int)(t / weldSpot);
        float ph = t - spot * weldSpot, move = Interp.smooth.apply(Mathf.clamp(ph / weldMove));
        long sd = st.build.id * 131L + k * 17L;
        float ox = Mathf.lerp(Mathf.randomSeedRange(sd + (spot - 1) * 7L, hw), Mathf.randomSeedRange(sd + spot * 7L, hw), move);
        float oy = Mathf.lerp(Mathf.randomSeedRange(sd + (spot - 1) * 7L + 3, hh), Mathf.randomSeedRange(sd + spot * 7L + 3, hh), move);
        float on = Mathf.clamp((ph - weldMove) / 4f);
        boolean seam = p.kind == 2;
        float sx0 = 0f, sy0 = 0f;
        boolean ring = seam && p.turret;
        float ringR = 0f, ringFrom = 0f, ringQ = 0f;
        if(ring){
            // a turret on top of the body: welded round its mount (the maker: "the turrets on the body get welded
            // round"), a full turn at a time
            ringR = Math.max(Math.min(p.region.width, p.region.height) * Draw.scl * 0.3f, 1.2f);
            // (round and round at one steady speed, the hot bead trailing three quarters of a turn: no restarts, no
            // easing - those made it look to stutter)
            float ang = t / seamTime * 360f;
            ringQ = 0.75f;
            ringFrom = ang - 270f;
            Tmp.v3.trns(ang, ringR);
            ox = Tmp.v3.x;
            oy = Tmp.v3.y;
            on = 1f;
            seam = false;
        }
        if(seam){
            // a weapon: one long straight seam down the face it is set on (its side toward the body), drawn to and
            // fro end to end (the maker: "drag along the joining face in a long straight line")
            float side = p.x < 0f || p.x == 0f && p.flip ? -1f : 1f;
            float fx = p.x - side * p.region.width * Draw.scl * 0.32f, half = p.region.height * Draw.scl * 0.36f;
            float pass = t / seamTime, q = pass % 1f;
            boolean back = ((int)pass) % 2 == 1;
            float y0 = back ? p.y + half : p.y - half, y1 = back ? p.y - half : p.y + half;
            float qe = Interp.smooth.apply(q);
            ox = fx - p.x;
            oy = Mathf.lerp(y0, y1, qe) - p.y;
            v.set(fx, y0).rotate(rot).add(bx, by);
            sx0 = v.x;
            sy0 = v.y;
            on = Mathf.clamp(q * 8f) * Mathf.clamp((1f - q) * 8f);
        }
        v.set(p.x + ox, p.y + oy).rotate(rot).add(bx, by);
        float tx = v.x, ty = v.y;
        // a back corner's arm (the one on the target's side), if not busy carrying
        if(!job(p.x + ox, -1f, tx, ty, 1f, 1)){
            // (the arm taken for carrying: the bead starts over when it is back)
            st.beadAge = 0f;
            st.beadPass = -1;
            fxState = null;
            return;
        }
        fxOn = true;
        fxRing = ring;
        fxSeam = seam;
        fxX = tx;
        fxY = ty;
        fxSx = sx0;
        fxSy = sy0;
        fxGlow = on;
        fxT = t;
        if(ring){
            v.set(p.x, p.y).rotate(rot).add(bx, by);
            fxCx = v.x;
            fxCy = v.y;
            fxR = ringR;
            fxFrom = ringFrom + rot;
            fxQ = ringQ;
        }
    }

    static boolean fxOn, fxRing, fxSeam;
    /** The site being welded, its piece, and how far the torch is there (drawArms: 1 = on the spot). */
    static State fxState;
    static int fxK;
    static float fxArrive;
    static float fxX, fxY, fxSx, fxSy, fxGlow, fxT, fxCx, fxCy, fxR, fxFrom, fxQ;

    /** The weld itself, over the arms: the bead left behind (a seam's line, a turret's ring), the hot point and sparks. */
    static void weldFx(){
        // the idle arms' torches
        for(int j = 0; j < 4; j++){
            if(idleGlow[j] > 0.01f) torch(idleX[j], idleY[j], idleGlow[j], armsOf == null ? j : (armsOf.id * 3.1f) % 100f + j * 17f, Time.time + j * 13f);
            idleGlow[j] = 0f;
        }
        if(!fxOn) return;
        fxOn = false;
        float tx = fxX, ty = fxY, t = fxT;
        // the bead is left only where the torch has been: none before it gets there, growing behind it from where it
        // started (dropping back off while it is away, not all at once)
        State st = fxState;
        fxState = null;
        boolean lit = fxArrive > 0.3f;
        float age = 0f;
        if(st != null){
            if(st.beadK != fxK){
                st.beadK = fxK;
                st.beadAge = 0f;
                st.beadPass = -1;
            }
            st.beadAge = lit ? st.beadAge + Time.delta : Math.max(st.beadAge - Time.delta * 2f, 0f);
            age = st.beadAge;
            int pass = (int)(t / seamTime);
            if(!lit) st.beadPass = -1;
            else if(st.beadPass != pass){
                // (just got there: from here; a new pass begun while there: from that pass's end)
                if(st.beadPass < 0){
                    st.beadX = tx;
                    st.beadY = ty;
                }else{
                    st.beadX = fxSx;
                    st.beadY = fxSy;
                }
                st.beadPass = pass;
            }
        }
        Draw.blend(Blending.additive);
        Lines.stroke(0.9f * ArmParts.scale);
        Draw.color(Pal.accent, 0.5f);
        if(fxRing && age > 0f){
            float q = Math.min(fxQ, age / seamTime);
            Lines.arc(fxCx, fxCy, fxR, q, fxFrom + (fxQ - q) * 360f);
        }
        if(fxSeam && st != null && st.beadPass >= 0) Lines.line(st.beadX, st.beadY, tx, ty);
        Draw.blend(Blending.normal);
        if(fxGlow <= 0f){
            Draw.color();
            return;
        }
        torch(tx, ty, fxGlow, armsOf == null ? 0f : (armsOf.id * 3.1f) % 100f, t);
        Draw.color();
    }

    static final Color torchCol = new Color(), sparkCol = new Color();

    /** A torch burning at (x, y): the furnaces' fire (FurnaceFire - the maker: "use the smelter's light just as it
     * is"), small, a few short sparks in its colours and a flickering light. */
    static void torch(float x, float y, float glow, float seed, float t){
        if(glow <= 0.01f) return;
        FurnaceFire.weldTone(torchCol);
        FurnaceFire.flame(x, y, 1.2f * ArmParts.scale, glow, seed, torchCol);
        int sd = (int)(t / 4f);
        Draw.blend(Blending.additive);
        Lines.stroke(0.5f);
        for(int s = 0; s < 3; s++){
            float ang = Mathf.randomSeed(sd * 7L + s + (long)(seed * 10f), 360f), d = Mathf.randomSeed(sd * 13L + s, 1.2f, 3.2f);
            Draw.color(sparkCol.set(1f, 0.85f, 0.5f, 1f).lerp(torchCol, Mathf.randomSeed(sd * 3L + s)));
            Draw.alpha(0.8f * glow);
            Tmp.v2.trns(ang, d).add(x, y);
            Lines.lineAngle(Tmp.v2.x, Tmp.v2.y, ang, 1.1f);
        }
        Draw.blend(Blending.normal);
        Draw.color();
        Drawf.light(x, y, 16f * ArmParts.scale, torchCol, 0.45f * glow * FurnaceFire.flickerAt(seed));
    }

    // the arms, each fixed in a corner of the factory (the maker: "fix them to the corners, not popping in and
    // out"), one to four by the block (armCount): idle there folded, reaching out for a job - a piece to carry in or
    // out, a seam to weld. Kept per corner (j: bit 0 right, bit 1 front); a corner with no arm is never given one
    static final boolean[] busy = new boolean[4];
    static final float[] jobX = new float[4], jobY = new float[4];
    static final int[] jobTool = new int[4];
    /** a torch job given with its own glow (torchFor: a reconstructor's panel seams), or < 0 (the welding arm's, by fx) */
    static final float[] jobGlow = new float[4];
    static int lastJob = -1;
    static Building armsOf;
    static float armsRot, armsCx, armsCy;

    /** the unit on the stand (the idle arms weld it), and whether its feet and body are on (an upgrade: the scan) */
    static State armsSt;
    /** a reconstructor's upgrade before its print, and where it is: idle arms weld the old body then (null: the new one) */
    static ReconAssembly.Swap idleOld;
    static float idleOldP;
    static float armsWork = 1f;
    static boolean armsScan;
    static final float[] idleX = new float[4], idleY = new float[4], idleGlow = new float[4];

    /** Which corners have an arm for the building being drawn (bit j: corner j), its arms' segment length, and the
     * length today's arms have there (0.46 of the half: what the parts' size goes by). */
    static int armMask = 9;
    static float armSeg = 1f, armBase = 1f;
    /** plan(): what it worked out */
    static int planMask;
    static float planSeg, planBase;
    static final FloatSeq planPts = new FloatSeq();

    /** How many arms a block has (the maker: "unit factory 1 arm, additive 1, multiplicative 2, exponential 3,
     * tetrative 4"): any unit factory one; the reconstructors by name, any other by its size (3 or less 1, 5 2, 7 3,
     * 9 and up 4). */
    static int armCount(mindustry.world.Block block){
        if(block instanceof UnitFactory) return 1;
        switch(block.name){
            case "additive-reconstructor": return 1;
            case "multiplicative-reconstructor": return 2;
            case "exponential-reconstructor": return 3;
            case "tetrative-reconstructor": return 4;
        }
        int s = block.size;
        return s <= 3 ? 1 : s <= 5 ? 2 : s <= 7 ? 3 : 4;
    }

    /** Lay out the arms of building b putting together unit c (from a, for an upgrade; a == c in a factory): into
     * planMask, planSeg, planBase. Two arms: back left and front right, as before; three: and back right; four: all.
     * One: the corner that has the least far to reach. The arms' length: today's (0.46 of the half), longer only
     * if some part of the unit (its pieces' boxes, and where weapons are carried in from at the edge) is out of reach of
     * the arm nearest it - so one arm alone gets long enough to reach all of it. */
    static void plan(Building b, UnitType a, UnitType c){
        float half = b.block.size * Vars.tilesize / 2f, cc = half * 0.6f, base = half * 0.46f;
        int n = armCount(b.block);
        planPts.clear();
        float e = edge(b, a, c);
        points(recipe(a), e);
        if(c != a) points(recipe(c), e);
        int mask;
        if(n >= 4) mask = 15;
        else if(n == 3) mask = 1 | 2 | 8;
        else if(n == 2) mask = 1 | 8;
        else{
            // (front right first on a tie, as the two-arm layout's front arm; then the others)
            mask = 8;
            float best = Float.MAX_VALUE;
            for(int j : oneOrder){
                float far = 0f;
                for(int i = 0; i < planPts.size; i += 2) far = Math.max(far, cornerDst(j, cc, planPts.items[i], planPts.items[i + 1]));
                if(far < best - 0.01f){
                    best = far;
                    mask = 1 << j;
                }
            }
        }
        // the farthest any part is from the arm nearest it
        float need = 0f;
        for(int i = 0; i < planPts.size; i += 2){
            float near = Float.MAX_VALUE;
            for(int j = 0; j < 4; j++) if((mask & (1 << j)) != 0) near = Math.min(near, cornerDst(j, cc, planPts.items[i], planPts.items[i + 1]));
            need = Math.max(need, near);
        }
        planMask = mask;
        planBase = base;
        // (an arm reaches 2 * 0.95 of its segment where it is sure to get there: idleWeld, ReconAssembly.segment)
        planSeg = Math.max(base, need / 1.9f);
    }

    static final int[] oneOrder = {3, 0, 1, 2};

    static float cornerDst(int j, float cc, float x, float y){
        return Mathf.dst((j & 1) == 1 ? cc : -cc, (j & 2) == 2 ? cc : -cc, x, y);
    }

    /** The spots the arms have to get to on these pieces (the unit's frame): each feet, body, weapon and cell piece's
     * box (corners, edge middles, middle), and where a weapon is carried in from or out to at the edge. */
    static void points(Seq<Piece> pieces, float edge){
        for(Piece p : pieces){
            if(p.kind >= 4 || p.region == null) continue;
            float hw = p.region.width * Draw.scl / 2f, hh = p.region.height * Draw.scl / 2f;
            for(int i = -1; i <= 1; i++) for(int j = -1; j <= 1; j++) planPts.add(p.x + i * hw, p.y + j * hh);
            if(p.kind == 2) planPts.add(p.x < 0f || p.x == 0f && p.flip ? -edge : edge, p.y);
        }
    }

    static void armsBegin(Building b, float rot, float cx, float cy, State st, boolean scanDone, UnitType other){
        plan(b, other, st.type);
        armMask = planMask;
        armSeg = planSeg;
        armBase = planBase;
        armsSt = st;
        idleOld = null;
        armsScan = scanDone;
        armsOf = b;
        // the arms come up out of their hatches as the work starts (outs: how far out, per building)
        Out o = outs.get(b.id);
        if(o == null || o.build != b){
            if(o == null) outs.put(b.id, o = new Out());
            o.build = b;
            // (one already well on with its work when first seen - scrolled to, a save loaded - has them out already)
            o.out = b instanceof mindustry.world.blocks.units.UnitBlock.UnitBuild ub && ub.progress > 90f ? 1f : 0f;
            o.worked = frame - 1;
            o.mask = armMask;
        }
        // (one arm's corner is picked per unit: another unit can want another corner. The arm out in the old one
        // goes back down into its hatch first, and only then comes up in the new one - not gone from one corner and
        // there in the other in the same frame)
        boolean moving = o.mask != armMask && o.out > 0f;
        if(moving){
            // (under jobOut at once, so the old arm takes no jobs for the new unit on its way down; it still stands
            // all the way up there - up is 1 from 0.85 - so nothing jumps)
            o.out = Math.min(o.out, jobOut - 0.001f);
            if(o.worked != frame) o.out = Math.max(o.out - Time.delta / outTime, 0f);
            armMask = o.mask;
            armSeg = o.seg;
            armBase = o.base;
        }else if(o.worked != frame) o.out = Math.min(o.out + Time.delta / outTime, 1f);
        o.worked = frame;
        o.mask = armMask;
        o.seg = armSeg;
        o.base = armBase;
        o.rot = rot;
        armsOut = o.out;
        // (a factory standing idle - no power, no stuff - does not weld: the torches burn as it works)
        armsWork = b instanceof mindustry.world.blocks.units.UnitBlock.UnitBuild u ? Mathf.clamp(u.speedScl * 2f) : 1f;
        armsRot = rot;
        armsCx = cx;
        armsCy = cy;
        fxOn = false;
        java.util.Arrays.fill(busy, false);
        java.util.Arrays.fill(jobGlow, -1f);
    }

    static float half(){
        return armsOf.block.size * Vars.tilesize / 2f;
    }

    /** Arm j's mount: corner (bit 0: right, bit 1: front), in the opening under the top's corner. */
    static Vec2 mountOf(int j, Vec2 out){
        float c = half() * 0.6f;
        return out.set((j & 1) == 1 ? c : -c, (j & 2) == 2 ? c : -c).rotate(armsRot).add(armsCx, armsCy);
    }

    /** Where arm j's hand rests: the arm folded up like a jackknife along its diagonal - the upper arm out toward the
     * middle, the forearm back along it at a small angle - so it lies under the top's X beam, the four alike but
     * mirrored (bent at the elbow to a side, at rest the four made a hooked cross); breathing a little. The fold's
     * side is the one the arm bends to (arm, armSide 1), so the elbow comes where it is meant to. */
    static Vec2 restOf(int j, Vec2 out){
        float c = half() * 0.6f, seg = armSeg;
        float mx = (j & 1) == 1 ? c : -c, my = (j & 2) == 2 ? c : -c;
        float dl = Mathf.len(mx, my), dx = -mx / dl, dy = -my / dl;
        // (an arm made long to reach all of the unit alone would fold out over the middle: it lies turned in toward
        // a wall instead, the same way round in every corner)
        float tilt = Mathf.clamp((seg / Math.max(armBase, 0.01f) - 1.1f) * 60f, 0f, 40f);
        if(tilt > 0f){
            Tmp.v4.set(dx, dy).rotate(tilt);
            dx = Tmp.v4.x;
            dy = Tmp.v4.y;
        }
        float ex = mx + dx * seg, ey = my + dy * seg;
        float th = 24f + 4f * Mathf.sin(Time.time / 40f + j * 1.7f);
        for(int s = 1; s >= -1; s -= 2){
            Tmp.v4.set(-dx, -dy).rotate(th * s).scl(seg);
            float hx = ex + Tmp.v4.x, hy = ey + Tmp.v4.y;
            // which side of mount -> hand the elbow lies on: the one arm() bends to (n = fore turned left)
            float fx = hx - mx, fy = hy - my;
            if(-fy * (ex - mx) + fx * (ey - my) > 0f || s == -1){
                return out.set(hx, hy).rotate(armsRot).add(armsCx, armsCy);
            }
        }
        return out;
    }

    /** Whether corner j has an arm on the building being drawn (the maker: one arm in a unit factory and an additive
     * reconstructor, two in a multiplicative - back left and front right -, three in an exponential, four in a
     * tetrative; plan()). */
    // the arms come up out of a hatch in their corner when the work starts and go back down when it ends (the maker:
    // "when a unit comes in, the arms are there and then they are not - it looks a bit odd; make them an appearing
    // animation"): about 36 ticks each way, the jobs held until they are nearly out
    static final float outTime = 36f, jobOut = 0.9f;
    static final class Out{
        Building build;
        /** 0 in, 1 out */
        float out;
        int mask, worked;
        float seg, base, rot;
    }
    static final IntMap<Out> outs = new IntMap<>();
    /** how far out the arms being drawn are; how big the one being drawn has grown (arm) */
    static float armsOut = 1f, armGrow = 1f;

    static boolean armed(int j){
        return (armMask & (1 << j)) != 0;
    }

    /** The armed corner nearest corner h (h itself if it has one): by their mounts, the one on the same side (left,
     * right) first on a tie. */
    static int nearestArmed(int h){
        return nearestArmed(armMask, h);
    }

    /** The same for the corners in mask (bit j: corner j) - a layout worked out before its arms are begun. */
    static int nearestArmed(int mask, int h){
        if((mask & (1 << h)) != 0) return h;
        int best = -1;
        float bd = Float.MAX_VALUE;
        for(int j = 0; j < 4; j++){
            if((mask & (1 << j)) == 0) continue;
            int x = j ^ h;
            float d = (x == 3 ? 2.83f : 2f) + ((x & 1) != 0 ? 0.01f : 0f);
            if(d < bd){
                bd = d;
                best = j;
            }
        }
        return best < 0 ? 0 : best;
    }

    /** Whether arm j gets to (x, y) (a torch: its nozzle's tip). */
    static boolean reaches(int j, float x, float y, int tool){
        return mountOf(j, Tmp.v4).dst(x, y) <= armSeg * 2f * 0.98f + (tool == 1 ? 1.8f : 0f);
    }

    static final int[] order4 = new int[4];
    static final float[] orderD = new float[4];

    /** A torch job with its own glow, by the arm in corner j (or the next nearest that is free and reaches): lit once
     * the torch is there. */
    static boolean torchFor(int j, float x, float y, float glow){
        if(!jobFor(j, x, y, 1f, 1)) return false;
        jobGlow[lastJob] = glow;
        return true;
    }

    /** A carried piece k that got no arm (got false) before any arm took it waits for one: its clock is held at the
     * start, so it does not move by itself. With one arm (a unit factory, an additive) the second weapon of a mirrored
     * pair used to slide in with nothing holding it; now it waits until the arm is done with the first. Once an arm
     * has taken it, it goes on even if it loses the arm for a frame. True if it is waiting. */
    static boolean holdForArm(State st, int k, boolean got){
        if(got){
            st.held[k] = true;
            return false;
        }
        if(st.held[k]) return false;
        st.since[k] = Time.time;
        return true;
    }

    /** Give the arm in the corner by (ux, uy) (signs, the unit's frame) a job: its hand to (x, y), out of 0..1 of
     * the way there from rest. If that corner has no arm, the armed one nearest it - by the corner, not where the
     * piece is this frame, so a carried piece keeps one gripper and a mirrored pair gets one each (two arms or
     * more). False if none is free. */
    static boolean job(float ux, float uy, float x, float y, float out, int tool){
        return jobFor(nearestArmed((ux >= 0f ? 1 : 0) + (uy >= 0f ? 2 : 0)), x, y, out, tool);
    }

    /** A job for the arm in corner pref; if it is busy (or, with a torch, does not reach), the other armed ones, the
     * nearest to the spot first. Never an unarmed corner. */
    static boolean jobFor(int pref, float x, float y, float out, int tool){
        // (no jobs until the arms are out of their hatches: a piece to carry waits for them - holdForArm -, a
        // reconstructor's panels go on by its own clock without an arm on them)
        if(armsOut < jobOut) return false;
        int n = 0;
        if(pref >= 0 && pref < 4 && armed(pref)){
            order4[n] = pref;
            orderD[n++] = -1f;
        }
        for(int j = 0; j < 4; j++){
            if(j == pref || !armed(j)) continue;
            float d = mountOf(j, Tmp.v4).dst(x, y);
            int c = n;
            while(c > 0 && orderD[c - 1] > d){
                order4[c] = order4[c - 1];
                orderD[c] = orderD[c - 1];
                c--;
            }
            order4[c] = j;
            orderD[c] = d;
            n++;
        }
        for(int i = 0; i < n; i++){
            int o = order4[i];
            if(busy[o]) continue;
            // (a torch only from a corner that reaches the spot)
            if(tool == 1 && !reaches(o, x, y, tool)) continue;
            restOf(o, Tmp.v3);
            float e = Interp.smooth.apply(Mathf.clamp(out));
            jobX[o] = Mathf.lerp(Tmp.v3.x, x, e);
            jobY[o] = Mathf.lerp(Tmp.v3.y, y, e);
            jobTool[o] = tool;
            busy[o] = true;
            lastJob = o;
            return true;
        }
        return false;
    }

    /** Where each building's four hands are now (x, y per arm): they go after their targets at a capped speed, so a
     * new job or a hop never makes an arm snap across (the maker: "the joints sometimes snap over in one go"). */
    static final arc.struct.ObjectMap<Building, float[]> hands = new arc.struct.ObjectMap<>();
    static float armSide;

    static final Vec2 idleV = new Vec2(), idleM = new Vec2(), idleP = new Vec2();

    /** An idle arm's weld (the maker: "when the four arms have nothing to do, weld the unit anywhere"): a spot on a
     * piece that is on and set, within its reach, hopping on every so often, now and then a rest. Its torch's glow,
     * or < 0 for none (rest). */
    static float idleWeld(int j, Vec2 out){
        // (a reconstructor before its print: the old body, where it is not cut off - ReconAssembly sets idleOld)
        var old = idleOld;
        State st = old != null ? old.old : armsSt;
        if(st == null || armsOf == null || st.pieces.isEmpty() || armsWork < 0.05f || armsOut < jobOut) return -1f;
        float period = weldSpot * 1.3f;
        float t = Time.time + (armsOf.id * 53f) % (period * 64f) + j * period * 0.27f;
        int spot = (int)(t / period);
        float ph = t - spot * period;
        long sd = armsOf.id * 7919L + j * 613L + spot * 31L;
        // a rest now and then, each arm its own
        if(Mathf.randomSeed(sd + 5L) < 0.3f) return -1f;
        mountOf(j, idleM);
        float reach = armSeg * 2f * 0.95f;
        for(int tries = 0; tries < 8; tries++){
            long ts = sd + tries * 101L;
            int k = Math.min((int)(Mathf.randomSeed(ts) * st.pieces.size), st.pieces.size - 1);
            Piece p = st.pieces.get(k);
            if(p.kind >= 4 || p.region == null) continue;
            if(old != null){
                // (its feet and body only: the weapons come off on their own turns)
                if(p.kind > 1) continue;
            }else{
                boolean on = st.at[k] > 1.5f ? armsScan : st.in[k];
                if(!on || st.since[k] + (p.kind == 2 ? slideTime : dropTime) + seatTime > Time.time) continue;
            }
            float hw = p.region.width * Draw.scl * 0.3f, hh = p.region.height * Draw.scl * 0.3f;
            float ux = p.x + Mathf.randomSeedRange(ts + 1L, hw), uy = p.y + Mathf.randomSeedRange(ts + 2L, hh);
            if(old != null && old.strippedAt(ux, uy, idleOldP)) continue;
            idleP.set(ux, uy).rotate(armsRot).add(armsCx, armsCy);
            if(idleP.dst(idleM) > reach) continue;
            out.set(idleP);
            return armsWork * Mathf.clamp((ph - weldMove) / 4f) * Mathf.clamp((period - ph) / 6f);
        }
        return -1f;
    }

    static void drawArms(){
        if(armsOf == null) return;
        float seg = armSeg;
        float[] hs = hands.get(armsOf);
        boolean fresh = hs == null;
        if(fresh){
            if(hands.size > 64){
                var it = hands.keys();
                Seq<Building> dead = new Seq<>();
                while(it.hasNext()){
                    Building k = it.next();
                    if(!k.isValid()) dead.add(k);
                }
                for(Building k : dead) hands.remove(k);
                if(hands.size > 64) hands.clear();
            }
            hands.put(armsOf, hs = new float[9]);
        }
        // (hs[8]: the corners that had arms last frame. One arm's corner is picked per unit (plan), so another unit can
        // put it in a corner whose hand was never set - it starts folded at rest there, not from the world's 0,0)
        int had = (int)hs[8];
        hs[8] = armMask;
        float max = Math.max(0.35f, seg * 0.045f) * Time.delta;
        // coming up out of the hatch or going back down (armsOut < 1): the hatch opens, the arm rises folded and
        // unfolds to its rest; going down, back to rest first, then folds and sinks, and the hatch shuts
        float o = armsOut, open = Mathf.clamp(o / 0.2f), up = Interp.smooth.apply(Mathf.clamp((o - 0.2f) / 0.65f));
        float sc = Mathf.clamp(Math.min(Math.max(seg, 2.5f), armBase) / 9f, 1f, 1.4f);
        for(int j = 0; j < 4; j++){
            if(!armed(j)) continue;
            mountOf(j, Tmp.v3);
            float mx = Tmp.v3.x, my = Tmp.v3.y, tx, ty;
            int tool = 0;
            float glow = 0f;
            if(busy[j]){
                tx = jobX[j];
                ty = jobY[j];
                tool = jobTool[j];
            }else if((glow = idleWeld(j, idleV)) >= 0f){
                // nothing to carry or weld: it welds the unit somewhere (in place of the game's line swept to and fro)
                tx = idleV.x;
                ty = idleV.y;
                tool = 1;
            }else{
                glow = 0f;
                restOf(j, Tmp.v3);
                tx = Tmp.v3.x;
                ty = Tmp.v3.y;
            }
            float wantX = tx, wantY = ty;
            if(fresh){
                hs[j * 2] = tx;
                hs[j * 2 + 1] = ty;
            }else{
                if((had & (1 << j)) == 0){
                    restOf(j, Tmp.v3);
                    hs[j * 2] = Tmp.v3.x;
                    hs[j * 2 + 1] = Tmp.v3.y;
                }
                // (a gripper carrying a piece keeps up with it: four times as quick)
                // (a gripper carrying a piece keeps up with it; a torch going round a panel with its seam)
                float cap = busy[j] && tool == 0 ? max * 16f : busy[j] && jobGlow[j] >= 0f ? max * 3f : o < 1f ? max * 3f : max;
                float dx = tx - hs[j * 2], dy = ty - hs[j * 2 + 1], dl = Mathf.len(dx, dy);
                if(dl > cap){
                    dx *= cap / dl;
                    dy *= cap / dl;
                }
                hs[j * 2] += dx;
                hs[j * 2 + 1] += dy;
                tx = hs[j * 2];
                ty = hs[j * 2 + 1];
            }
            // the welding torch's glow goes where the torch has got to (an idle one's only once it is there)
            if(tool == 1 && busy[j] && jobGlow[j] >= 0f){
                idleX[j] = tx;
                idleY[j] = ty;
                idleGlow[j] = jobGlow[j] * Mathf.clamp(1f - (Mathf.dst(tx, ty, wantX, wantY) - 0.6f) / 2f) * armsWork;
            }else if(tool == 1 && busy[j] && fxOn){
                fxX = tx;
                fxY = ty;
                // (lit only once the torch is there, and as the factory works)
                fxArrive = Mathf.clamp(1f - (Mathf.dst(tx, ty, wantX, wantY) - 0.6f) / 2f) * armsWork;
                fxGlow *= fxArrive;
            }else if(tool == 1 && !busy[j]){
                idleX[j] = tx;
                idleY[j] = ty;
                idleGlow[j] = Mathf.dst(tx, ty, wantX, wantY) < 0.6f ? glow : 0f;
            }
            // every arm bends the same way round, always: a pinwheel, one elbow to each wall (mirrored pairs put both
            // elbows of a side together at the wall - the maker: "doesn't it look a bit odd"); the side never flips
            if(o < 1f){
                hatch(mx, my, j, o, open, up, sc);
                if(up < 0.999f){
                    // (folded down to the mount and turned in toward its wall, opening out as it rises)
                    Tmp.v3.set(tx - mx, ty - my).rotate((1f - up) * 80f * (j == 0 || j == 3 ? 1f : -1f)).scl(up).add(mx, my);
                    tx = Tmp.v3.x;
                    ty = Tmp.v3.y;
                }
                if(up < 0.04f) continue;
            }
            armSide = 1f;
            armGrow = o < 1f ? up : 1f;
            arm(mx, my, tx, ty, 1f, armsRot, armsCx, armsCy, seg, tool);
            armGrow = 1f;
            armSide = 0f;
        }
        Draw.color();
    }

    /** Arm j's hatch at its mount while it comes up or goes down (o: how far out, open: the hatch's doors, up: the arm
     * risen): a dark opening ringed in the floor, its two doors sliding back under the rim; the arm's shadow in it as
     * it rises. Faded out under the mount once the arm stands, and in as it starts (so nothing pops). */
    static void hatch(float mx, float my, int j, float o, float open, float up, float sc){
        float a = Mathf.clamp(o * 12f) * (1f - Mathf.clamp((up - 0.6f) / 0.4f));
        if(a <= 0.01f) return;
        // (a hole in the bay's floor: under the unit in the bay - the game draws it at blockOver, our pieces just over
        // that - not painted over it, but over the building itself; the arm coming out of it is still drawn over all)
        float z = Draw.z();
        Draw.z(Layer.blockOver - 0.01f);
        float r = 2.4f * sc, rot = armsRot + (j == 0 || j == 3 ? 45f : -45f);
        // the opening
        Draw.color(0.05f, 0.05f, 0.07f, a);
        Fill.poly(mx, my, 8, r, armsRot + 22.5f);
        // the arm's shadow down in it as it comes up
        if(up > 0f && up < 1f){
            Draw.color(0f, 0f, 0f, 0.35f * a * Mathf.slope(up));
            Fill.circle(mx + 0.8f * up, my - 0.8f * up, r * 1.2f * up);
        }
        // the doors: one each side, sliding back under the rim as the hatch opens
        float dw = r * (1f - open);
        if(dw > 0.05f){
            Draw.color(tmp.set(armDark).lerp(armLight, 0.45f).a(a));
            for(int s = -1; s <= 1; s += 2){
                Tmp.v3.trns(rot, s * (r - dw / 2f)).add(mx, my);
                Fill.rect(Tmp.v3.x, Tmp.v3.y, dw, r * 1.7f, rot);
            }
            // (the seam between them, shut)
            if(open < 0.02f){
                Lines.stroke(0.35f * sc, tmp.set(armDark).a(a));
                Tmp.v3.trns(rot + 90f, r * 0.85f);
                Lines.line(mx - Tmp.v3.x, my - Tmp.v3.y, mx + Tmp.v3.x, my + Tmp.v3.y);
            }
        }
        // the rim
        Lines.stroke(0.55f * sc, tmp.set(armDark).a(a));
        Lines.poly(mx, my, 8, r, armsRot + 22.5f);
        Draw.color();
        Draw.z(z);
    }

    /** Draws, after both sites, the arms of buildings whose work has ended going back down into their hatches (their
     * site no longer drawn); a building still at work but left out (out of view, in the fog) keeps its arms as they
     * are. Gone ones, and ones whose arms are all the way in, are dropped. */
    private static void drawRetracting(){
        if(outs.size == 0) return;
        // (switched to the printer: the arms gone at once rather than folding away over a bar)
        if(!arms() || Vars.state.isMenu() && !MenuWorld.showing()){
            outs.clear();
            return;
        }
        float z = Draw.z();
        boolean drew = false;
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f + 64f, hh = Core.camera.height / 2f + 64f;
        var it = outs.values();
        while(it.hasNext){
            Out o = it.next();
            if(o.worked == frame) continue;
            Building b = o.build;
            if(b == null || !b.isValid()){
                it.remove();
                continue;
            }
            if(working(b)) continue;
            o.out -= Time.delta / outTime;
            if(o.out <= 0f){
                it.remove();
                continue;
            }
            if(Math.abs(b.x - cx) > hw || Math.abs(b.y - cy) > hh) continue;
            if(b.inFogTo(Vars.player.team()) && !b.wasVisible) continue;
            // (as armsBegin sets them, from what the arms were last at work: no unit, no jobs, no torches)
            shift = Core.settings.getInt("mshaders-test-assemblyshift", 0);
            armMask = o.mask;
            armSeg = o.seg;
            armBase = o.base;
            armsSt = null;
            idleOld = null;
            armsScan = false;
            armsOf = b;
            armsWork = 0f;
            armsRot = o.rot;
            armsCx = b.x + shift;
            armsCy = b.y;
            armsOut = o.out;
            fxOn = false;
            java.util.Arrays.fill(busy, false);
            java.util.Arrays.fill(jobGlow, -1f);
            Draw.z(Layer.blockOver + 0.05f);
            drawArms();
            weldFx();
            drew = true;
        }
        armsOut = 1f;
        if(drew){
            Draw.reset();
            Draw.z(z);
        }
    }

    /** Whether b is at what its site is drawn for (as the two draws pick them, leaving out the view and the fog). */
    static boolean working(Building b){
        if(b instanceof UnitFactory.UnitFactoryBuild fb) return fb.currentPlan >= 0 && fb.currentPlan < ((UnitFactory)fb.block).plans.size;
        if(b instanceof Reconstructor.ReconstructorBuild rb){
            return rb.payload != null && rb.constructing() && rb.hasArrived() && rb.upgrade(rb.payload.unit.type) != null;
        }
        return false;
    }

    /** Draw part region r at (x, y) as the game draws it on a unit facing rot + 90 (mirrored when flipped; a mech's leg pair). */
    static void rect(TextureRegion r, float x, float y, float rot, Piece p, float scale){
        float wd = r.width * Draw.scl * scale * (p.flip ? -1f : 1f), ht = r.height * Draw.scl * scale;
        unitRect(r, x, y, wd, ht, rot);
    }

    /** Draw.rect, and its unit's normal map noted for the picture of the surfaces (the maker: "while it is made no
     * normal map is on, it went bald"). */
    static void unitRect(TextureRegion r, float x, float y, float wd, float ht, float rot){
        Draw.rect(r, x, y, wd, ht, rot);
        if(Surfaces.live != null) Surfaces.live.unitPiece(r, 0f, 0f, 1f, 1f, x, y, wd, ht, rot);
    }

    static final Vec2 elbow = new Vec2(), hand = new Vec2(), fore = new Vec2();

    /** A two-part arm of fixed lengths (seg each, so it bends rather than stretches) from its mount at (bx, by) to
     * (tx, ty); out 0..1 draws the hand back to the mount (folding at the elbow). The elbow bows out away from the
     * unit (centre cx, cy; the nose side if level). tool 0: a gripper, 1: a welding torch whose nozzle tip is at the
     * target. */
    /** The arm out of ArmParts: the wall mount, the upper arm with its ram, the forearm, the joints over them, and the
     * tool - drawn back to front as the parts overlap. */
    static void armParts(float bx, float by, float tx, float ty, int tool, float sc){
        ArmParts.scale = sc;
        Draw.color();
        float ua = Mathf.angle(elbow.x - bx, elbow.y - by), fa = Mathf.angle(hand.x - elbow.x, hand.y - elbow.y);
        float px = Draw.scl * sc;
        ArmParts.Part up = ArmParts.beam(Math.round(Mathf.dst(bx, by, elbow.x, elbow.y) / px), true);
        ArmParts.Part lo = ArmParts.beam(Math.round(Mathf.dst(elbow.x, elbow.y, hand.x, hand.y) / px), false);
        // as the game draws a unit: every part's outline first, then the parts over them
        for(int pass = 0; pass < 2; pass++){
            ArmParts.lines = pass == 0;
            armPass(bx, by, tx, ty, tool, sc, ua, fa, up, lo);
        }
        ArmParts.lines = false;
        Draw.color();
    }

    static void armPass(float bx, float by, float tx, float ty, int tool, float sc, float ua, float fa, ArmParts.Part up, ArmParts.Part lo){
        ArmParts.at(ArmParts.mount, bx, by, ua);
        // the ram: from the mount, alongside the upper arm on its outer side, to two thirds along it
        Tmp.v3.trns(ua + (armSide < 0f ? -90f : 90f), 1.1f * sc);
        ArmParts.span(ArmParts.rod, bx + Tmp.v3.x, by + Tmp.v3.y, Mathf.lerp(bx, elbow.x, 0.68f) + Tmp.v3.x, Mathf.lerp(by, elbow.y, 0.68f) + Tmp.v3.y);
        ArmParts.span(up, bx, by, elbow.x, elbow.y);
        ArmParts.span(lo, elbow.x, elbow.y, hand.x, hand.y);
        // (the shoulder pin small, so the mount's socket ring and bolts show round it)
        ArmParts.at(ArmParts.wrist, bx, by, 0f);
        ArmParts.at(ArmParts.joint, elbow.x, elbow.y, 0f);
        if(tool == 1){
            // the torch on to the target: its tip at it
            float ta = Mathf.angle(tx - hand.x, ty - hand.y), tl = ArmParts.nozzle.w * Draw.scl * sc;
            Tmp.v3.trns(ta, tl / 2f);
            ArmParts.at(ArmParts.nozzle, tx - Tmp.v3.x, ty - Tmp.v3.y, ta);
        }else{
            // the gripper: two fingers out either side of the hand
            for(int s = -1; s <= 1; s += 2){
                Tmp.v3.trns(fa + 90f * s, 0.8f * sc).add(Tmp.v4.trns(fa, 0.9f * sc));
                ArmParts.at(ArmParts.finger, hand.x + Tmp.v3.x, hand.y + Tmp.v3.y, fa + 12f * s);
            }
        }
        // the wrist
        ArmParts.at(ArmParts.wrist, hand.x, hand.y, 0f);
    }

    static void arm(float bx, float by, float tx, float ty, float out, float rot, float cx, float cy, float seg, int tool){
        // (armGrow: rising out of its hatch, the arm and its parts grown from nothing)
        seg = Math.max(seg, 2.5f) * armGrow;
        float nozzle = tool == 1 ? 1.8f : 0f;
        fore.set(tx - bx, ty - by);
        float full = fore.len();
        if(full < 0.01f) return;
        fore.scl(1f / full);
        // the hand: short of the target by the nozzle, drawn back by out, never past the arm's reach
        float d = Math.min(Math.max(full - nozzle, 0f) * out, seg * 2f * 0.98f);
        if(d < 0.3f) d = 0.3f;
        hand.set(fore).scl(d).add(bx, by);
        float bend = Mathf.sqrt(Math.max(seg * seg - d * d / 4f, 0f));
        float nx = -fore.y, ny = fore.x;
        float mx = (bx + hand.x) / 2f, my = (by + hand.y) / 2f;
        Vec2 nose = Tmp.v1.set(0f, 1f).rotate(rot);
        float away = nx * (mx - cx) + ny * (my - cy), lean = nx * nose.x + ny * nose.y;
        if(armSide != 0f ? armSide < 0f : Math.abs(away) > 0.5f ? away < 0f : lean < 0f){ nx = -nx; ny = -ny; }
        elbow.set(mx + nx * bend, my + ny * bend);
        if(Surfaces.live != null && armGrow > 0.05f){
            // (no normal map of the unit under it: wiped from the picture of the surfaces, Scene.shapePass)
            float wd = 3.4f * Mathf.clamp(Math.min(seg / Math.max(armGrow, 0.001f), armBase) / 9f, 1f, 1.4f) * armGrow;
            Surfaces.live.armStroke(bx, by, elbow.x, elbow.y, wd);
            Surfaces.live.armStroke(elbow.x, elbow.y, hand.x, hand.y, wd);
            if(nozzle > 0f) Surfaces.live.armStroke(hand.x, hand.y, tx, ty, wd * 0.6f);
        }
        if(ArmParts.ready()){
            // (the parts as big as for today's length: an arm made longer to reach is not made heavier too)
            // (mirrored as a whole when it stands on the right and reaches in to the left)
            ArmParts.armFlip = cx < bx - 0.01f ? -1f : 1f;
            armParts(bx, by, tx, ty, tool, Mathf.clamp(Math.min(seg / armGrow, armBase) / 9f, 1f, 1.4f) * armGrow);
            ArmParts.armFlip = 0f;
            return;
        }
        // (plain lines if the parts could not be painted) the mount
        Draw.color(armDark);
        Fill.circle(bx, by, 1.9f);
        Draw.color(armLight);
        Fill.circle(bx, by, 1.1f);
        // upper arm, forearm: dark body, lighter spine
        Lines.stroke(2.4f, armDark);
        Lines.line(bx, by, elbow.x, elbow.y);
        Lines.stroke(1.9f, armDark);
        Lines.line(elbow.x, elbow.y, hand.x, hand.y);
        Lines.stroke(1.1f, armLight);
        Lines.line(bx, by, elbow.x, elbow.y);
        Lines.stroke(0.8f, armLight);
        Lines.line(elbow.x, elbow.y, hand.x, hand.y);
        Draw.color(armDark);
        Fill.circle(bx, by, 0.55f);
        Fill.circle(elbow.x, elbow.y, 1.45f);
        Draw.color(armLight);
        Fill.circle(elbow.x, elbow.y, 0.7f);
        // the forearm's way on, for the tool
        float fx = hand.x - elbow.x, fy = hand.y - elbow.y, fl = Mathf.len(fx, fy);
        if(fl > 0.01f){ fx /= fl; fy /= fl; }
        if(tool == 1){
            // the torch: a nozzle on to the target
            Lines.stroke(1.3f, armDark);
            Lines.line(hand.x, hand.y, tx, ty);
            Lines.stroke(0.5f, Pal.accent);
            Lines.line(hand.x + (tx - hand.x) * 0.55f, hand.y + (ty - hand.y) * 0.55f, tx, ty);
        }else{
            // the gripper: two fingers either side
            float px = -fy, py = fx;
            Lines.stroke(0.7f, armDark);
            for(int s = -1; s <= 1; s += 2){
                float ox = hand.x + px * 0.9f * s, oy = hand.y + py * 0.9f * s;
                Lines.line(ox, oy, ox + fx * 1.3f, oy + fy * 1.3f);
            }
        }
        Draw.color(armDark);
        Fill.circle(hand.x, hand.y, 1.0f);
        Draw.color(Pal.accent);
        Fill.circle(hand.x, hand.y, 0.5f);
        Draw.color();
    }

    /** A few short sparks off a seating piece. */
    static void sparks(State st, int k, float x, float y, float q, float reach, Color col){
        Draw.blend(Blending.additive);
        Lines.stroke(0.6f);
        for(int s = 0; s < 6; s++){
            float ang = Mathf.randomSeed(st.build.id * 131L + k * 17L + s, 360f);
            float sp = Mathf.randomSeed(st.build.id * 71L + k * 29L + s, 0.5f, 1f);
            float d = reach * (0.5f + sp * Interp.pow2Out.apply(q));
            Draw.color(col, Color.white, 0.4f * (1f - q));
            Draw.alpha(1f - q);
            v.trns(ang, d).add(x, y);
            Lines.lineAngle(v.x, v.y, ang, 1.4f * (1f - q));
        }
        Draw.blend(Blending.normal);
        Draw.color();
    }
}
