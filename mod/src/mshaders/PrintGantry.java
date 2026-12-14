package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.world.blocks.units.*;

/**
 * Units printed by a gantry bar (ShaderMod.unitsLook 1, the default). The robot arms (FactoryAssembly, ReconAssembly)
 * were "cool but don't fit the game - more of an assembly and less of a sci-fi fabricator"; the maker: "like a printer:
 * a long bar passes over and makes it". A bar as wide as the bay, riding on two rails at the block's edges, travels
 * from the unit's tail to its nose over the build; its head races to and fro along it, a hot spot where it lays the
 * metal down. Under the bar the new unit, whole - body, weapons, cell, a spider's legs folded - printed with the hot
 * band cooling (the same print as ReconAssembly's, PrintJob); above it the game's blueprint in a factory, in a
 * reconstructor the old unit still there, cut off at the bar, so it reads as the old one reprinted into the new.
 * Nothing carried, stripped or welded. Client-side drawing only, worked out from the progress each frame.
 */
public class PrintGantry{
    /** the bar slides in from the bay's tail edge by p0, prints from the unit's tail to its nose until p1, then goes on
     * to the nose edge and parks there, its head still and its glow cooling, until the game hands the unit out */
    static final float p0 = 0.03f, p1 = 0.95f, parkBy = 0.03f;
    /** the rails this far inside the block's edge (world units): under the factory's top frame */
    static final float inset = 2.5f;
    /** the head's raster speed (world units a tick) and shortest stroke (ticks): fast, a printer's head */
    static final float headSpeed = 1.5f, headMin = 14f;
    static final float BIG = 1e5f;
    /** the bar's depth (world units), its lower edge on the print line */
    static final float barH = 2.2f;
    static final int ROWS = 48;
    /** over the print (zPrint) and the old unit (zParts), under the factory's top (blockOver + 0.1) */
    static final float zBar = Layer.blockOver + 0.07f;
    static final Color barDark = new Color(0.22f, 0.22f, 0.26f, 1f), barDarker = new Color(0.13f, 0.13f, 0.16f, 1f), railCol = new Color(0.16f, 0.16f, 0.19f, 0.8f);
    static final Color tmp = new Color(), strip = new Color();
    static final Vec2 v = new Vec2(), u = new Vec2();

    /** What a unit type has drawn, all of it (feet, body, weapons, cell, outlines, a spider's folded legs - Swap.profile
     * counts only the feet and body): its lowest and highest point and its span per row (NaN: nothing), in its own
     * frame; worked out once a type (again once the sprites' pixels are read: pending) */
    static class Extent{
        final float[] rowL = new float[ROWS], rowR = new float[ROWS];
        float yLo, yHi, reach, widest;
        boolean pending;

        int bin(float y){
            return Mathf.clamp((int)((y + reach) / (2f * reach) * ROWS), 0, ROWS - 1);
        }

        void mark(float x, float y){
            int k = bin(y);
            if(Float.isNaN(rowL[k]) || x < rowL[k]) rowL[k] = x;
            if(Float.isNaN(rowR[k]) || x > rowR[k]) rowR[k] = x;
            yLo = Math.min(yLo, y);
            yHi = Math.max(yHi, y);
        }
    }

    static final ObjectMap<UnitType, Extent> extents = new ObjectMap<>();

    /** A reconstructor's reprint: the old unit's parts and the new one's (their draw order; the new spider's legs). */
    static class Reprint{
        final Building build;
        final UnitType from, to;
        final FactoryAssembly.State old, nu;
        int seen;

        Reprint(Building b, UnitType from, UnitType to, float p){
            build = b;
            this.from = from;
            this.to = to;
            old = new FactoryAssembly.State(b, from, p, null);
            nu = new FactoryAssembly.State(b, to, p, null);
        }
    }

    static final IntMap<Reprint> reprints = new IntMap<>();

    /** The prints queued this frame (one per site: the sorted batch plays them back later in the frame), reused. */
    static final Seq<ReconAssembly.PrintJob> jobs = new Seq<>();
    static int jobsUsed;
    static long jobsFrame = -1;

    static ReconAssembly.PrintJob job(){
        long f = Core.graphics.getFrameId();
        if(f != jobsFrame){
            jobsFrame = f;
            jobsUsed = 0;
        }
        if(jobsUsed == jobs.size) jobs.add(new ReconAssembly.PrintJob());
        var j = jobs.get(jobsUsed++);
        j.n = 0;
        j.tintNext = -1;
        return j;
    }

    static Extent extent(UnitType type){
        Extent e = extents.get(type);
        if(e == null){
            e = new Extent();
            measure(e, type);
            extents.put(type, e);
        }else if(e.pending && !SpriteMasks.failed){
            // (laid by the sprites' boxes so far: again by their pixels, once read - no new arrays)
            measure(e, type);
        }
        return e;
    }

    static void measure(Extent e, UnitType type){
        var pieces = FactoryAssembly.recipe(type);
        float reach = 1f;
        for(var pc : pieces){
            if(pc.kind <= 3 && pc.region != null){
                reach = Math.max(reach, Math.abs(pc.y) + pc.region.height * Draw.scl / 2f);
                if(pc.outline != null) reach = Math.max(reach, Math.abs(pc.y) + pc.outline.height * Draw.scl / 2f);
            }else if(pc.kind == 4){
                for(int i = 1; i < pc.hip.length; i += 2){
                    reach = Math.max(reach, Math.max(Math.abs(pc.hip[i]), Math.max(Math.abs(pc.foldKnee[i]), Math.abs(pc.foldFoot[i]))) + 2f);
                }
            }
        }
        e.reach = reach + 1f;
        java.util.Arrays.fill(e.rowL, Float.NaN);
        java.util.Arrays.fill(e.rowR, Float.NaN);
        e.yLo = Float.MAX_VALUE;
        e.yHi = -Float.MAX_VALUE;
        e.pending = false;
        for(var pc : pieces){
            if(pc.kind <= 3){
                markRegion(e, pc.region, pc.x, pc.y, pc.flip);
                markRegion(e, pc.outline, pc.x, pc.y, pc.flip);
            }else if(pc.kind == 4){
                // the spider's legs, folded as they are printed: hips, knees and feet (a leg's own width round them)
                float lw = type.legRegion.height * Draw.scl / 2f;
                for(int i = 0; i < pc.hip.length; i += 2){
                    markLeg(e, pc.hip[i], pc.hip[i + 1], lw);
                    markLeg(e, pc.foldKnee[i], pc.foldKnee[i + 1], lw);
                    markLeg(e, pc.foldFoot[i], pc.foldFoot[i + 1], lw);
                }
                if(FactoryAssembly.found(type.baseRegion)) markRegion(e, type.baseRegion, 0f, 0f, false);
            }
        }
        // (nothing drawn: the bar runs over a small middle, unseen)
        if(e.yLo > e.yHi){
            e.yLo = -1f;
            e.yHi = 1f;
        }
        e.widest = 0f;
        for(int k = 0; k < ROWS; k++) if(!Float.isNaN(e.rowL[k])) e.widest = Math.max(e.widest, e.rowR[k] - e.rowL[k]);
    }

    static void markLeg(Extent e, float x, float y, float r){
        e.mark(x - r, y - r);
        e.mark(x + r, y + r);
    }

    /** Region r with its middle at (cx, cy) (the unit's frame): its drawn pixels, or its box until they are read. */
    static void markRegion(Extent e, TextureRegion r, float cx, float cy, boolean flip){
        if(r == null || !r.found() || r.height <= 0) return;
        float wd = r.width * Draw.scl, ht = r.height * Draw.scl, left = cx - wd / 2f, top = cy + ht / 2f;
        var m = SpriteMasks.of(r);
        if(m == null){
            if(!SpriteMasks.failed) e.pending = true;
            for(float y = top - ht; y < top; y += Math.max(2f * e.reach / ROWS, 0.5f)){
                e.mark(left, y);
                e.mark(left + wd, y);
            }
            e.mark(left, top);
            e.mark(left + wd, top);
            return;
        }
        for(int j = 0; j < m.h; j++){
            float y = top - (j + 0.5f) / m.h * ht;
            for(int i = 0; i < m.w; i++){
                if(m.a[j * m.w + i] <= 0.3f) continue;
                float fx = (i + 0.5f) / m.w;
                e.mark(left + (flip ? 1f - fx : fx) * wd, y);
            }
        }
    }

    /** Where the bar is at progress p (the unit's frame): slid in from the bay's tail edge, over the unit lo..hi (a lip
     * past each end, as ReconAssembly's line), on to the nose edge. Linear over the print: the bar moves just as fast
     * as the build ("slowly"), and stops when it does. */
    static float barY(float lo, float hi, float half, float p){
        float a = lo - ReconAssembly.lip(), c = hi + ReconAssembly.lip();
        if(p < p0) return Mathf.lerp(Math.min(-half, a), a, Interp.smooth.apply(p / p0));
        if(p <= p1) return Mathf.lerp(a, c, (p - p0) / (p1 - p0));
        return Mathf.lerp(c, Math.max(half, c), Interp.smooth.apply(Mathf.clamp((p - p1) / parkBy)));
    }

    /** A unit factory's site (FactoryAssembly.draw, its state's pieces and draw order) at progress p. */
    static void factory(FactoryAssembly.State st, float p){
        Building b = st.build;
        FactoryAssembly.shift = Core.settings.getInt("mshaders-test-assemblyshift", 0);
        Extent e = extent(st.type);
        float half = b.block.size * Vars.tilesize / 2f - inset;
        float Y = barY(e.yLo, e.yHi, half, p);
        printNew(b, st, Y, st.rot);
        gantry(b, e, Y, st.rot, p);
    }

    /** A reconstructor's site (ReconAssembly.draw) upgrading from into to, at progress p. */
    static void recon(Reconstructor.ReconstructorBuild rb, UnitType from, UnitType to, float p, int frame){
        Reprint r = reprints.get(rb.id);
        if(r == null || r.build != rb || r.from != from || r.to != to){
            r = new Reprint(rb, from, to, p);
            reprints.put(rb.id, r);
        }
        r.seen = frame;
        FactoryAssembly.shift = Core.settings.getInt("mshaders-test-assemblyshift", 0);
        float rot = rb.payload.rotation() - 90f;
        r.old.rot = r.nu.rot = rot;
        Extent en = extent(to), eo = extent(from);
        float half = rb.block.size * Vars.tilesize / 2f - inset;
        // (one bar over both: it starts under whichever reaches further back, ends past whichever reaches further on -
        // a short old unit is gone before the bar reaches the new one's nose, which reads as reprinting)
        float Y = barY(Math.min(en.yLo, eo.yLo), Math.max(en.yHi, eo.yHi), half, p);
        printNew(rb, r.nu, Y, rot);
        printOld(rb, r.old, Y, rot);
        gantry(rb, en, Y, rot, p);
    }

    /** Drops the reconstructors not drawn this frame. */
    static void sweep(int frame){
        if(reprints.size == 0) return;
        var keys = reprints.keys();
        IntSeq gone = null;
        while(keys.hasNext){
            int key = keys.next();
            if(reprints.get(key).seen != frame){
                if(gone == null) gone = new IntSeq();
                gone.add(key);
            }
        }
        if(gone != null) for(int i = 0; i < gone.size; i++) reprints.remove(gone.get(i));
    }

    /** The new unit under the bar: every part (outlines too, in the game's order) printed as far up as the bar and its
     * lip, hot just under it, cooling (ReconAssembly.addSlice, which notes the normal maps: all of the printed bit
     * covered, the cooled part's own map); the cell in the team's colour; a spider's legs folded, cut at the bar
     * as the body is (FactoryAssembly.legCrop), warm until the bar is past them, and its base printed with the body. */
    static void printNew(Building b, FactoryAssembly.State st, float Y, float rot){
        float z = Draw.z();
        Draw.z(ReconAssembly.zPrint);
        Draw.color();
        var j = job();
        int team = b.team.color.rgba8888();
        // a spider's base: printed as the body is, cut at the bar and hot under it (switched on whole once the bar
        // passed its bottom, it stood out over the blueprint ahead of the print - a big sprite on arkyid, toxopid);
        // first in the print, so over the legs (zLegs) and under the body, as the game draws it
        if(spider(st) && FactoryAssembly.found(st.type.baseRegion)) ReconAssembly.addSlice(j, b, st.type.baseRegion, 0f, 0f, false, Y, rot);
        for(int e : st.draw){
            var pc = st.pieces.get(e / 2);
            // (the legs drawn below; the moment they unfold and a body-gun's glow: nothing to print)
            if(pc.kind >= 4) continue;
            boolean outline = e % 2 == 1;
            j.tintNext = pc.kind == 3 && !outline ? team : -1;
            ReconAssembly.addSlice(j, b, outline ? pc.outline : pc.region, pc.x, pc.y, pc.flip, Y, rot);
        }
        j.tintNext = -1;
        ReconAssembly.flushJob(j, b, rot, ReconAssembly.zPrint);
        for(int k = 0; k < st.pieces.size; k++){
            var pc = st.pieces.get(k);
            if(pc.kind != 4) continue;
            Draw.z(ReconAssembly.zLegs);
            FactoryAssembly.legLine = Y;
            FactoryAssembly.legCrop = true;
            FactoryAssembly.drawSpider(st, k, pc, rot, b.x + FactoryAssembly.shift, b.y, 1f, 1f, false);
            FactoryAssembly.legCrop = false;
            FactoryAssembly.legLine = Float.NaN;
        }
        Draw.color();
        Draw.z(z);
    }

    /** The old unit above the bar (a reconstructor): each part cut off at the bar's lip, where the new one's print
     * meets it (as ReconAssembly.drawStrip's seam); its cell still in the team's colour; a spider's legs folded and its base,
     * cut at the bar too (nothing old gone whole while most of it is still above the bar). */
    static void printOld(Building b, FactoryAssembly.State st, float Y, float rot){
        float z = Draw.z();
        float cut = Y + ReconAssembly.lip();
        for(int k = 0; k < st.pieces.size; k++){
            var pc = st.pieces.get(k);
            if(pc.kind != 4) continue;
            // (over the new print, under the old body)
            Draw.z(ReconAssembly.zParts - 0.002f);
            FactoryAssembly.legLine = cut;
            FactoryAssembly.legAbove = true;
            FactoryAssembly.legCrop = true;
            FactoryAssembly.drawSpider(st, k, pc, rot, b.x + FactoryAssembly.shift, b.y, 1f, 1f, false);
            FactoryAssembly.legCrop = false;
            FactoryAssembly.legAbove = false;
            FactoryAssembly.legLine = Float.NaN;
        }
        // the old base cut at the bar as the old body is (not gone whole once the bar reached its bottom), over the
        // old legs, under the old body
        if(spider(st) && FactoryAssembly.found(st.type.baseRegion)){
            Draw.z(ReconAssembly.zParts - 0.001f);
            ReconAssembly.cropRect(b, origin, st.type.baseRegion, -BIG, BIG, cut, BIG, 0f, 0f, rot);
        }
        Draw.z(ReconAssembly.zParts);
        for(int e : st.draw){
            var pc = st.pieces.get(e / 2);
            if(pc.kind >= 4) continue;
            boolean outline = e % 2 == 1;
            TextureRegion r = outline ? pc.outline : pc.region;
            if(r == null) continue;
            ReconAssembly.cropTint = pc.kind == 3 && !outline ? b.team.color : null;
            ReconAssembly.cropRect(b, pc, r, -BIG, BIG, cut, BIG, 0f, 0f, rot);
        }
        ReconAssembly.cropTint = null;
        Draw.color();
        Draw.z(z);
    }

    /** a piece at the unit's middle, unmirrored: the spider's base, as cropRect takes it */
    static final FactoryAssembly.Piece origin = new FactoryAssembly.Piece();

    /** Whether the unit has a spider's legs (its base drawn here, not by drawSpider - legCrop). */
    static boolean spider(FactoryAssembly.State st){
        for(int k = 0; k < st.pieces.size; k++) if(st.pieces.get(k).kind == 4) return true;
        return false;
    }

    static float ox, oy, orot;
    static TextureRegion white;

    /** A box w by h with its middle at (x, y) in the unit's frame (set by gantry), turned with it. */
    static void box(float x, float y, float w, float h){
        v.set(x, y).rotate(orot).add(ox, oy);
        Draw.rect(white, v.x, v.y, w, h, orot);
    }

    /** The head's place along the bar at time t: to and fro over a..c, eased at the ends. */
    static float headAt(float a, float c, float t, float period){
        float q = t / period;
        float tri = 1f - Math.abs(2f * (q - (float)Math.floor(q)) - 1f);
        return Mathf.lerp(a, c, Interp.smooth.apply(tri));
    }

    /** The gantry over the bay at the bar's height Y (the unit's frame): two rails along the sides, a carriage on each,
     * the bar between them (dark metal, a thin light strip in the team's colour and the build's green), a soft glow
     * under it, and the head rastering along the row of the unit at the bar - a hot spot, sparks and a light where it
     * lays the metal down. Everything stops with the block (its own clock, ub.time) and goes cold when it starves. */
    static void gantry(Building b, Extent e, float Y, float rot, float p){
        float half = b.block.size * Vars.tilesize / 2f - inset;
        // (the bar's lower edge on the print line, the bar above it - not centred on it: the hot band just under the
        // line, ReconAssembly.addSlice's 1 to 3.5 world units, showed only past the bar's lower half, for a small unit
        // not at all; the old unit's cut, Y + lip, falls under the bar's body, which reads right. Parked at the nose
        // edge, the bar's middle sits where it used to.)
        float yb = Mathf.clamp(Y, -half, half - barH / 2f), yc = yb + barH / 2f;
        // (a unit longer than the bay: its line goes on under the top's frame while the bar waits at the edge - the head
        // lays nothing there and its glow is out until the line is back under the bar; eased over a world unit, no pop)
        float onBar = 1f - Mathf.clamp(Math.abs(Y - yb));
        ox = b.x + FactoryAssembly.shift;
        oy = b.y;
        orot = rot;
        if(white == null || !white.found()) white = Core.atlas.white();
        float speed = 1f, time = Time.time;
        if(b instanceof UnitBlock.UnitBuild ub){
            speed = Mathf.clamp(ub.speedScl);
            time = ub.time;
        }
        // (past the unit's nose: the head stops, the glow cools)
        float fade = 1f - Mathf.clamp((p - p1) / (1f - p1));
        float z = Draw.z();
        Draw.z(zBar);
        // the rails, the full bay's length (mostly under the top's frame)
        Draw.color(railCol);
        box(-half, 0f, 1f, 2f * half);
        box(half, 0f, 1f, 2f * half);
        // the bar: dark metal, a darker lower edge, a thin light strip along it
        Draw.color(barDark);
        box(0f, yc, 2f * half, barH);
        Draw.color(barDarker);
        box(0f, yb + 0.15f, 2f * half, 0.3f);
        strip.set(b.team.color).lerp(Pal.accent, 0.5f);
        Draw.color(strip, 0.6f + 0.4f * speed);
        box(0f, yc + 0.25f, 2f * half - 3.5f, 0.5f);
        // the carriages on the rails, an accent tick on each
        for(int s = -1; s <= 1; s += 2){
            Draw.color(barDarker);
            box(s * half, yc, 3.2f, 4.2f);
            Draw.color(barDark);
            box(s * half, yc, 2.4f, 3.4f);
            Draw.color(Pal.accent);
            box(s * half, yc + 1.1f, 1.2f, 0.6f);
        }
        // the head's row: the unit's span at the bar (a little wider); none - before or past the unit - the whole bar,
        // nothing laid down
        int k = e.bin(Y - 0.25f);
        boolean laying = p <= p1 && onBar > 0.5f && Y >= e.yLo - 0.5f && Y <= e.yHi + 0.5f && !Float.isNaN(e.rowL[k]);
        float a = -half + 2.5f, c = half - 2.5f;
        if(laying){
            a = Mathf.clamp(e.rowL[k] - 1f, -half + 2f, half - 2f);
            c = Mathf.clamp(e.rowR[k] + 1f, a, half - 2f);
        }
        // (one stroke time for the whole print, from the widest row: the phase holds as the rows change)
        float period = Math.max(headMin, 2f * (Math.min(e.widest, 2f * half) + 2f) / headSpeed);
        float hx = Mathf.lerp(0f, headAt(a, c, time + b.id * 7f, period), fade);
        float glow = speed * fade * onBar;
        // the glow just under the bar, over what is laid down this row
        if(glow > 0.01f){
            Draw.blend(Blending.additive);
            Draw.color(Pal.accent, 0.15f * glow);
            box((a + c) / 2f, yb - 0.3f, c - a, 1.6f);
            Draw.color(Pal.accent, 0.35f * glow);
            box((a + c) / 2f, yb - 0.2f, c - a, 0.5f);
            Draw.blend();
        }
        // the head
        Draw.color(barDarker);
        box(hx, yc, 3.4f, 3.6f);
        Draw.color(barDark);
        box(hx, yc, 2.6f, 2.8f);
        Draw.color(tmp.set(Pal.accent).lerp(Color.white, 0.3f * glow), 0.5f + 0.5f * glow);
        box(hx, yc - 0.3f, 1.2f, 1.2f);
        if(laying && glow > 0.01f){
            // where it lays the metal down: a hot spot, flickering, and sparks falling off onto the print
            float yd = yb - 0.3f;
            TextureRegion soft = Core.atlas.find("circle-shadow");
            Draw.blend(Blending.additive);
            float flick = 0.8f + 0.2f * Mathf.absin(time + b.id, 1.7f, 1f);
            Draw.color(tmp.set(Pal.accent).lerp(Color.white, 0.45f), 0.8f * glow);
            v.set(hx, yd).rotate(rot).add(ox, oy);
            float wx = v.x, wy = v.y;
            if(soft.found()) Draw.rect(soft, wx, wy, 4f * flick, 4f * flick);
            Draw.color(Color.white, 0.7f * glow);
            Fill.square(wx, wy, 0.45f * flick, rot + 45f);
            // (stateless: each spark from its time bucket and the site, as the welding sparks are)
            float every = 4f, life = 12f;
            long now = (long)Math.floor(time / every);
            for(int i = 0; i < 4; i++){
                long sb = now - i;
                float age = time - sb * every;
                if(age < 0f || age > life) continue;
                long sd = b.id * 7919L + sb * 31L;
                float q = age / life;
                float sx = headAt(a, c, sb * every + b.id * 7f, period) + Mathf.randomSeedRange(sd, 1.6f) * q;
                float sy = yd - Mathf.randomSeed(sd + 1, 1f, 3f) * q;
                v.set(sx, sy).rotate(rot).add(ox, oy);
                Draw.color(tmp.set(Pal.accent).lerp(Color.white, 0.5f * (1f - q)), (1f - q) * glow);
                Fill.square(v.x, v.y, 0.5f * (1f - 0.5f * q), rot + 45f);
            }
            Draw.blend();
            Drawf.light(wx, wy, 10f, Pal.accent, 0.45f * glow * flick);
        }
        // the normal map: none of the unit's under the bar, its carriages and head (as under the arms; the factory's
        // top is laid back over it - Scene)
        if(Surfaces.live != null){
            v.set(-half, yc).rotate(rot).add(ox, oy);
            u.set(half, yc).rotate(rot).add(ox, oy);
            Surfaces.live.armStroke(v.x, v.y, u.x, u.y, 2.6f);
            for(int s = -1; s <= 1; s += 2){
                v.set(s * half, yc - 2.1f).rotate(rot).add(ox, oy);
                u.set(s * half, yc + 2.1f).rotate(rot).add(ox, oy);
                Surfaces.live.armStroke(v.x, v.y, u.x, u.y, 3.2f);
            }
            v.set(hx, yc - 1.8f).rotate(rot).add(ox, oy);
            u.set(hx, yc + 1.8f).rotate(rot).add(ox, oy);
            Surfaces.live.armStroke(v.x, v.y, u.x, u.y, 3.4f);
        }
        Draw.color();
        Draw.z(z);
    }
}
