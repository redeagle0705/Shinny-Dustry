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
import mindustry.type.*;
import mindustry.world.blocks.units.*;

/**
 * Units upgraded in a reconstructor by stripping, printing and welding (the maker: "instead of swapping in, pull it
 * out, it gets printed, and that gets welded"): the old cell goes dark, the arms take the old weapons off and carry
 * them out, the old body is stripped panel by panel (cut round, lifted out), the new one is printed tail to nose over
 * its blueprint by the arms (one to four, by the block), then welded panel by panel; the new weapons are carried in
 * (as in the factory, FactoryAssembly) and the new cell goes on last. A T4, T5 upgrade (exponential, tetrative) also
 * prints its new weapons: once the old body is all stripped, one at a time in the middle, each carried aside and set
 * down beside the unit, then fitted from there once the body is printed and welded.
 * An upgrade, not a teardown (the maker: stripping it all and printing it anew "reads as demolish then build, not
 * upgrade"): only what of the old body sticks out past the new one's outline is cut off and lifted out; where the two
 * overlap the old body stays and the print line turns it into the new one as it rises (new below the line, old above
 * it), and the cell stays in the whole time. A T4, T5 upgrade prints the new body's parts that stick out past the old
 * one (a few chunks) beside the unit, as its weapons, and carries them in and welds them on once the body is printed.
 * The old way (all stripped, then all printed) is still there for comparing: mshaders-test-oldswap.
 * The game's own picture of the old unit, fading over the whole upgrade (and its weld line), is hidden meanwhile: it would show parts already
 * taken off. Client-side drawing only, worked out from the reconstructor's progress each frame.
 */
public class ReconAssembly{
    static final float cellOut = 0.03f, cellIn = 0.94f, unfoldAt = 0.975f;
    /** a weapon pair's turn (taking off or fitting: reach, carry, seat, weld), and a body panel's (one strip turn and
     * one weld turn per side), in ticks: an upgrade is laid out by its time, a long one (T4, T5: minutes) doing more
     * panels rather than waiting between steps (the maker: "T4 and T5 still rest a long time") */
    static final float stepTicks = 150f, turnTicks = 110f;
    /** the print: its share of the panel stage (in ticks at least printMin, at most printMax, never more than printCap
     * of the stage); of the rest, stripShare goes to stripping before it, the remainder to welding after it */
    static final float printShare = 0.35f, printMin = 120f, printMax = 1200f, printCap = 0.45f, stripShare = 0.55f;
    /** a long upgrade (Stages.slow): less of the panel stage to stripping (the rest welding), a new weapon's step longer (its weld) */
    static final float stripShareLong = 0.35f, onStepLong = 240f;
    /** a panel is a chunk's (newOnly) when the new alone is drawn on at least this much of it, the old on at most this */
    static final float chunkNewOnly = 0.35f, chunkOldMax = 0.1f;
    static final float grabTime = 10f, pullTime = 18f, cellFade = 20f;
    /** the new weapons printed on their own, T4 and T5 only (the maker: "only T4, T5 - it takes long"): each one's print
     * (ticks a texel of its height, at least, at most), its carry to where it is set down beside the unit (the first
     * gunGrab of it the gripper taking hold in the middle), all of them at most gunCap of the panel stage (over it all
     * of it shorter, a carry at least gunCarryMin, still over it the smallest not printed); a short wait before the first; a
     * block whose upgrade (unscaled: not by its speed) is at least gunMinTicks long;
     * where they are set down at least parkMargin inside the block's edge */
    static final float gunTexTicks = 2.5f, gunPrintMin = 90f, gunPrintMax = 360f, parkTicks = 75f, gunGrab = 0.15f, gunCap = 0.30f,
        gunCarryMin = 40f, gunGap = 30f, gunMinTicks = 2400f, parkMargin = 1f;
    /** a spot over the new body (where nothing else will do): each world unit squared of it as bad as
     * this many world units farther from its mount */
    static final float parkOverCost = 1f;
    /** the new body's own chunks (T4, T5: where it has something and the old one nothing, printed beside the unit
     * and carried in): at most chunkMax of them, each at least chunkMinCells panels (smaller bits are printed in place
     * by the line); each fitted in chunkFitTicks and welded round chunkWeldLaps laps of weldLapTicks */
    static final int chunkMax = 4, chunkMinCells = 2, chunkWeldLaps = 2;
    static final float chunkFitTicks = parkTicks;
    /** an old panel is cut off if the new body has drawn less than cutNewMin of the panel's area (a sliver of the new
     * over a panel that is mostly old), or if more than cutOldOut of it is old with no new over it (the old sticks out
     * past the new outline there) - else the old there would just vanish under the line (the maker: only what sticks
     * out is cut - and it is cut, not made to disappear). Shares of the panel itself, sampled by the sprites' pixels */
    static final float cutNewMin = 0.25f, cutOldOut = 0.1f;
    /** samples a side for those shares */
    static final int cutSamples = 10;
    /** the print line's lip: how far over the line the print is drawn (texels; the shader's glow just above it) */
    static final float lipTex = 4f;
    /** a print head's torch glow, how fast it rasters along its row (world units a tick), and the rows the new body is
     * profiled in (its drawn width at each height) */
    static final float headGlow = 0.3f, headSpeed = 0.5f;
    static final int ROWS = 48;
    /** the new spider's legs (under the print), the print (under the parts still on, over the game's blueprint at
     * blockOver), the parts (blockOver + 0.05; the top is at blockOver + 0.1) */
    static final float zLegs = Layer.blockOver + 0.04f, zPrint = Layer.blockOver + 0.045f, zParts = Layer.blockOver + 0.05f;
    /** what is printed beside the unit (weapons, chunks; not the old way): over the old body, which is still there then */
    static final float zSide = zParts + 0.005f;
    /** holes(): the rects (x0, x1, y0, y1, the unit's frame) a piece is drawn in, round the new body's chunks */
    static final FloatSeq runs = new FloatSeq();
    static final IntMap<Swap> swaps = new IntMap<>();
    /** the reconstructors upgrading in view this frame (their own fading picture of the old unit is hidden), and
     * while it is: their progress as it was */
    static final Seq<Reconstructor.ReconstructorBuild> quiet = new Seq<>(), held = new Seq<>();
    static final FloatSeq heldProgress = new FloatSeq();
    static final TextureRegion cut = new TextureRegion();
    static final Vec2 v = new Vec2(), w = new Vec2();
    static final Color tmp = new Color();
    static int frame;
    /** a factory or reconstructor building in view: the game's sweeping weld line (Drawf.construct) is hidden then */
    static boolean building;
    /** the line width before the hidden window; < 0 outside it */
    static float savedStroke = -1f;

    /** The print line's lip in world units. */
    static float lip(){
        return lipTex * Draw.scl;
    }

    static class Swap{
        final Building build;
        final UnitType from, to;
        /** old: "in" is the piece starting to come off; new: as in the factory (the feet and body come by the print) */
        final FactoryAssembly.State old, nu;
        /** how far the feet and body reach, front and back, and how wide */
        final float reach, wide;
        /** the arms: their mounts' distance out along each axis (the unit's frame), and how far they reach; which
         * corners have one (bit j: corner j, bit 0 right, bit 1 front - FactoryAssembly.plan), and how many */
        final float corner, armReach;
        final int mask, arms;
        final Stages at;
        /** the body panels (the unit's frame): their rects, and where the old part is lifted out to */
        float[] x0, x1, y0, y1, outX, outY;
        /** each panel's arm: the corner whose arm strips and welds it (the nearest one that reaches it) */
        int[] arm;
        /** each panel's strip window (cut round, lifted out: only where the old unit has something) and weld window
         * (round the new part, once printed: only where the new one has), progress from, to; NaN: none */
        float[] sFrom, sTo, wFrom, wTo;
        /** each panel's deadline: when the print line comes to it (whatever of the old unit is left there is gone by then) */
        float[] dl;
        /** whether the old unit, the new one has something on each panel (where only the new one has, nothing is cut
         * out: the maker, "it cuts out empty space") */
        boolean[] hasOld, hasNew;
        /** the box of what the old, the new unit has on each panel (x0, x1, y0, y1): where the torch goes round */
        float[] oldBox, newBox;
        int panels;
        int seen;
        /** the new feet and body: lowest and highest drawn, the print's hot band depth (world units), and per row
         * (ROWS over -reach..reach) the drawn span, NaN where empty */
        float yLo, yHi, band;
        final float[] rowL = new float[ROWS], rowR = new float[ROWS];
        /** when each arm (by corner) is print head on its part of the line: from, to */
        final float[] pStart = new float[4], pEnd = new float[4];
        /** each print head's stroke period (ticks), one for the whole print, from the widest part of its share: worked
         * out per row, the phase (the reconstructor's clock, never reset, over the period) jumped at every row change */
        final float[] headPeriod = new float[4];
        /** each print head's phase offset (its rank among the arms over their count: the heads spread over a stroke) */
        final float[] headPhase = new float[4];
        /** after this nothing of the old feet and body is drawn */
        float stripDone;
        /** this frame's print, played back by the sorted batch */
        final PrintJob print = new PrintJob();
        /** segment(): the span found */
        float segA, segB;
        /** how fast its progress runs (overdrive, the rules' unit build speed): the stages are laid out in real ticks */
        final float speed;
        /** its time in real ticks; whether the panels were laid by the sprites' boxes, their pixels not read yet */
        final float ticks;
        boolean pending;
        /** the new weapons printed on their own in the middle (T4, T5: exponential, tetrative - by the arm count),
         * per piece of the new unit (NaN, -1: not one of them - it comes in from the side as before): where it is set
         * down (the unit's frame), its print from, to, set down by; the arm that is print head on it, the one that
         * carries it (and later fits it: the corner drawPiece's job picks); in the order they are printed */
        boolean guns;
        float[] parkX, parkY, gStart, gDone, gPark;
        /** how much of the new body each one set down lies over (world units squared; 0 mostly not on T4, T5) */
        float[] parkOver;
        int[] gHead, gCarry, gunOrder;
        int gunN;
        /** the old way (mshaders-test-oldswap, for comparing): all the old body stripped, then all the new printed */
        final boolean oldSwap;
        /** per panel: whether the old part on it is cut off (a strip turn: the old unit has something there and the new
         * one little - it sticks out past the new outline; the old way, wherever the old unit has something; else it
         * stays and the line prints over it), and the new body's chunk it is in (-1: printed in place by the line) */
        boolean[] cut;
        int[] chunkOf;
        /** the panel grid: columns (x from -wide / 2), rows (y from reach down), a cell's size; per panel its cell
         * (row * cols + col); per cell its panel and its chunk (-1: none) */
        int cols, rows;
        float cw, rh;
        int[] cellOf, cellPanel, cellChunk;
        /** the new body's chunks printed beside the unit (T4, T5; the maker's "parts of the new body outside the old"):
         * each one's box (x0, x1, y0, y1 of what is drawn on its panels), its place on the unit (the box's middle),
         * where it is set down to be printed and how much of the new body it lies over there; its print from, to, its
         * carry to its place from, to, its weld round from, to; the arm that is print head on it, the one that carries
         * and welds it; how many panels; biggest first (the order they are printed in) */
        int chunkN;
        float[] chBox, chX, chY, chParkX, chParkY, chOver, cStart, cDone, fFrom, fTo, cwFrom, cwTo;
        int[] cHead, cCarry, chCells;
        /** the old cell stays in the whole time (not the old way): the old unit's cell pieces, the new one's first, and
         * whether they are the same picture in the same place (else the old stays to the end: drawCell) */
        int[] oldCells;
        int newCell = -1;
        /** cellKeep: cellCan, and the old cell not on a panel that is cut off (it would float there: as before then) */
        boolean cellCan, cellKeep, cellSame;

        Swap(Building b, UnitType from, UnitType to, float p, float speed){
            build = b;
            this.from = from;
            this.to = to;
            this.speed = speed;
            oldSwap = Core.settings.getBool("mshaders-test-oldswap", false);
            float ct = ((Reconstructor)b.block).constructTime / Math.max(speed, 0.01f);
            ticks = ct;
            var oldParts = FactoryAssembly.recipe(from);
            var newParts = FactoryAssembly.recipe(to);
            at = stages(ct, groups(oldParts), groups(newParts), ((Reconstructor)b.block).constructTime >= gunMinTicks);
            old = new FactoryAssembly.State(b, from, p, times(oldParts, true, ct, at));
            nu = new FactoryAssembly.State(b, to, p, times(newParts, false, ct, at));
            float r = 0f, wd = 0f;
            for(Seq<FactoryAssembly.Piece> s : new Seq[]{old.pieces, nu.pieces}){
                for(var pc : s){
                    if(pc.kind > 1) continue;
                    r = Math.max(r, Math.abs(pc.y) + pc.region.height * Draw.scl / 2f);
                    wd = Math.max(wd, Math.abs(pc.x) * 2f + pc.region.width * Draw.scl);
                }
            }
            reach = r + 1f;
            wide = wd + 2f;
            // (as FactoryAssembly.mountOf, plan and idleWeld have them)
            float half = b.block.size * Vars.tilesize / 2f;
            corner = half * 0.6f;
            FactoryAssembly.plan(b, from, to);
            mask = FactoryAssembly.planMask;
            arms = Math.max(Integer.bitCount(mask), 1);
            armReach = FactoryAssembly.planSeg * 2f * 0.95f;
            int rank = 0;
            for(int j = 0; j < 4; j++) if(armed(j)) headPhase[j] = rank++ / (float)arms;
            // the cell: the same one stays (the maker: an upgrade, not a new unit from nothing) - unless one of the two
            // has none, then as before
            IntSeq oc = new IntSeq();
            for(int k = 0; k < old.pieces.size; k++) if(old.pieces.get(k).kind == 3) oc.add(k);
            oldCells = oc.toArray();
            for(int k = 0; k < nu.pieces.size && newCell < 0; k++) if(nu.pieces.get(k).kind == 3) newCell = k;
            cellCan = !oldSwap && oldCells.length > 0 && newCell >= 0;
            if(cellCan){
                var a = old.pieces.get(oldCells[0]);
                var c = nu.pieces.get(newCell);
                cellSame = oldCells.length == 1 && a.region == c.region && a.outline == c.outline && a.flip == c.flip
                    && Math.abs(a.x - c.x) <= 0.01f && Math.abs(a.y - c.y) <= 0.01f;
            }
            layPanels(ct);
        }

        /** Whether anything is printed beside the unit (weapons, chunks): the side window gunFrom..gunTo. */
        /** Whether (x, y), the unit's frame, is on an old panel being cut off or gone by p. */
        boolean strippedAt(float x, float y, float p){
            for(int i = 0; i < panels; i++){
                if(!cut[i] || !(p > sFrom[i])) continue;
                if(x0[i] <= x && x < x1[i] && y0[i] <= y && y < y1[i]) return true;
            }
            return false;
        }

        boolean side(){
            return guns || chunkN > 0;
        }

        /** Where the print line is on chunk c at progress p (the unit's frame, where it goes on: printed beside the
         * unit, moved there). */
        float chunkLine(int c, float p){
            float lp = lip();
            return Mathf.lerp(chBox[c * 4 + 2] - lp, chBox[c * 4 + 3] + lp, Mathf.clamp((p - cStart[c]) / (cDone[c] - cStart[c])));
        }

        /** The chunk being printed at p, or -1. */
        int chunkAt(float p){
            for(int c = 0; c < chunkN; c++) if(cStart[c] <= p && p < cDone[c]) return c;
            return -1;
        }

        int rowOf(float y){
            return Mathf.clamp((int)Math.floor((reach - y) / rh), 0, rows - 1);
        }

        int colOf(float x){
            return Mathf.clamp((int)Math.floor((x + wide / 2f) / cw), 0, cols - 1);
        }

        /** The rects (into runs: x0, x1, y0, y1, the unit's frame) piece pc (picture r) is drawn in, round the new
         * body's chunks (they come carried in: a hole there until then, the blueprint showing); per grid row, the runs
         * of cells with no chunk, the first and last stretched to the piece's own edges. False (runs empty) if it
         * touches no chunk: drawn whole. */
        boolean holes(FactoryAssembly.Piece pc, TextureRegion r){
            runs.clear();
            if(chunkN == 0 || r == null) return false;
            float wd = r.width * Draw.scl, ht = r.height * Draw.scl;
            float left = pc.x - wd / 2f, right = left + wd, bot = pc.y - ht / 2f, top = bot + ht;
            int r0 = rowOf(top), r1 = rowOf(bot), c0 = colOf(left), c1 = colOf(right);
            boolean any = false;
            for(int rr = r0; rr <= r1 && !any; rr++) for(int cc = c0; cc <= c1; cc++) if(cellChunk[rr * cols + cc] >= 0){ any = true; break; }
            if(!any) return false;
            for(int rr = r0; rr <= r1; rr++){
                float yt = rr == r0 ? top : reach - rr * rh, yb = rr == r1 ? bot : reach - (rr + 1) * rh;
                int cc = c0;
                while(cc <= c1){
                    if(cellChunk[rr * cols + cc] >= 0){
                        cc++;
                        continue;
                    }
                    int s = cc;
                    while(cc <= c1 && cellChunk[rr * cols + cc] < 0) cc++;
                    runs.add(s == c0 ? left : -wide / 2f + s * cw, cc - 1 == c1 ? right : -wide / 2f + cc * cw, yb, yt);
                }
            }
            return true;
        }

        /** Where the print line is at progress p (the unit's frame): from a lip under the new feet and body to a lip
         * over them, tail to nose. */
        float lineY(float p){
            return Mathf.lerp(yLo - lip(), yHi + lip(), Mathf.clamp((p - at.printFrom) / (at.printTo - at.printFrom)));
        }

        /** When the print line is at height y: the other way round. */
        float tLine(float y){
            return at.printFrom + Mathf.clamp((y - (yLo - lip())) / (yHi - yLo + 2f * lip())) * (at.printTo - at.printFrom);
        }

        int bin(float y){
            return Mathf.clamp((int)((y + reach) / (2f * reach) * ROWS), 0, ROWS - 1);
        }

        float binY(int k){
            return -reach + (k + 0.5f) * 2f * reach / ROWS;
        }

        boolean armed(int j){
            return (mask & (1 << j)) != 0;
        }

        float mx(int j){
            return (j & 1) == 1 ? corner : -corner;
        }

        float my(int j){
            return (j & 2) == 2 ? corner : -corner;
        }

        /** Arm j's part of row k at height y (the unit's frame): the new body's drawn span there, the stretch of it
         * nearer arm j's mount than any other arm's (each row shared out among the arms, nearest mount), and what that
         * arm reaches; into segA, segB. False if nothing is left. */
        boolean segment(int j, int k, float y){
            float l = rowL[k], r = rowR[k];
            if(Float.isNaN(l)) return false;
            float a = l, c = r, m = mx(j), n = my(j);
            for(int o = 0; o < 4; o++){
                if(o == j || !armed(o)) continue;
                // nearer j than o: (Mo - Mj) . P <= 0 (the mounts all as far from the middle); on the line, the
                // lower corner takes it
                float ax = mx(o) - m, by = y * (my(o) - n);
                if(Math.abs(ax) < 0.001f){
                    if(by > 0f || by == 0f && j > o) return false;
                }else if(ax > 0f) c = Math.min(c, -by / ax);
                else a = Math.max(a, -by / ax);
            }
            float dy = y - n, rr = armReach * armReach - dy * dy;
            if(rr <= 0f) return false;
            float dx = Mathf.sqrt(rr);
            a = Math.max(a, m - dx);
            c = Math.min(c, m + dx);
            if(c < a) return false;
            segA = a;
            segB = c;
            return true;
        }

        /** Cut the body into panels (a grid over feet and body, the cells with something of either on them), about one
         * per turnTicks of the panel stage outside the print for each arm; each panel to the arm whose mount is nearest
         * (of those that reach it). Each arm: strips its old panels (tail first, each gone before the print line comes
         * to it), is print head on its share of the line, then welds its new panels round as the line has passed them.
         * One arm alone (a unit factory's size: the additive reconstructor) does all of it. */
        void layPanels(float ct){
            pending = false;
            chunkN = 0;
            // the new body's outline first (where the weapons can be set down), then the weapons' time, then the stages
            profile();
            float G = layParks(ct);
            scan(at, ct, G);
            float pt = (at.printTo - at.printFrom) * ct;
            float dur = Math.max((at.scanTo - at.scanFrom) * ct - pt - G, 1f);
            int want = Math.max(Mathf.clamp(Math.round(dur / turnTicks), 1, 32) * arms, 2);
            float W = wide, H = reach * 2f;
            cols = Math.max(2, 2 * Math.round(Mathf.sqrt(want * W / H) / 2f));
            cols = Math.min(cols, Math.max(2, 2 * (int)(W / 6f)));
            rows = Mathf.clamp(Math.round(want / (float)cols), 1, Math.max(1, (int)(H / 3f)));
            cw = W / cols;
            rh = H / rows;
            // the cells, nose to tail, each row from the middle out; each to the arm whose mount is nearest - an arm
            // reaches its own part of the stand, not the far corner (one arm alone is made long enough for all of it)
            FloatSeq cells = new FloatSeq();
            IntSeq where = new IntSeq();
            for(int r = 0; r < rows; r++){
                float top = reach - r * rh, bot = top - rh;
                for(int c = 0; c < cols / 2; c++){
                    float in = c * cw, out = in + cw;
                    if(covered(old.pieces, -out, -in, bot, top) || covered(nu.pieces, -out, -in, bot, top)){
                        cells.addAll(-out, -in, bot, top);
                        where.add(r * cols + cols / 2 - 1 - c);
                    }
                    if(covered(old.pieces, in, out, bot, top) || covered(nu.pieces, in, out, bot, top)){
                        cells.addAll(in, out, bot, top);
                        where.add(r * cols + cols / 2 + c);
                    }
                }
            }
            panels = cells.size / 4;
            x0 = new float[panels]; x1 = new float[panels]; y0 = new float[panels]; y1 = new float[panels];
            arm = new int[panels]; outX = new float[panels]; outY = new float[panels];
            int[] perArm = new int[4];
            sFrom = new float[panels]; sTo = new float[panels]; wFrom = new float[panels]; wTo = new float[panels]; dl = new float[panels];
            hasOld = new boolean[panels];
            hasNew = new boolean[panels];
            cut = new boolean[panels];
            chunkOf = new int[panels];
            cellOf = new int[panels];
            cellPanel = new int[rows * cols];
            cellChunk = new int[rows * cols];
            java.util.Arrays.fill(cellPanel, -1);
            java.util.Arrays.fill(cellChunk, -1);
            oldBox = new float[panels * 4];
            newBox = new float[panels * 4];
            for(int i = 0; i < panels; i++){
                x0[i] = cells.get(i * 4); x1[i] = cells.get(i * 4 + 1); y0[i] = cells.get(i * 4 + 2); y1[i] = cells.get(i * 4 + 3);
                hasOld[i] = covered(old.pieces, x0[i], x1[i], y0[i], y1[i]);
                hasNew[i] = covered(nu.pieces, x0[i], x1[i], y0[i], y1[i]);
                // only what of the old body sticks out past the new one is cut off (the maker: else it "reads as
                // demolish then build, not upgrade"); the rest stays and the line prints over it. Cut where the new
                // has only a little of the panel, or where the old has much the new does not: else the old there would
                // vanish under the line, not be cut off (by the panel's own area - a sliver of a new piece that is
                // solid is still a sliver of the panel)
                cut[i] = oldSwap ? hasOld[i] : hasOld[i] && cutShares(x0[i], x1[i], y0[i], y1[i]);
                chunkOf[i] = -1;
                cellOf[i] = where.get(i);
                cellPanel[cellOf[i]] = i;
                box(old.pieces, x0[i], x1[i], y0[i], y1[i], oldBox, i);
                box(nu.pieces, x0[i], x1[i], y0[i], y1[i], newBox, i);
                arm[i] = panelArm(i);
                perArm[arm[i]]++;
                // (lifted out to under its arm's corner)
                outX[i] = mx(arm[i]) * 0.85f;
                outY[i] = my(arm[i]) * 0.85f;
                sFrom[i] = sTo[i] = wFrom[i] = wTo[i] = Float.NaN;
            }
            // (every old cell piece, not just the first: one left on a panel lifted out would hang in the air)
            cellKeep = cellCan;
            for(int ok = 0; cellKeep && ok < oldCells.length; ok++){
                var oc = old.pieces.get(oldCells[ok]);
                for(int i = 0; i < panels; i++){
                    if(cut[i] && x0[i] <= oc.x && oc.x < x1[i] && y0[i] <= oc.y && oc.y < y1[i]) cellKeep = false;
                }
            }
            // (T4, T5: the new body's own chunks, printed beside the unit after the weapons - the side window longer)
            float Gc = layChunks(ct, G);
            if(Gc > 0f) scan(at, ct, G + Gc + (G > 0f ? 0f : gunGap));
            float g = at.gunFrom * ct + (G > 0f || Gc > 0f ? gunGap : 0f);
            for(int o = 0; o < gunN; o++){
                int k = gunOrder[o];
                gStart[k] = g / ct;
                gDone[k] = (g += gDone[k]) / ct;
                gPark[k] = (g += gPark[k]) / ct;
            }
            // (a chunk is printed where it waits: no carry in the window - cDone holds its print ticks until now)
            for(int c = 0; c < chunkN; c++){
                cStart[c] = g / ct;
                cDone[c] = (g += cDone[c]) / ct;
            }
            // (a T4, T5 upgrade: all stripped - scraps and panels - before the weapons are printed)
            float stripEnd = side() ? at.stripTo : Float.MAX_VALUE;
            float lp = lip();
            // each arm's share of the line: from the lowest row it has something of to the highest (and its lip)
            for(int j = 0; j < 4; j++){
                if(!armed(j)) continue;
                float lo = Float.NaN, hi = Float.NaN, span = 0f;
                for(int k = 0; k < ROWS; k++){
                    float y = binY(k);
                    if(!segment(j, k, y)) continue;
                    if(Float.isNaN(lo)) lo = y;
                    hi = y;
                    span = Math.max(span, segB - segA);
                }
                headPeriod[j] = Math.max(18f, 2f * span / headSpeed);
                pStart[j] = Float.isNaN(lo) ? at.printFrom : tLine(lo);
                pEnd[j] = Float.isNaN(lo) ? at.printFrom : tLine(hi + lp);
            }
            stripDone = at.scanFrom;
            for(int i = 0; i < panels; i++){
                dl[i] = Math.min(tLine(y0[i] - lp), stripEnd);
                if(!cut[i]) stripDone = Math.max(stripDone, dl[i]);
            }
            // (the old body printed over: drawn, cut at the line, until the line has passed all of it)
            if(!oldSwap) stripDone = Math.max(stripDone, at.printTo);
            int[] idx = new int[panels + chunkN];
            float[] key = new float[panels + chunkN];
            for(int j = 0; j < 4; j++){
                if(!armed(j)) continue;
                // strip: tail first, evenly over the time until its print share starts, each done before its deadline
                // (one arm alone: all the panels before the print, faster turns - the deadlines hold all the same)
                int n = 0;
                for(int i = 0; i < panels; i++) if(arm[i] == j && cut[i]){ idx[n] = i; key[n++] = dl[i]; }
                sort(idx, key, n);
                if(n > 0){
                    float T = (Math.min(pStart[j], stripEnd) - at.scanFrom) / n;
                    for(int k = 0; k < n; k++) T = Math.min(T, (key[k] - at.scanFrom) / (k + 1));
                    // (only the bits sticking out are cut now - a few: the whole strip share for each would be a crawl.
                    // A long upgrade is paced by its laps and its lift already)
                    if(!oldSwap && !at.slow) T = Math.min(T, 1.5f * turnTicks / ct);
                    // (a long upgrade: a few laps round each, not the whole share round one or two - the rest of the
                    // time the arm welds about the old body, FactoryAssembly.idleWeld)
                    if(!oldSwap && at.slow && !Core.settings.getBool("mshaders-test-noidleold", false)) T = Math.min(T, (cutLapsMax * cutLapTicks + liftTicks) / ct);
                    T = Math.max(T, 1f / ct);
                    for(int k = 0; k < n; k++){
                        int i = idx[k];
                        sFrom[i] = at.scanFrom + k * T;
                        sTo[i] = sFrom[i] + T;
                        stripDone = Math.max(stripDone, sTo[i]);
                    }
                }
                // weld: each once the line (and its hot band) has passed it, from when its print share is done; a chunk
                // (carried in from where it was printed) in the same queue, by when the line has passed its top
                n = 0;
                for(int i = 0; i < panels; i++) if(arm[i] == j && hasNew[i] && chunkOf[i] < 0){ idx[n] = i; key[n++] = Math.min(tLine(newBox[i * 4 + 3] + band + lp), at.printTo); }
                int np = n;
                for(int c = 0; c < chunkN; c++) if(cCarry[c] == j){ idx[n] = -1 - c; key[n++] = Math.min(tLine(chBox[c * 4 + 3] + band + lp), at.printTo); }
                sort(idx, key, n);
                if(n > 0){
                    float W0 = Math.max(pEnd[j], key[0]), avail = at.scanTo - W0, last = W0;
                    // (a chunk at its own pace - a carry, then laps at weldLapTicks, as the panels' slow welds; too little
                    // time: quicker, a carry at least gunCarryMin, a weld at least one lap, half the time left to the
                    // panels; they share what is over)
                    int nc = n - np;
                    float fit = chunkFitTicks / ct, wl = chunkWeldLaps * weldLapTicks / ct;
                    float room = np > 0 ? avail * 0.5f : avail;
                    if(nc > 0 && nc * (fit + wl) > room){
                        float f = room / (nc * (fit + wl));
                        fit = Math.max(fit * f, gunCarryMin / ct);
                        wl = Math.max(wl * f, weldLapTicks / ct);
                    }
                    // (and if even those floors do not fit in the arm's whole window, quicker still: one arm's chunks
                    // must not overlap each other, nor its print head share - it holds one thing at a time)
                    if(nc > 0 && nc * (fit + wl) > avail){
                        float f = avail / (nc * (fit + wl));
                        fit *= f;
                        wl *= f;
                    }
                    float Tw = np > 0 ? (avail - nc * (fit + wl)) / np : 0f;
                    for(int k = 0; k < n; k++){
                        int i = idx[k];
                        float f = Math.max(last, key[k]);
                        if(i < 0){
                            int c = -1 - i;
                            fFrom[c] = f;
                            fTo[c] = cwFrom[c] = f + fit;
                            cwTo[c] = fTo[c] + wl;
                            last = cwTo[c];
                            continue;
                        }
                        // (none left: FactoryAssembly.weld or an idle arm gets to it later)
                        if(f >= at.scanTo || Tw <= 0f) continue;
                        wFrom[i] = f;
                        wTo[i] = Math.min(f + Tw, at.scanTo);
                        last = wTo[i];
                    }
                    // a chunk is never left out, as a panel's weld may be: on by the end of the panel stage. Those the
                    // queue ran past it with are pulled back from the end, last first, each ending where the next one
                    // starts (not onto each other - the arm carries one at a time; they all fit from W0 on, above)
                    float end = at.scanTo;
                    for(int k = n - 1; k >= 0; k--){
                        if(idx[k] >= 0) continue;
                        int c = -1 - idx[k];
                        if(cwTo[c] > end){
                            fFrom[c] = end - fit - wl;
                            fTo[c] = cwFrom[c] = fFrom[c] + fit;
                            cwTo[c] = end;
                        }
                        end = fFrom[c];
                    }
                    // (a panel's weld the chunks were pulled back over: dropped - FactoryAssembly.weld or an idle arm
                    // gets to it later, as one the queue ran out of time for)
                    for(int k = 0; k < n; k++){
                        int i = idx[k];
                        if(i < 0 || Float.isNaN(wFrom[i])) continue;
                        for(int q = 0; q < n; q++){
                            if(idx[q] >= 0) continue;
                            int c = -1 - idx[q];
                            if(wFrom[i] < cwTo[c] && fFrom[c] < wTo[i]){
                                wFrom[i] = wTo[i] = Float.NaN;
                                break;
                            }
                        }
                    }
                }
            }
            if(Core.settings.getBool("mshaders-test-recipelog", false)) Log.info("[mshaders] panels @ (per corner @) in @x@ cells, arms @ (mask @, reach @), stages guns @..@ fold @ panels @..@ print @..@ (heads @) new @..@; wide @ reach @ body @..@", panels, java.util.Arrays.toString(perArm), cols, rows, arms, mask, armReach, at.gunsFrom, at.gunsTo, at.foldAt, at.scanFrom, at.scanTo, at.printFrom, at.printTo, java.util.Arrays.toString(pStart) + java.util.Arrays.toString(pEnd), at.newFrom, at.newTo, W, reach, yLo, yHi);
            if(Core.settings.getBool("mshaders-test-recipelog", false)){
                int nCut = 0, nOver = 0, nChunk = 0;
                for(int i = 0; i < panels; i++){
                    if(cut[i]) nCut++;
                    else if(hasOld[i]) nOver++;
                    if(chunkOf[i] >= 0) nChunk++;
                }
                StringBuilder sb = new StringBuilder();
                for(int c = 0; c < chunkN; c++){
                    sb.append(" [").append(c).append(": ").append(chCells[c]).append(" cells at (").append(Strings.autoFixed(chX[c], 1)).append(",").append(Strings.autoFixed(chY[c], 1))
                        .append(") park (").append(Strings.autoFixed(chParkX[c], 1)).append(",").append(Strings.autoFixed(chParkY[c], 1)).append(") over ").append(Strings.autoFixed(chOver[c], 1))
                        .append(" print ").append(Strings.autoFixed(cStart[c], 3)).append("..").append(Strings.autoFixed(cDone[c], 3))
                        .append(" fit ").append(Strings.autoFixed(fFrom[c], 3)).append("..").append(Strings.autoFixed(fTo[c], 3)).append(" weld ..").append(Strings.autoFixed(cwTo[c], 3))
                        .append(" head ").append(cHead[c]).append(" carry ").append(cCarry[c]).append("]");
                }
                Log.info("[mshaders] upgrade @: panels cut @, printed over @, in chunks @; chunks @;@", oldSwap ? "old way" : "overprint", nCut, nOver, nChunk, chunkN, sb);
                StringBuilder st = new StringBuilder();
                for(int i = 0; i < panels; i++) if(cut[i]) st.append(" [arm ").append(arm[i]).append(" ").append(Strings.autoFixed(sFrom[i] * ticks, 0)).append("..").append(Strings.autoFixed(sTo[i] * ticks, 0)).append("t]");
                Log.info("[mshaders] strip turns (ticks of @, print from @t):@", Strings.autoFixed(ticks, 0), Strings.autoFixed(at.printFrom * ticks, 0), st);
            }
            if(Core.settings.getBool("mshaders-test-recipelog", false) && armCount() >= 3){
                StringBuilder sb = new StringBuilder();
                for(int k = 0; k < nu.pieces.size; k++){
                    if(nu.pieces.get(k).kind != 2) continue;
                    sb.append(" ").append(k).append(Float.isNaN(parkX[k]) ? ":side" : ":(" + Strings.autoFixed(parkX[k], 1) + "," + Strings.autoFixed(parkY[k], 1) + ") over " + Strings.autoFixed(parkOver[k], 1) + " "
                        + Strings.autoFixed(gStart[k], 3) + ".." + Strings.autoFixed(gDone[k], 3) + ".." + Strings.autoFixed(gPark[k], 3) + " head " + gHead[k] + " carry " + gCarry[k]);
                }
                Log.info("[mshaders] guns @ (@ printed): strip @..@, guns @..@, print @..@;@", guns, gunN, at.scanFrom, at.stripTo, at.gunFrom, at.gunTo, at.printFrom, at.printTo, sb);
            }
        }

        /** The new body's chunks (T4, T5, not the old way): the panels where it has something and the old one nothing,
         * joined with their neighbours (corners too: a lone bit goes with the one beside it) - each a part that sticks
         * out past the old body (a wing, a fin), printed beside the unit as the weapons are and carried in. A group of
         * fewer than chunkMinCells panels is printed in place by the line; at most chunkMax, the smallest (and its
         * mirror, so a mirrored unit stays even) left in place; likewise one with no spot to be set down on, or over
         * the time left from the weapons (gunCap of the panel stage in all). Where each is set down: as a weapon, the
         * spot nearest its place in reach of the arm that carries it, clear of its own place (so it is seen carried in).
         * Their print ticks (into cDone for now, layPanels lays them out after the weapons'), in all; 0 if none. */
        float layChunks(float ct, float G){
            chunkN = 0;
            if(oldSwap || !at.slow || panels == 0) return 0f;
            boolean[] can = new boolean[panels];
            int[] par = new int[panels];
            int nCan = 0;
            for(int i = 0; i < panels; i++){
                par[i] = i;
                // (by the pixels over the panel, as cutShares: hasOld is a share of each old piece's part of the panel,
                // true almost everywhere a big old body's box reaches - no chunks at all came of it)
                can[i] = hasNew[i] && !cut[i] && newOnly(x0[i], x1[i], y0[i], y1[i]);
                if(can[i]) nCan++;
            }
            if(nCan < chunkMinCells) return 0f;
            for(int i = 0; i < panels; i++){
                if(!can[i]) continue;
                int r = cellOf[i] / cols, c = cellOf[i] % cols;
                for(int dr = -1; dr <= 1; dr++){
                    for(int dc = -1; dc <= 1; dc++){
                        int rr = r + dr, cc = c + dc;
                        if(rr < 0 || rr >= rows || cc < 0 || cc >= cols) continue;
                        int q = cellPanel[rr * cols + cc];
                        if(q >= 0 && can[q]) union(par, i, q);
                    }
                }
            }
            int[] size = new int[panels];
            for(int i = 0; i < panels; i++) if(can[i]) size[find(par, i)]++;
            int[] gr = new int[panels];
            float[] gk = new float[panels];
            int gn = 0;
            for(int i = 0; i < panels; i++){
                if(can[i] && find(par, i) == i && size[i] >= chunkMinCells){
                    gr[gn] = i;
                    gk[gn++] = -size[i];
                }
            }
            if(gn == 0) return 0f;
            // biggest first: set down first (they need the most room), printed first
            sort(gr, gk, gn);
            int[] gOf = new int[panels];
            java.util.Arrays.fill(gOf, -1);
            for(int a = 0; a < gn; a++) gOf[gr[a]] = a;
            chBox = new float[gn * 4]; chX = new float[gn]; chY = new float[gn]; chParkX = new float[gn]; chParkY = new float[gn];
            chOver = new float[gn]; cStart = new float[gn]; cDone = new float[gn]; fFrom = new float[gn]; fTo = new float[gn];
            cwFrom = new float[gn]; cwTo = new float[gn]; cHead = new int[gn]; cCarry = new int[gn]; chCells = new int[gn];
            for(int a = 0; a < gn; a++){
                chBox[a * 4] = chBox[a * 4 + 2] = Float.MAX_VALUE;
                chBox[a * 4 + 1] = chBox[a * 4 + 3] = -Float.MAX_VALUE;
                chCells[a] = size[gr[a]];
            }
            for(int i = 0; i < panels; i++){
                if(!can[i]) continue;
                int a = gOf[find(par, i)];
                if(a < 0) continue;
                chunkOf[i] = a;
                chBox[a * 4] = Math.min(chBox[a * 4], newBox[i * 4]);
                chBox[a * 4 + 1] = Math.max(chBox[a * 4 + 1], newBox[i * 4 + 1]);
                chBox[a * 4 + 2] = Math.min(chBox[a * 4 + 2], newBox[i * 4 + 2]);
                chBox[a * 4 + 3] = Math.max(chBox[a * 4 + 3], newBox[i * 4 + 3]);
            }
            java.util.Arrays.fill(chParkX, Float.NaN);
            java.util.Arrays.fill(chParkY, Float.NaN);
            java.util.Arrays.fill(cStart, Float.NaN);
            java.util.Arrays.fill(fFrom, Float.NaN);
            java.util.Arrays.fill(fTo, Float.NaN);
            java.util.Arrays.fill(cwFrom, Float.NaN);
            java.util.Arrays.fill(cwTo, Float.NaN);
            java.util.Arrays.fill(cHead, -1);
            java.util.Arrays.fill(cCarry, -1);
            for(int a = 0; a < gn; a++){
                chX[a] = (chBox[a * 4] + chBox[a * 4 + 1]) / 2f;
                chY[a] = (chBox[a * 4 + 2] + chBox[a * 4 + 3]) / 2f;
            }
            chunkN = gn;
            boolean[] alive = new boolean[gn];
            java.util.Arrays.fill(alive, true);
            int live = gn;
            while(live > chunkMax){
                int d = dropChunk(alive);
                if(d == 0) break;
                live -= d;
            }
            // where each is set down (the weapons are already: parkCost keeps clear of them, and of the chunks set down
            // before it); the middle is free (the chunks are printed after the weapons there are)
            float half = build.block.size * Vars.tilesize / 2f, lim = half - parkMargin;
            for(int a = 0; a < gn; a++){
                if(!alive[a]) continue;
                float hw = (chBox[a * 4 + 1] - chBox[a * 4]) / 2f, hh = (chBox[a * 4 + 3] - chBox[a * 4 + 2]) / 2f, hx = chX[a], hy = chY[a];
                float ex0 = chBox[a * 4] - 1f, ex1 = chBox[a * 4 + 1] + 1f, ey0 = chBox[a * 4 + 2] - 1f, ey1 = chBox[a * 4 + 3] + 1f;
                int side = hx < -0.5f ? -1 : hx > 0.5f ? 1 : 0;
                int carry = FactoryAssembly.nearestArmed(mask, (hx >= 0f ? 1 : 0) + (hy >= 0f ? 2 : 0));
                boolean got = false;
                // (the second of a mirrored pair at its partner's mirror, if that is free)
                int pa = chunkPartner(a, alive);
                if(pa >= 0 && pa < a && !Float.isNaN(chParkX[pa])){
                    float x = -chParkX[pa], y = chParkY[pa];
                    if(!(x + hw > ex0 && x - hw < ex1 && y + hh > ey0 && y - hh < ey1)){
                        float o = parkCost(x, y, hw, hh, lim, -1e6f, -1e6f, carry);
                        if(o >= 0f && o <= chOver[pa] * 1.25f + 4f){
                            sBx = x;
                            sBy = y;
                            sBo = o;
                            got = true;
                        }
                    }
                }
                if(!got && side != 0){
                    for(int tries = 0; tries < 2 && !got; tries++){
                        got = spot(hw, hh, hx, hy, side, (int)Math.ceil(tries == 0 ? hw + 0.25f : hw / 2f), carry, -1e6f, -1e6f, lim, ex0, ex1, ey0, ey1);
                    }
                }else if(!got){
                    // (one across the middle - a nose, a tail fin: either side, the nearer)
                    float bd = Float.MAX_VALUE, bx = Float.NaN, by = 0f, bo = 0f;
                    for(int s = -1; s <= 1; s += 2){
                        if(spot(hw, hh, hx, hy, s, 0, carry, -1e6f, -1e6f, lim, ex0, ex1, ey0, ey1) && sBd < bd){
                            bd = sBd;
                            bx = sBx;
                            by = sBy;
                            bo = sBo;
                        }
                    }
                    if(!Float.isNaN(bx)){
                        sBx = bx;
                        sBy = by;
                        sBo = bo;
                        got = true;
                    }
                }
                if(!got){
                    // (nowhere to set it down: printed in place, its mirror too)
                    alive[a] = false;
                    live--;
                    if(pa >= 0 && alive[pa]){
                        alive[pa] = false;
                        chParkX[pa] = chParkY[pa] = Float.NaN;
                        live--;
                    }
                    continue;
                }
                chParkX[a] = sBx;
                chParkY[a] = sBy;
                chOver[a] = sBo;
                cCarry[a] = carry;
                cHead[a] = headFor(carry, side == 0 ? (sBx >= 0f ? 1 : -1) : side);
            }
            // the time: shared with the weapons, at most gunCap of the panel stage in all; over it the smallest (and its
            // mirror) printed in place, so the weapons keep theirs
            float most = gunCap * (at.scanTo - at.scanFrom) * ct - gunGap - (G > 0f ? G - gunGap : 0f), sum = 0f;
            for(int a = 0; a < gn; a++){
                cDone[a] = Mathf.clamp(gunTexTicks * (chBox[a * 4 + 3] - chBox[a * 4 + 2]) / Draw.scl, gunPrintMin, gunPrintMax);
                if(alive[a]) sum += cDone[a];
            }
            while(live > 0 && sum > most){
                int d = dropChunk(alive);
                if(d == 0) break;
                live -= d;
                sum = 0f;
                for(int a = 0; a < gn; a++) if(alive[a]) sum += cDone[a];
            }
            // only those left, in order
            int[] map = new int[gn];
            int n = 0;
            for(int a = 0; a < gn; a++){
                if(!alive[a]){
                    map[a] = -1;
                    continue;
                }
                map[a] = n;
                if(n != a){
                    for(int e = 0; e < 4; e++) chBox[n * 4 + e] = chBox[a * 4 + e];
                    chX[n] = chX[a]; chY[n] = chY[a]; chParkX[n] = chParkX[a]; chParkY[n] = chParkY[a]; chOver[n] = chOver[a];
                    cDone[n] = cDone[a]; cHead[n] = cHead[a]; cCarry[n] = cCarry[a]; chCells[n] = chCells[a];
                }
                n++;
            }
            chunkN = n;
            for(int i = 0; i < panels; i++){
                if(chunkOf[i] < 0) continue;
                chunkOf[i] = map[chunkOf[i]];
                if(chunkOf[i] >= 0) cellChunk[cellOf[i]] = chunkOf[i];
            }
            return n > 0 ? sum : 0f;
        }

        /** Leaves the smallest chunk still in (and its mirror) to be printed in place; how many that was. */
        int dropChunk(boolean[] alive){
            int a = alive.length - 1;
            while(a >= 0 && !alive[a]) a--;
            if(a < 0) return 0;
            alive[a] = false;
            chParkX[a] = chParkY[a] = Float.NaN;
            int q = chunkPartner(a, alive);
            if(q < 0) return 1;
            alive[q] = false;
            chParkX[q] = chParkY[q] = Float.NaN;
            return 2;
        }

        /** The chunk still in that is chunk a mirrored (its box the other way round, within half a unit), -1 if none. */
        int chunkPartner(int a, boolean[] alive){
            for(int c = 0; c < alive.length; c++){
                if(c == a || !alive[c]) continue;
                if(Math.abs(chBox[c * 4] + chBox[a * 4 + 1]) < 0.5f && Math.abs(chBox[c * 4 + 1] + chBox[a * 4]) < 0.5f
                    && Math.abs(chBox[c * 4 + 2] - chBox[a * 4 + 2]) < 0.5f && Math.abs(chBox[c * 4 + 3] - chBox[a * 4 + 3]) < 0.5f) return c;
            }
            return -1;
        }

        static int find(int[] par, int i){
            while(par[i] != i){
                par[i] = par[par[i]];
                i = par[i];
            }
            return i;
        }

        static void union(int[] par, int a, int b){
            a = find(par, a);
            b = find(par, b);
            // (the lower index the root: the group is named by its first panel)
            if(a < b) par[b] = a;
            else if(b < a) par[a] = b;
        }

        int armCount(){
            return FactoryAssembly.armCount(build.block);
        }

        /** A weapon piece's drawn size (world units: its sprite or its outline, the bigger). */
        static float gunW(FactoryAssembly.Piece pc){
            return Math.max(pc.region.width, pc.outline == null ? 0 : pc.outline.width) * Draw.scl;
        }

        static float gunH(FactoryAssembly.Piece pc){
            return Math.max(pc.region.height, pc.outline == null ? 0 : pc.outline.height) * Draw.scl;
        }

        /** Where the new weapons are set down once printed (a T4, T5 upgrade - the maker: "after the body is all torn
         * down, print the weapons one at a time in the middle, set each aside, and fit them once the body is made"):
         * for each, the spot on its own side nearest its mount that is inside the block, in reach of the arm that
         * carries it (the corner drawPiece's job will fit it with), clear of the middle where the rest are printed and
         * of the others, over as little of the new body as it can (it is printed later, under them: a T4, T5 body fills
         * most of its bay, so clear of it is seldom to be had); the biggest first, the second of a mirrored pair at its
         * partner's mirror if that is free. One with no spot is not printed: it comes in from the side as
         * before. Its print and carry time (ticks) go into gDone, gPark for now (layPanels lays them out). The gun
         * window's length in ticks (a short wait, the prints, the carries), 0 if none is printed. */
        float layParks(float ct){
            int n = nu.pieces.size;
            if(parkX == null || parkX.length != n){
                parkX = new float[n]; parkY = new float[n]; parkOver = new float[n]; gStart = new float[n]; gDone = new float[n]; gPark = new float[n];
                gHead = new int[n]; gCarry = new int[n]; gunOrder = new int[n];
            }
            java.util.Arrays.fill(parkX, Float.NaN);
            java.util.Arrays.fill(parkY, Float.NaN);
            java.util.Arrays.fill(gStart, Float.NaN);
            java.util.Arrays.fill(gDone, Float.NaN);
            java.util.Arrays.fill(gPark, Float.NaN);
            java.util.Arrays.fill(gHead, -1);
            java.util.Arrays.fill(gCarry, -1);
            gunN = 0;
            guns = false;
            // (by the block alone, never its speed: an overdrive or a build-speed rule must not take the weapon print
            // away, nor flip it when the Swap is redone mid-upgrade)
            if(armCount() < 3 || ((Reconstructor)build.block).constructTime < gunMinTicks) return 0f;
            float half = build.block.size * Vars.tilesize / 2f, lim = half - parkMargin;
            // the weapons with a sprite (a body that is its gun - vela - is only test-fired), biggest first: set down
            // first (they need the most room) and printed first
            int[] cand = new int[n];
            float[] key = new float[n];
            int c = 0;
            for(int k = 0; k < n; k++){
                var pc = nu.pieces.get(k);
                if(pc.kind != 2 || pc.region == null) continue;
                cand[c] = k;
                key[c++] = -gunW(pc) * gunH(pc);
            }
            if(c == 0) return 0f;
            sort(cand, key, c);
            // (the middle, where the ones after it are printed: the biggest of those's box and half a unit round)
            float[] midW = new float[c], midH = new float[c];
            float mw = -1e6f, mh = -1e6f;
            for(int a = c - 1; a >= 0; a--){
                midW[a] = mw;
                midH[a] = mh;
                var pc = nu.pieces.get(cand[a]);
                mw = Math.max(mw, gunW(pc) / 2f + 0.5f);
                mh = Math.max(mh, gunH(pc) / 2f + 0.5f);
            }
            for(int a = 0; a < c; a++){
                int k = cand[a];
                var pc = nu.pieces.get(k);
                float hw = gunW(pc) / 2f, hh = gunH(pc) / 2f, cw = midW[a], ch = midH[a];
                int side = pc.x < 0f || pc.x == 0f && pc.flip ? -1 : 1;
                int carry = FactoryAssembly.nearestArmed(mask, (side > 0 ? 1 : 0) + (pc.y >= 0f ? 2 : 0));
                int partner = pc.lag == 1 ? k - 1 : k + 1 < n && nu.pieces.get(k + 1).lag == 1 && nu.pieces.get(k + 1).kind == 2 ? k + 1 : -1;
                // (on the body only where nothing else will do: T4, T5 bodies fill most of their bay - then the spot
                // that covers least of it, which it lies over while the body is printed under it)
                float bx = Float.NaN, by = Float.NaN, bo = 0f;
                if(partner >= 0 && !Float.isNaN(parkX[partner])){
                    float o = parkCost(-parkX[partner], parkY[partner], hw, hh, lim, cw, ch, carry);
                    if(o >= 0f && o <= parkOver[partner] * 1.25f + 4f){
                        bx = -parkX[partner];
                        by = parkY[partner];
                        bo = o;
                    }
                }
                // (on its own side: at least half of it; one of a mirrored pair all of it if it can, so its partner can
                // have the mirror spot)
                for(int tries = partner >= 0 ? 0 : 1; tries < 2 && Float.isNaN(bx); tries++){
                    if(spot(hw, hh, pc.x, pc.y, side, (int)Math.ceil(tries == 0 ? hw + 0.25f : hw / 2f), carry, cw, ch, lim, Float.NaN, 0f, 0f, 0f)){
                        bx = sBx;
                        by = sBy;
                        bo = sBo;
                    }
                }
                if(Float.isNaN(bx)) continue;
                parkOver[k] = bo;
                parkX[k] = bx;
                parkY[k] = by;
                gCarry[k] = carry;
                gHead[k] = headFor(carry, side);
            }
            // printed biggest first (a mirrored pair one after the other)
            float sum = 0f;
            for(int a = 0; a < c; a++){
                int k = cand[a];
                if(Float.isNaN(parkX[k])) continue;
                var pc = nu.pieces.get(k);
                gunOrder[gunN++] = k;
                gDone[k] = Mathf.clamp(gunTexTicks * gunH(pc) / Draw.scl, gunPrintMin, gunPrintMax);
                gPark[k] = parkTicks;
                sum += gDone[k] + gPark[k];
            }
            if(gunN == 0) return 0f;
            // (all of them at most gunCap of the panel stage: over it, each shorter)
            float most = gunCap * (at.scanTo - at.scanFrom) * ct - gunGap;
            if(sum > most && most > 0f){
                float f = most / sum;
                sum = 0f;
                for(int o = 0; o < gunN; o++){
                    int k = gunOrder[o];
                    gDone[k] *= f;
                    gPark[k] = Math.max(gPark[k] * f, gunCarryMin);
                    sum += gDone[k] + gPark[k];
                }
            }
            // (still over it - many weapons, each carry at least gunCarryMin - or no room at all: the smallest are not
            // printed, a mirrored pair both, and come in from the side as before; so the body's print keeps its time)
            if(sum > most){
                while(gunN > 0 && sum > most){
                    int k = gunOrder[--gunN];
                    sum -= dropGun(k);
                    int q = gunPartner(k);
                    if(q >= 0 && gunN > 0 && gunOrder[gunN - 1] == q){
                        gunN--;
                        sum -= dropGun(q);
                    }
                }
                if(gunN == 0) return 0f;
            }
            guns = true;
            return gunGap + sum;
        }

        /** spot(): the spot found, how much of the new body it lies over, and how bad it is (its distance and that) */
        static float sBx, sBy, sBo, sBd;

        /** The best spot (whole world units, on side's side, at least from out) to set down something (half width hw,
         * half height hh) that goes on at (hx, hy): nearest that, by parkCost (out of reach, on what is already set down,
         * in the middle cw, ch where the weapons are printed: not at all; over the new body: worse), and not over the rect
         * ex0..ex1, ey0..ey1 (NaN ex0: none). Into sBx, sBy, sBo, sBd; false if there is none. */
        boolean spot(float hw, float hh, float hx, float hy, int side, int from, int carry, float cw, float ch, float lim, float ex0, float ex1, float ey0, float ey1){
            float bd = Float.MAX_VALUE;
            boolean found = false;
            int L = (int)lim;
            for(int iy = -L; iy <= L; iy++){
                for(int ix = from; ix <= L; ix++){
                    float x = side * ix, y = iy;
                    float d = Mathf.dst(x, y, hx, hy);
                    if(d >= bd) continue;
                    if(!Float.isNaN(ex0) && x + hw > ex0 && x - hw < ex1 && y + hh > ey0 && y - hh < ey1) continue;
                    float o = parkCost(x, y, hw, hh, lim, cw, ch, carry);
                    if(o < 0f) continue;
                    d += o * parkOverCost;
                    if(d >= bd) continue;
                    bd = d;
                    sBx = x;
                    sBy = y;
                    sBo = o;
                    found = true;
                }
            }
            sBd = bd;
            return found;
        }

        /** The print head for something printed beside the unit on that side, carried by arm carry: another arm, on the
         * other side if there is one (carry itself if it is alone). */
        int headFor(int carry, int side){
            int head = -1;
            for(int j = 0; j < 4; j++){
                if(!armed(j) || j == carry) continue;
                if(head < 0 || ((j & 1) == 1 ? 1 : -1) != side && ((head & 1) == 1 ? 1 : -1) == side) head = j;
            }
            return head < 0 ? carry : head;
        }

        /** Takes a laid-out weapon off the print list (it comes in from the side); its print and carry ticks. */
        float dropGun(int k){
            float t = gDone[k] + gPark[k];
            parkX[k] = parkY[k] = gDone[k] = gPark[k] = Float.NaN;
            parkOver[k] = 0f;
            gHead[k] = gCarry[k] = -1;
            return t;
        }

        /** The other weapon of a mirrored pair, -1 if none. */
        int gunPartner(int k){
            var ps = nu.pieces;
            if(ps.get(k).lag == 1) return k - 1;
            return k + 1 < ps.size && ps.get(k + 1).lag == 1 && ps.get(k + 1).kind == 2 ? k + 1 : -1;
        }

        /** How much of the new body (world units squared, a unit round the weapon) a weapon (half width hw, half height
         * hh) set down at (x, y) would lie over; -1 if it cannot go there (out of the block, out of its arm's reach, in
         * the middle where they are printed, on another set down). */
        float parkCost(float x, float y, float hw, float hh, float lim, float cw, float ch, int carry){
            if(Math.abs(x) + hw > lim || Math.abs(y) + hh > lim) return -1f;
            if(Mathf.dst(x, y, mx(carry), my(carry)) > 0.95f * armReach) return -1f;
            if(Math.abs(x) < cw + hw && Math.abs(y) < ch + hh) return -1f;
            for(int k = 0; k < parkX.length; k++){
                if(Float.isNaN(parkX[k])) continue;
                var pc = nu.pieces.get(k);
                if(Math.abs(x - parkX[k]) < hw + gunW(pc) / 2f + 0.5f && Math.abs(y - parkY[k]) < hh + gunH(pc) / 2f + 0.5f) return -1f;
            }
            // (and the new body's chunks already set down: layChunks)
            for(int c = 0; c < chunkN; c++){
                if(Float.isNaN(chParkX[c])) continue;
                float cw2 = (chBox[c * 4 + 1] - chBox[c * 4]) / 2f, ch2 = (chBox[c * 4 + 3] - chBox[c * 4 + 2]) / 2f;
                if(Math.abs(x - chParkX[c]) < hw + cw2 + 0.5f && Math.abs(y - chParkY[c]) < hh + ch2 + 0.5f) return -1f;
            }
            return over(nu.pieces, x - hw - 1f, x + hw + 1f, y - hh - 1f, y + hh + 1f);
        }

        /** How much the feet and body pieces of these have drawn in that rect, world units squared (by their pixels - a
         * weapon may sit in a notch, between a wing and the nose; by their boxes until those are read). */
        float over(Seq<FactoryAssembly.Piece> s, float ax0, float ax1, float ay0, float ay1){
            float sum = 0f;
            for(var pc : s){
                if(pc.kind > 1 || pc.region == null) continue;
                float wd = pc.region.width * Draw.scl, ht = pc.region.height * Draw.scl;
                float left = pc.x - wd / 2f, top = pc.y + ht / 2f;
                float lo = Math.max(ax0, left), hi = Math.min(ax1, left + wd), ylo = Math.max(ay0, top - ht), yhi = Math.min(ay1, top);
                if(hi - lo <= 0.01f || yhi - ylo <= 0.01f) continue;
                var m = SpriteMasks.of(pc.region);
                if(m == null){
                    if(!SpriteMasks.failed) pending = true;
                    sum += (hi - lo) * (yhi - ylo);
                    continue;
                }
                float f0 = (lo - left) / wd, f1 = (hi - left) / wd;
                if(pc.flip){
                    float t = 1f - f1;
                    f1 = 1f - f0;
                    f0 = t;
                }
                sum += m.cover(f0, f1, (top - yhi) / ht, (top - ylo) / ht) * (hi - lo) * (yhi - ylo);
            }
            return sum;
        }


        /** Where the print line is on weapon k at progress p: its frame, its middle at 0 (it is printed in the middle). */
        float gunLine(int k, float p){
            float ht = gunH(nu.pieces.get(k)), lp = lip();
            return Mathf.lerp(-ht / 2f - lp, ht / 2f + lp, Mathf.clamp((p - gStart[k]) / (gDone[k] - gStart[k])));
        }

        /** The weapon being printed at p, or -1. */
        int gunAt(float p){
            if(!guns) return -1;
            for(int o = 0; o < gunN; o++){
                int k = gunOrder[o];
                if(gStart[k] <= p && p < gDone[k]) return k;
            }
            return -1;
        }

        /** The arm for panel i: of the armed corners, the one whose mount is nearest its middle among those that reach
         * all of it (its corners); if none does, the nearest. */
        int panelArm(int i){
            float cx = (x0[i] + x1[i]) / 2f, cy = (y0[i] + y1[i]) / 2f;
            int best = -1, near = -1;
            float bd = Float.MAX_VALUE, nd = Float.MAX_VALUE;
            for(int j = 0; j < 4; j++){
                if(!armed(j)) continue;
                float d = Mathf.dst(mx(j), my(j), cx, cy);
                if(d < nd){
                    nd = d;
                    near = j;
                }
                float far = Math.max(Math.max(Mathf.dst(mx(j), my(j), x0[i], y0[i]), Mathf.dst(mx(j), my(j), x1[i], y0[i])),
                    Math.max(Mathf.dst(mx(j), my(j), x0[i], y1[i]), Mathf.dst(mx(j), my(j), x1[i], y1[i])));
                if(far <= armReach && d < bd){
                    bd = d;
                    best = j;
                }
            }
            return best >= 0 ? best : near >= 0 ? near : 0;
        }

        /** Sort the first n of idx by key, smallest first (a handful: insertion). */
        static void sort(int[] idx, float[] key, int n){
            for(int a = 1; a < n; a++){
                int i = idx[a];
                float k = key[a];
                int c = a - 1;
                while(c >= 0 && key[c] > k){
                    idx[c + 1] = idx[c];
                    key[c + 1] = key[c];
                    c--;
                }
                idx[c + 1] = i;
                key[c + 1] = k;
            }
        }

        /** The new feet and body's outline for the print: lowest and highest drawn, the drawn span per row, the hot band
         * depth (by their pixels; by their boxes until those are read). */
        void profile(){
            java.util.Arrays.fill(rowL, Float.NaN);
            java.util.Arrays.fill(rowR, Float.NaN);
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            band = 0f;
            for(var pc : nu.pieces){
                if(pc.kind > 1 || pc.region == null) continue;
                var r = pc.region;
                band = Math.max(band, Mathf.clamp(0.10f * r.height, 4f, 14f) * Draw.scl);
                float wd = r.width * Draw.scl, ht = r.height * Draw.scl;
                float left = pc.x - wd / 2f, top = pc.y + ht / 2f;
                var m = SpriteMasks.of(r);
                if(m == null){
                    if(!SpriteMasks.failed) pending = true;
                    lo = Math.min(lo, top - ht);
                    hi = Math.max(hi, top);
                    for(int k = bin(top - ht); k <= bin(top); k++){
                        mark(k, left);
                        mark(k, left + wd);
                    }
                    continue;
                }
                for(int j = 0; j < m.h; j++){
                    float y = top - (j + 0.5f) / m.h * ht;
                    int k = bin(y);
                    for(int i = 0; i < m.w; i++){
                        if(m.a[j * m.w + i] <= 0.3f) continue;
                        float fx = (i + 0.5f) / m.w;
                        mark(k, left + (pc.flip ? 1f - fx : fx) * wd);
                        lo = Math.min(lo, y);
                        hi = Math.max(hi, y);
                    }
                }
            }
            // (nothing to print: the line runs over the whole stand, unseen)
            if(lo > hi){
                lo = -reach;
                hi = reach;
            }
            yLo = lo;
            yHi = hi;
        }

        void mark(int k, float x){
            if(Float.isNaN(rowL[k]) || x < rowL[k]) rowL[k] = x;
            if(Float.isNaN(rowR[k]) || x > rowR[k]) rowR[k] = x;
        }

        /** The box of the drawn pixels of these pieces inside that rect, into out at i * 4 (the rect itself if none
         * can be read). */
        void box(Seq<FactoryAssembly.Piece> s, float ax0, float ax1, float ay0, float ay1, float[] out, int i){
            float bx0 = Float.MAX_VALUE, bx1 = -Float.MAX_VALUE, by0 = Float.MAX_VALUE, by1 = -Float.MAX_VALUE;
            for(var pc : s){
                if(pc.kind > 1 || pc.region == null) continue;
                var m = SpriteMasks.of(pc.region);
                if(m == null) continue;
                float wd = pc.region.width * Draw.scl, ht = pc.region.height * Draw.scl;
                float left = pc.x - wd / 2f, top = pc.y + ht / 2f;
                for(int j = 0; j < m.h; j++){
                    float y = top - (j + 0.5f) / m.h * ht;
                    if(y < ay0 || y > ay1) continue;
                    for(int k = 0; k < m.w; k++){
                        if(m.a[j * m.w + k] <= 0.3f) continue;
                        float fx = (k + 0.5f) / m.w;
                        float x = left + (pc.flip ? 1f - fx : fx) * wd;
                        if(x < ax0 || x > ax1) continue;
                        bx0 = Math.min(bx0, x); bx1 = Math.max(bx1, x); by0 = Math.min(by0, y); by1 = Math.max(by1, y);
                    }
                }
            }
            if(bx0 > bx1){
                bx0 = ax0; bx1 = ax1; by0 = ay0; by1 = ay1;
            }
            out[i * 4] = bx0; out[i * 4 + 1] = bx1; out[i * 4 + 2] = by0; out[i * 4 + 3] = by1;
        }

        /** Whether a feet or body piece, old or new, has something drawn in that rect (by its pixels: a sprite's box
         * has empty corners - the maker: "it cuts out empty space"; by its box until they are read). */
        boolean covered(Seq<FactoryAssembly.Piece> s, float ax0, float ax1, float ay0, float ay1){
            // (a few percent of it drawn: an edge of the unit, worth a panel)
            return covered(s, ax0, ax1, ay0, ay1, 0.06f);
        }

        /** The same, with more than min of some piece's part of the rect drawn. */
        boolean covered(Seq<FactoryAssembly.Piece> s, float ax0, float ax1, float ay0, float ay1, float min){
            {
                for(var pc : s){
                    if(pc.kind > 1 || pc.region == null) continue;
                    float wd = pc.region.width * Draw.scl, ht = pc.region.height * Draw.scl;
                    float left = pc.x - wd / 2f, top = pc.y + ht / 2f;
                    float lo = Math.max(ax0, left), hi = Math.min(ax1, left + wd), ylo = Math.max(ay0, top - ht), yhi = Math.min(ay1, top);
                    if(hi - lo <= 0.01f || yhi - ylo <= 0.01f) continue;
                    var m = SpriteMasks.of(pc.region);
                    if(m == null){
                        // (never to be read: by the boxes for good, not laid again every frame)
                        if(!SpriteMasks.failed) pending = true;
                        return true;
                    }
                    float f0 = (lo - left) / wd, f1 = (hi - left) / wd;
                    if(pc.flip){
                        float t = 1f - f1;
                        f1 = 1f - f0;
                        f0 = t;
                    }
                    if(m.cover(f0, f1, (top - yhi) / ht, (top - ylo) / ht) > min) return true;
                }
            }
            return false;
        }

        /** Whether an old panel (that rect) is cut off rather than printed over: the new body drawn on less than
         * cutNewMin of its area, or the old drawn with no new over it on more than cutOldOut (sampled over the panel
         * itself - covered() above is a share of each piece's part of it, which says nothing of how much of the panel
         * the new one fills). */
        /** Whether panel (ax0..ax1, ay0..ay1) is the new body's alone: the new drawn with no old under it on at least
         * chunkNewOnly of it, the old on at most chunkOldMax (a chunk to print beside and bring in, T4, T5). */
        boolean newOnly(float ax0, float ax1, float ay0, float ay1){
            int nOnly = 0, nOld = 0, n = cutSamples * cutSamples;
            for(int j = 0; j < cutSamples; j++){
                float y = ay0 + (j + 0.5f) / cutSamples * (ay1 - ay0);
                for(int k = 0; k < cutSamples; k++){
                    float x = ax0 + (k + 0.5f) / cutSamples * (ax1 - ax0);
                    if(drawnAt(old.pieces, x, y)) nOld++;
                    else if(drawnAt(nu.pieces, x, y)) nOnly++;
                }
            }
            return nOnly >= chunkNewOnly * n && nOld <= chunkOldMax * n;
        }

        boolean cutShares(float ax0, float ax1, float ay0, float ay1){
            int nNew = 0, nOut = 0, n = cutSamples * cutSamples;
            for(int j = 0; j < cutSamples; j++){
                float y = ay0 + (j + 0.5f) / cutSamples * (ay1 - ay0);
                for(int k = 0; k < cutSamples; k++){
                    float x = ax0 + (k + 0.5f) / cutSamples * (ax1 - ax0);
                    boolean nw = drawnAt(nu.pieces, x, y);
                    if(nw) nNew++;
                    else if(drawnAt(old.pieces, x, y)) nOut++;
                }
            }
            return nNew < cutNewMin * n || nOut > cutOldOut * n;
        }

        /** Whether a feet or body piece of these has a pixel drawn at (x, y), the unit's frame (by its box until its
         * pixels are read, as box() and covered() go). */
        boolean drawnAt(Seq<FactoryAssembly.Piece> s, float x, float y){
            for(var pc : s){
                if(pc.kind > 1 || pc.region == null) continue;
                float wd = pc.region.width * Draw.scl, ht = pc.region.height * Draw.scl;
                float left = pc.x - wd / 2f, top = pc.y + ht / 2f;
                if(x < left || x >= left + wd || y > top || y <= top - ht) continue;
                var m = SpriteMasks.of(pc.region);
                if(m == null){
                    if(!SpriteMasks.failed) pending = true;
                    return true;
                }
                float fx = (x - left) / wd;
                if(pc.flip) fx = 1f - fx;
                int k = Mathf.clamp((int)(fx * m.w), 0, m.w - 1), j = Mathf.clamp((int)((top - y) / ht * m.h), 0, m.h - 1);
                if(m.a[j * m.w + k] > 0.3f) return true;
            }
            return false;
        }
    }

    /** The stages of an upgrade, as fractions of its progress. */
    static class Stages{
        float gunsFrom, gunsTo, foldAt, scanFrom, scanTo, newFrom, newTo, lag;
        /** a long upgrade (T4, T5: unscaled time at least gunMinTicks): stripping shorter, welding longer, the arms at a set pace */
        boolean slow;
        /** the print of the new feet and body, inside scanFrom..scanTo: stripping before it, welding after it */
        float printFrom, printTo;
        /** a T4, T5 upgrade (Swap.side: weapons or chunks printed beside the unit): the stripping done by stripTo, then
         * the side window gunFrom..gunTo - the new weapons printed one at a time in the middle and set down beside the
         * unit, then the new body's chunks each printed where it waits - then the body's print; else all three printFrom */
        float stripTo, gunFrom, gunTo;
    }

    /** That many ticks as a fraction of ct, at most max (a short upgrade keeps the old proportions). */
    static float gap(float ticks, float ct, float max){
        return Math.min(ticks / ct, max);
    }

    /** Lay an upgrade out by its time ct: the weapons coming off a pair a step (stepTicks), the spider folding, the
     * panel stage (stripping the old body, printing the new one, welding it), the new weapons a pair a step, the cell -
     * short gaps between, all the rest of the time the panel stage. For a short upgrade (an additive reconstructor,
     * 10 s) this comes to about the old fixed fractions; its print about 2 s. */
    static Stages stages(float ct, int offGroups, int onGroups, boolean slow){
        ct = Math.max(ct, 1f);
        Stages s = new Stages();
        s.slow = slow;
        // (a long upgrade: each new weapon welded on longer)
        float onStep = slow ? onStepLong : stepTicks;
        s.lag = gap(20f, ct, 0.02f);
        s.gunsFrom = cellOut + gap(60f, ct, 0.04f);
        s.gunsTo = s.gunsFrom + gap(Math.max(offGroups - 1, 0) * stepTicks, ct, 0.15f);
        s.foldAt = s.gunsTo + gap(60f, ct, 0.03f);
        s.scanFrom = s.foldAt + gap(60f, ct, 0.05f);
        s.newTo = cellIn - gap(onStep + 60f, ct, 0.10f);
        s.newFrom = s.newTo - gap(Math.max(onGroups - 1, 0) * onStep, ct, 0.22f);
        s.scanTo = Math.max(s.newFrom - gap(90f, ct, 0.08f), s.scanFrom + 0.05f);
        scan(s, ct, 0f);
        return s;
    }

    /** The panel stage inside scanFrom..scanTo: stripping, then (G ticks of it, a T4, T5 upgrade) the new weapons printed
     * one by one and set down, then the body's print, then welding. G 0: no weapon print, as before. */
    static void scan(Stages s, float ct, float G){
        ct = Math.max(ct, 1f);
        float S = (s.scanTo - s.scanFrom) * ct - G;
        float pt = Math.min(Mathf.clamp(printShare * S, printMin, printMax), printCap * S);
        float R = S - pt;
        s.stripTo = s.scanFrom + (s.slow ? stripShareLong : stripShare) * R / ct;
        s.gunFrom = s.stripTo;
        s.gunTo = s.gunFrom + G / ct;
        s.printFrom = s.gunTo;
        s.printTo = s.printFrom + pt / ct;
    }

    /** How many weapon steps (a mirrored pair is one). */
    static int groups(Seq<FactoryAssembly.Piece> pieces){
        int g = 0;
        for(var pc : pieces) if(pc.kind == 2 && (pc.lag == 0 || g == 0)) g++;
        return g;
    }

    /** When each piece comes off (old) or on (new): the weapons in steps (a mirrored pair together), taken off last
     * fitted first; the cell first off and last on; the feet and body never (the panels and the print do them). */
    static float[] times(Seq<FactoryAssembly.Piece> pieces, boolean off, float constructTime, Stages st){
        float[] at = new float[pieces.size];
        // a spider stands up last, early enough for every pair to land before the unit goes out (an additive
        // reconstructor builds in 600 ticks: 0.975 left only 15), and its cell goes on just before
        // (and a body that is a gun is test-fired after that, its whole fill and flare in time)
        float ct = Math.max(constructTime, 1f), end = 1f;
        boolean fires = false;
        for(var pc : pieces) fires |= pc.kind == 6;
        float ignite = Mathf.clamp(1f - (FactoryAssembly.fillTime + FactoryAssembly.fireHold + 30f) / ct, 0.8f, 0.985f);
        if(fires) end = ignite - 0.01f;
        float unfold = Math.min(unfoldAt, end - 0.005f), cell = Math.min(cellIn, end - 0.03f);
        // (a new spider no longer unfolds its legs inside: no time kept for it - FactoryAssembly.drawSpider)
        IntSeq group = new IntSeq();
        int groups = 0;
        for(int k = 0; k < pieces.size; k++){
            var pc = pieces.get(k);
            if(pc.kind == 2){
                if(pc.lag == 0 || groups == 0) groups++;
                group.add(groups - 1);
            }else group.add(-1);
        }
        for(int k = 0; k < pieces.size; k++){
            var pc = pieces.get(k);
            if(pc.kind == 3) at[k] = off ? cellOut : cell;
            // a spider: the old one folds its legs in before the scan, the new one stands up last
            else if(pc.kind == 5) at[k] = off ? st.foldAt : unfold;
            else if(pc.kind == 6) at[k] = off ? 2f : ignite;
            else if(pc.kind != 2) at[k] = 2f;
            else{
                int g = off ? groups - 1 - group.get(k) : group.get(k);
                float from = off ? st.gunsFrom : st.newFrom, to = off ? st.gunsTo : st.newTo;
                at[k] = (groups <= 1 ? from : from + (to - from) * g / (groups - 1f)) + st.lag * pc.lag;
                // (a new one set before the cell goes on - a spider's comes early)
                if(!off) at[k] = Math.min(at[k], cell - (FactoryAssembly.slideTime + FactoryAssembly.seatTime + 6f) / ct);
            }
        }
        return at;
    }

    public static void install(){
        SpriteMasks.install();
        Events.run(Trigger.draw, ReconAssembly::draw);
        Events.run(Trigger.postDraw, ReconAssembly::restore);
        Events.on(WorldLoadEvent.class, e -> {
            swaps.clear();
            PrintGantry.reprints.clear();
        });
    }

    private static void draw(){
        restore();
        if(Surfaces.live != null) Surfaces.live.beginPieces();
        if(!FactoryAssembly.on() || Vars.state.isMenu() && !MenuWorld.showing()){
            if(swaps.size > 0) swaps.clear();
            PrintGantry.reprints.clear();
            return;
        }
        frame++;
        quiet.clear();
        building = false;
        boolean printer = FactoryAssembly.printer();
        float z = Draw.z();
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f + 64f, hh = Core.camera.height / 2f + 64f;
        BuildScan.factories().each(b -> {
            if(Math.abs(b.x - cx) > hw || Math.abs(b.y - cy) > hh) return;
            // (one the game does not draw - in the fog, never seen - gets nothing either)
            if(b.inFogTo(Vars.player.team()) && !b.wasVisible) return;
            if(b instanceof UnitFactory.UnitFactoryBuild fb){
                var plans = ((UnitFactory)fb.block).plans;
                if(fb.currentPlan >= 0 && fb.currentPlan < plans.size) building = true;
                return;
            }
            if(!(b instanceof Reconstructor.ReconstructorBuild rb) || rb.payload == null || !rb.constructing() || !rb.hasArrived()) return;
            UnitType from = rb.payload.unit.type, to = rb.upgrade(from);
            if(to == null) return;
            float p = Mathf.clamp(rb.progress / ((Reconstructor)rb.block).constructTime);
            if(printer){
                // the printer: the old unit reprinted into the new one under the bar (PrintGantry) - no arms, nothing
                // stripped, carried or welded; the game's blueprint of the new one and its fading old one hidden as here
                FactoryAssembly.framed.add(to.fullIcon);
                quiet.add(rb);
                building = true;
                PrintGantry.recon(rb, from, to, p, frame);
                return;
            }
            Swap sw = swaps.get(rb.id);
            float speed = Math.max(rb.timeScale() * Vars.state.rules.unitBuildSpeed(rb.team), 0.05f);
            // (and the old way switched on or off: laid out again at once, to compare mid-upgrade)
            if(sw == null || sw.build != rb || sw.from != from || sw.to != to || Math.abs(speed - sw.speed) > sw.speed * 0.2f
                || sw.oldSwap != Core.settings.getBool("mshaders-test-oldswap", false)){
                sw = new Swap(rb, from, to, p, speed);
                swaps.put(rb.id, sw);
            }
            sw.seen = frame;
            // (laid by the sprites' boxes on its first frame: again by their pixels, now read)
            if(sw.pending) sw.layPanels(sw.ticks);
            sw.old.step(p);
            sw.nu.step(p);
            sw.old.rot = sw.nu.rot = rb.payload.rotation() - 90f;
            // (the game's print of the new unit: only its blueprint - the empty slot the feet and body are printed into)
            FactoryAssembly.framed.add(to.fullIcon);
            quiet.add(rb);
            building = true;
            Draw.z(zParts);
            drawSwap(sw, p);
        });
        var keys = swaps.keys();
        IntSeq gone = null;
        while(keys.hasNext){
            int key = keys.next();
            if(swaps.get(key).seen != frame){
                if(gone == null) gone = new IntSeq();
                gone.add(key);
            }
        }
        if(gone != null) for(int i = 0; i < gone.size; i++) swaps.remove(gone.get(i));
        PrintGantry.sweep(frame);
        if(building){
            // the game draws the old one (Reconstructor's draw lambda, at Layer.blockOver, alpha 1 - progress /
            // constructTime read when it runs): its progress full just for then - that building's alone (the
            // print it draws next is only a frame anyway, ConstructFx, which ignores progress). And its weld line, swept to and fro across the unit (Drawf.construct, same
            // runnable, after the print: Lines.lineAngleCenter at the current stroke, which it never sets) under our
            // parts: a zero stroke just for then - the welding arm (FactoryAssembly.weld) does that job now
            Draw.draw(Layer.blockOver - 0.001f, ReconAssembly::hideOld);
            Draw.draw(Layer.blockOver + 0.001f, ReconAssembly::restore);
        }
        Draw.reset();
        Draw.z(z);
    }

    static void hideOld(){
        if(savedStroke < 0f){
            savedStroke = Lines.getStroke();
            Lines.stroke(0f);
        }
        if(held.size > 0) return;
        for(var rb : quiet){
            held.add(rb);
            heldProgress.add(rb.progress);
            rb.progress = ((Reconstructor)rb.block).constructTime;
        }
    }

    /** Puts back what hideOld changed. Also run at the start of every draw, after it (postDraw), and by the menu scene
     * when its drawing failed: a throw between the two would otherwise leave a reconstructor finishing at once. */
    static void restore(){
        if(savedStroke >= 0f){
            Lines.stroke(savedStroke);
            savedStroke = -1f;
        }
        for(int i = 0; i < held.size; i++) held.get(i).progress = heldProgress.get(i);
        held.clear();
        heldProgress.clear();
    }

    private static void drawSwap(Swap sw, float p){
        Building b = sw.build;
        // (test: mshaders-test-assemblyshift draws it that far right, out from under the top)
        FactoryAssembly.shift = Core.settings.getInt("mshaders-test-assemblyshift", 0);
        float rot = sw.old.rot, edge = FactoryAssembly.edge(b, sw.from, sw.to);
        var at = sw.at;
        // stripping (0..1 until the print starts), printing (0..1), printed
        float fs = Mathf.clamp((p - at.scanFrom) / (at.stripTo - at.scanFrom));
        boolean printed = p >= at.printTo;
        // (an idle arm may weld the feet and body once they are printed)
        FactoryAssembly.armsBegin(b, rot, b.x + FactoryAssembly.shift, b.y, sw.nu, printed, sw.from);
        // (before the print, an idle arm welds the old body where it stays - the maker: with little of the old one to
        // cut off, an arm went round the same square again and again)
        FactoryAssembly.idleOld = p < at.printFrom && !Core.settings.getBool("mshaders-test-noidleold", false) ? sw : null;
        FactoryAssembly.idleOldP = p;
        if(p >= at.printFrom && !printed) queuePrint(sw, p, rot);
        // (T4, T5: before that, the new weapons one at a time in the middle)
        int gk = sw.gunAt(p);
        if(gk >= 0) queueGunPrint(sw, gk, p, rot);
        // (then the new body's chunks, each where it waits)
        int ck = sw.chunkAt(p);
        if(ck >= 0) queueChunkPrint(sw, ck, p, rot);
        for(int pass = 0; pass < 2; pass++){
            // the new spider's legs, folded, under everything (the print and old body panels still on included),
            // coming in with the print
            if(pass == 0 && p >= at.printFrom){
                float z = Draw.z();
                Draw.z(zLegs);
                for(int k = 0; k < sw.nu.pieces.size; k++){
                    var pc = sw.nu.pieces.get(k);
                    if(pc.kind != 4) continue;
                    // each leg comes in as the line reaches it (the maker: not a faint lump over the bay before that)
                    FactoryAssembly.legLine = printed ? Float.NaN : sw.lineY(p);
                    FactoryAssembly.drawSpider(sw.nu, k, pc, rot, b.x + FactoryAssembly.shift, b.y, 1f, 1f, false);
                    FactoryAssembly.legLine = Float.NaN;
                }
                Draw.z(z);
            }
            var st = sw.old;
            for(int e : st.draw){
                int k = e / 2;
                var pc = st.pieces.get(k);
                boolean outline = e % 2 == 1;
                TextureRegion r = outline ? pc.outline : pc.region;
                if(pc.kind == 5 || pc.kind == 6) continue;
                if(pc.kind == 4){
                    // (folded under the old body, fading as it is stripped)
                    if(pass == 0 && fs < 1f) FactoryAssembly.drawSpider(st, k, pc, rot, b.x + FactoryAssembly.shift, b.y, 1f, 1f - fs, true);
                }else if(pc.kind <= 1){
                    if(p < sw.stripDone) drawStrip(sw, p, pc, r, rot, pass);
                }else if(pc.kind == 3 && sw.cellKeep){
                    // (the cell stays: drawn with the new one's, drawCell)
                }else if(!st.in[k]){
                    if(pass == 0) drawSeated(b, pc, r, rot, outline);
                }else{
                    float age = Time.time - st.since[k];
                    if(pc.kind == 3){
                        if(pass == 0 && age < cellFade) drawCellOut(b, pc, r, rot, age / cellFade);
                    }else if(age < grabTime + pullTime){
                        if((age >= grabTime) == (pass == 1)) drawPulled(sw, k, pc, r, rot, edge, age, outline);
                    }
                }
            }
            st = sw.nu;
            for(int e : st.draw){
                int k = e / 2;
                var pc = st.pieces.get(k);
                boolean outline = e % 2 == 1;
                TextureRegion r = outline ? pc.outline : pc.region;
                if(pc.kind == 5) continue;
                if(pc.kind == 4){
                    continue;
                }
                if(pc.kind <= 1){
                    // (the chunks printed beside the unit: waiting, carried in, on - each of this piece's bits, so the
                    // game's layering holds, outlines and all)
                    if(sw.chunkN > 0 && r != null) drawChunks(sw, p, pc, r, outline, rot, pass);
                    // (being printed: queuePrint; printed: as it is - at the end of the print it looks just the same;
                    // round the chunks' holes, which they fill)
                    if(printed && pass == 0 && r != null){
                        if(sw.holes(pc, r)){
                            for(int q = 0; q < runs.size; q += 4) cropRect(b, pc, r, runs.items[q], runs.items[q + 1], runs.items[q + 2], runs.items[q + 3], 0f, 0f, rot);
                        }else drawSeated(b, pc, r, rot, outline);
                    }
                    continue;
                }
                if(pc.kind == 3 && sw.cellKeep){
                    if(pass == 0) drawCell(sw, k, pc, r, outline, rot);
                    continue;
                }
                // (a printed weapon: printed, carried aside, set down there until its turn to be fitted)
                boolean printedGun = pc.kind == 2 && sw.guns && !Float.isNaN(sw.parkX[k]);
                if(printedGun && !st.in[k]){
                    if(r != null) drawGun(sw, k, pc, r, outline, rot, p, pass);
                    continue;
                }
                if(!st.in[k]) continue;
                boolean carried = pc.kind == 2 && Time.time - st.since[k] < FactoryAssembly.slideTime + FactoryAssembly.seatTime * 0.5f;
                if(carried != (pass == 1)) continue;
                if(printedGun){
                    // fitted from where it was set down
                    v.set(sw.parkX[k], sw.parkY[k]).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                    FactoryAssembly.carryFromX = v.x;
                    FactoryAssembly.carryFromY = v.y;
                }
                FactoryAssembly.drawPiece(st, k, pc, r, outline, rot, edge);
                FactoryAssembly.carryFromX = FactoryAssembly.carryFromY = Float.NaN;
            }
        }
        if(p > at.scanFrom && p < at.scanTo) panelArms(sw, p, rot);
        // the welding arm on the new parts once the panels are done (before, the arms strip, print and weld them)
        if(p >= at.scanTo) FactoryAssembly.weld(sw.nu, rot, edge, b.x + FactoryAssembly.shift, b.y, true);
        FactoryAssembly.drawArms();
        FactoryAssembly.weldFx();
        Draw.color();
    }

    /** The new feet and body being printed, tail to nose, at progress p: each piece (and its outline) as far up as the
     * line and its lip, through the print shader at its own progress, by one runnable at zPrint (the shader can only be
     * set while the sorted batch plays back). Above that the game's blueprint of the new unit shows. Their normal maps:
     * only the cooled part below the hot band. */
    static void queuePrint(Swap sw, float p, float rot){
        Building b = sw.build;
        float Y = sw.lineY(p);
        float z = Draw.z();
        Draw.z(zPrint);
        Draw.color();
        var j = sw.print;
        j.n = 0;
        for(int e : sw.nu.draw){
            var pc = sw.nu.pieces.get(e / 2);
            if(pc.kind > 1) continue;
            TextureRegion r = e % 2 == 1 ? pc.outline : pc.region;
            // (round the chunks printed beside the unit: their place left empty, the blueprint showing, until they
            // are carried in)
            if(sw.holes(pc, r)){
                for(int q = 0; q < runs.size; q += 4) addCut(j, b, pc, r, runs.items[q], runs.items[q + 1], runs.items[q + 2], runs.items[q + 3], Y, 0f, 0f, rot);
            }else addSlice(j, b, r, pc.x, pc.y, pc.flip, Y, rot);
        }
        flushJob(j, b, rot, zPrint);
        Draw.z(z);
    }

    /** The part of piece pc (picture r) inside the rect rx0..rx1, ry0..ry1 (the unit's frame) printed as far up as the
     * line at Y and its lip, drawn moved dx, dy: addSlice for a bit of a piece (a chunk, or round one). The shader's
     * line over the whole piece, as addSlice's; its normal map as there, the printed bit and the cooled bit of it. */
    static void addCut(PrintJob j, Building b, FactoryAssembly.Piece pc, TextureRegion r, float rx0, float rx1, float ry0, float ry1, float Y, float dx, float dy, float rot){
        if(r == null || r.height <= 0) return;
        float lp = lip();
        float wd = r.width * Draw.scl, ht = r.height * Draw.scl;
        float left = pc.x - wd / 2f, bot = pc.y - ht / 2f, top = bot + ht;
        float lo = Math.max(rx0, left), hi = Math.min(rx1, left + wd);
        float ylo = Math.max(ry0, bot), yhi = Math.min(Math.min(ry1, top), Y + lp);
        // (nothing of it yet: the game's blueprint shows there)
        if(hi - lo <= 0.01f || yhi - ylo <= 0.01f) return;
        float f0 = (lo - left) / wd, f1 = (hi - left) / wd;
        // (a mirrored piece: its picture read the other way, drawn with its width turned round as addSlice does)
        if(pc.flip){
            f0 = 1f - f0;
            f1 = 1f - f1;
        }
        float a0 = Math.min(f0, f1), a1 = Math.max(f0, f1), b0 = (ylo - bot) / ht, c = (yhi - bot) / ht;
        float prog = Mathf.clamp((Y - bot) / ht), sw = (hi - lo) * (pc.flip ? -1f : 1f);
        v.set((lo + hi) / 2f + dx, (ylo + yhi) / 2f + dy).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        j.add(r, v.x, v.y, sw, yhi - ylo, a0, a1, b0, c, prog);
        if(Surfaces.live != null) Surfaces.live.coverPart(r, a0, b0, a1, c, v.x, v.y, sw, yhi - ylo, rot);
        // (the cooled metal under the hot band, from where the line really is - addSlice)
        float cool = Math.min(yhi, bot + ht * Mathf.clamp((Y - bot) / ht - Mathf.clamp(0.10f * r.height, 4f, 14f) / r.height));
        if(cool - ylo > 0.01f && Surfaces.live != null){
            w.set((lo + hi) / 2f + dx, (ylo + cool) / 2f + dy).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
            Surfaces.live.unitPiece(r, a0, b0, a1, (cool - bot) / ht, w.x, w.y, sw, cool - ylo, rot);
        }
    }

    /** Chunk c of the new body being printed where it waits beside the unit (T4, T5), bottom to top, each piece's bit
     * of it (outlines too) as the body's print, over the old body (zSide: still there then). */
    static void queueChunkPrint(Swap sw, int c, float p, float rot){
        float z = Draw.z();
        Draw.z(zSide);
        Draw.color();
        var j = sw.print;
        j.n = 0;
        float Y = sw.chunkLine(c, p), dx = sw.chParkX[c] - sw.chX[c], dy = sw.chParkY[c] - sw.chY[c];
        for(int e : sw.nu.draw){
            var pc = sw.nu.pieces.get(e / 2);
            if(pc.kind > 1) continue;
            TextureRegion r = e % 2 == 1 ? pc.outline : pc.region;
            for(int i = 0; i < sw.panels; i++) if(sw.chunkOf[i] == c) addCut(j, sw.build, pc, r, sw.x0[i], sw.x1[i], sw.y0[i], sw.y1[i], Y, dx, dy, rot);
        }
        flushJob(j, sw.build, rot, zSide);
        Draw.z(z);
    }

    /** The new body's chunks (T4, T5), piece pc's bits of them (picture r): nothing until printed; then where each
     * waits (pass 0); carried in (pass 1, over the rest - the gripper takes hold, a flash, then goes with it, as a
     * printed weapon is set down); then on, in its place (pass 0). */
    static void drawChunks(Swap sw, float p, FactoryAssembly.Piece pc, TextureRegion r, boolean outline, float rot, int pass){
        Building b = sw.build;
        for(int c = 0; c < sw.chunkN; c++){
            if(!(p >= sw.cDone[c])) continue;
            float ox = sw.chParkX[c] - sw.chX[c], oy = sw.chParkY[c] - sw.chY[c];
            boolean flash = false;
            if(p < sw.fFrom[c]){
                if(pass != 0) continue;
            }else if(p < sw.fTo[c]){
                if(pass != 1) continue;
                float q = (p - sw.fFrom[c]) / (sw.fTo[c] - sw.fFrom[c]);
                float t = 1f - Interp.smooth.apply(Mathf.clamp((q - gunGrab) / (1f - gunGrab)));
                ox *= t;
                oy *= t;
                float grab = (p - sw.fFrom[c]) * sw.ticks;
                if(!outline && grab < 6f){
                    Draw.mixcol(Color.white, 0.5f * (1f - grab / 6f));
                    flash = true;
                }
            }else{
                if(pass != 0) continue;
                ox = oy = 0f;
            }
            for(int i = 0; i < sw.panels; i++) if(sw.chunkOf[i] == c) cropRect(b, pc, r, sw.x0[i], sw.x1[i], sw.y0[i], sw.y1[i], ox, oy, rot);
            if(flash) Draw.mixcol();
        }
    }

    /** The cell (not the old way): the old one stays in the whole time (the maker: an upgrade, not a new unit from
     * nothing). If the new one is the same picture in the same place it simply is the new one from its time (cellIn);
     * else the old one stays to the very end and the swap is the game's own: the finished unit, drawn by the game the
     * frame the upgrade is done, has the new cell (the maker: "swap it invisibly at the end" - a fade at cellIn was the
     * shape changing on screen, on a body already done and lit). Never dropped in from above. */
    static void drawCell(Swap sw, int k, FactoryAssembly.Piece pc, TextureRegion r, boolean outline, float rot){
        var st = sw.nu;
        Building b = sw.build;
        float q = st.in[k] && sw.cellSame ? 1f : 0f;
        if(q < 1f && k == sw.newCell){
            for(int ok : sw.oldCells){
                var op = sw.old.pieces.get(ok);
                TextureRegion or = outline ? op.outline : op.region;
                if(or != null) drawSeated(b, op, or, rot, outline, 1f - q);
            }
        }
        if(q > 0f && r != null) drawSeated(b, pc, r, rot, outline, q);
    }

    /** One piece's part of a print: region r with its middle at (cx, cy) (the unit's frame), mirrored if flip, as far up
     * as the line at Y (the unit's frame) and its lip; its normal map only the cooled metal below the hot band (noted
     * now, at zPrint - not in the runnable). */
    static void addSlice(PrintJob j, Building b, TextureRegion r, float cx, float cy, boolean flip, float Y, float rot){
        if(r == null || r.height <= 0) return;
        float lp = lip();
        float ht = r.height * Draw.scl, wd = r.width * Draw.scl * (flip ? -1f : 1f), bot = cy - ht / 2f;
        float prog = Mathf.clamp((Y - bot) / ht), c = Mathf.clamp((Y + lp - bot) / ht);
        // (nothing of it yet: the game's blueprint shows there)
        if(c <= 0f) return;
        v.set(cx, bot + c * ht / 2f).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        j.add(r, v.x, v.y, wd, c * ht, c, prog);
        // (the whole printed bit, hot band too: no building map under it)
        if(Surfaces.live != null) Surfaces.live.coverPart(r, 0f, 0f, 1f, c, v.x, v.y, wd, c * ht, rot);
        // (from where the line really is, not prog, which stops at 1: else the top band of a piece the line has
        // passed stayed flat, unlit, until printTo)
        float b1 = Mathf.clamp((Y - bot) / ht - Mathf.clamp(0.10f * r.height, 4f, 14f) / r.height);
        if(b1 > 0f && Surfaces.live != null){
            w.set(cx, bot + b1 * ht / 2f).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
            // (the sprite itself, named, not the print's copy)
            Surfaces.live.unitPiece(r, 0f, 0f, 1f, b1, w.x, w.y, wd, b1 * ht, rot);
        }
    }

    /** The print queued for the sorted batch at z (zPrint, the body's; zSide, beside the unit), on the reconstructor's
     * clock. */
    static void flushJob(PrintJob j, Building b, float rot, float z){
        j.rot = rot;
        if(b instanceof UnitBlock.UnitBuild ub){
            j.speed = ub.speedScl;
            j.time = ub.time;
        }else{
            j.speed = 1f;
            j.time = Time.time;
        }
        // (Draw.draw sets the z and leaves it)
        if(j.n > 0) Draw.draw(z, j);
    }

    /** New weapon k being printed on its own in the middle of the bay (T4, T5), bottom to top, outline first, the same
     * print as the body's; mirrored as it will be fitted, so it is never turned over. The body is not printed yet: the
     * game's blueprint shows under it. */
    static void queueGunPrint(Swap sw, int k, float p, float rot){
        float z = Draw.z();
        // (not the old way: the old body is still there then, the weapon printed over it)
        float zp = sw.oldSwap ? zPrint : zSide;
        Draw.z(zp);
        Draw.color();
        var j = sw.print;
        j.n = 0;
        var pc = sw.nu.pieces.get(k);
        float Y = sw.gunLine(k, p);
        addSlice(j, sw.build, pc.outline, 0f, 0f, pc.flip, Y, rot);
        addSlice(j, sw.build, pc.region, 0f, 0f, pc.flip, Y, rot);
        flushJob(j, sw.build, rot, zp);
        Draw.z(z);
    }

    /** A printed new weapon k until it is fitted (drawPiece then, from its spot): lifted out of the middle once printed
     * (the gripper takes hold - a flash - then carries it, pass 1, over the rest) and set down beside the unit (pass 0),
     * where it waits. */
    static void drawGun(Swap sw, int k, FactoryAssembly.Piece pc, TextureRegion r, boolean outline, float rot, float p, int pass){
        if(p < sw.gDone[k]) return;
        Building b = sw.build;
        float x = sw.parkX[k], y = sw.parkY[k];
        if(p < sw.gPark[k]){
            if(pass != 1) return;
            float q = (p - sw.gDone[k]) / (sw.gPark[k] - sw.gDone[k]);
            float t = Interp.smooth.apply(Mathf.clamp((q - gunGrab) / (1f - gunGrab)));
            x *= t;
            y *= t;
            v.set(x, y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
            float grab = (p - sw.gDone[k]) * sw.ticks;
            Draw.color();
            if(!outline && grab < 6f) Draw.mixcol(Color.white, 0.5f * (1f - grab / 6f));
            FactoryAssembly.rect(r, v.x, v.y, rot, pc, 1f);
            Draw.mixcol();
            return;
        }
        if(pass != 0) return;
        v.set(x, y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        Draw.color();
        FactoryAssembly.rect(r, v.x, v.y, rot, pc, 1f);
    }

    /** One reconstructor's print this frame: its pieces' bottom slices through the unit print shader, each at its own
     * progress, filled anew every frame (nothing made per frame), played back by the sorted batch the same frame. */
    static final class PrintJob implements Runnable{
        TextureRegion[] src = new TextureRegion[8];
        float[] x = new float[8], y = new float[8], w = new float[8], h = new float[8], c = new float[8], prog = new float[8];
        /** the part of the picture drawn: across a0..a1, up b0..c (0..1, 0..1, 0..c for a whole piece) */
        float[] a0 = new float[8], a1 = new float[8], b0 = new float[8];
        /** each slice's tint (rgba8888; the shader's output is times the vertex colour): white, or the team's for a
         * cell the printer prints (PrintGantry) - tintNext, taken by add() */
        int[] tint = new int[8];
        int tintNext = -1;
        final Color tintCol = new Color();
        int n;
        float rot, speed, time;
        /** own: the whole piece as the shader's region - a copy, never one of FactoryAssembly.framed, so it is printed
         * for real (u_frame 0) and the line runs over the whole piece (u_uv, u_uv2); slice: the part drawn */
        final TextureRegion own = new TextureRegion(), slice = new TextureRegion();

        void add(TextureRegion r, float px, float py, float pw, float ph, float pc, float pp){
            add(r, px, py, pw, ph, 0f, 1f, 0f, pc, pp);
        }

        void add(TextureRegion r, float px, float py, float pw, float ph, float pa0, float pa1, float pb0, float pc, float pp){
            if(n == src.length){
                int m = n * 2;
                src = java.util.Arrays.copyOf(src, m);
                x = java.util.Arrays.copyOf(x, m);
                y = java.util.Arrays.copyOf(y, m);
                w = java.util.Arrays.copyOf(w, m);
                h = java.util.Arrays.copyOf(h, m);
                c = java.util.Arrays.copyOf(c, m);
                prog = java.util.Arrays.copyOf(prog, m);
                a0 = java.util.Arrays.copyOf(a0, m);
                a1 = java.util.Arrays.copyOf(a1, m);
                b0 = java.util.Arrays.copyOf(b0, m);
                tint = java.util.Arrays.copyOf(tint, m);
            }
            a0[n] = pa0;
            a1[n] = pa1;
            b0[n] = pb0;
            src[n] = r;
            x[n] = px;
            y[n] = py;
            w[n] = pw;
            h[n] = ph;
            c[n] = pc;
            prog[n] = pp;
            tint[n] = tintNext;
            n++;
        }

        @Override
        public void run(){
            if(n == 0 || !ConstructFx.unitsActive()) return;
            var sh = Shaders.build;
            Draw.shader(sh);
            Draw.color();
            for(int i = 0; i < n; i++){
                TextureRegion r = src[i];
                own.set(r);
                sh.region = own;
                sh.progress = prog[i];
                // (green as Pal.accent: the build look; its alpha the reconstructor's speed - a starved one goes cold)
                sh.color.set(Pal.accent);
                sh.color.a = speed;
                // (the hatch in step with the game's blueprint)
                sh.time = -time / 20f;
                // the bottom c of the picture (v is its top; a bit of it: a0..a1 across, from b0 up); never turned
                // round, so the shader's edges stay right
                slice.set(r);
                slice.v = r.v + (r.v2 - r.v) * (1f - c[i]);
                if(a0[i] != 0f || a1[i] != 1f || b0[i] != 0f){
                    slice.u = r.u + (r.u2 - r.u) * a0[i];
                    slice.u2 = r.u + (r.u2 - r.u) * a1[i];
                    slice.v2 = r.v + (r.v2 - r.v) * (1f - b0[i]);
                }
                Draw.color(tint[i] == -1 ? Color.white : tintCol.set(tint[i]));
                Draw.rect(slice, x[i], y[i], w[i], h[i], rot);
                // (its uniforms are read as it flushes)
                Draw.flush();
            }
            Draw.shader();
            Draw.color();
        }
    }

    /** A piece where it sits on the unit, as it is. */
    static void drawSeated(Building b, FactoryAssembly.Piece pc, TextureRegion r, float rot, boolean outline){
        drawSeated(b, pc, r, rot, outline, 1f);
    }

    /** The same, that faint (a cell fading into the other: drawCell). */
    static void drawSeated(Building b, FactoryAssembly.Piece pc, TextureRegion r, float rot, boolean outline, float alpha){
        v.set(pc.x, pc.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        if(pc.kind == 3 && !outline) Draw.color(b.team.color);
        else Draw.color();
        if(alpha < 1f) Draw.alpha(alpha);
        FactoryAssembly.rect(r, v.x, v.y, rot, pc, 1f);
    }

    /** The old cell going dark, then out. */
    static void drawCellOut(Building b, FactoryAssembly.Piece pc, TextureRegion r, float rot, float q){
        v.set(pc.x, pc.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        Draw.color(tmp.set(b.team.color).lerp(Pal.darkerMetal, Mathf.clamp(q * 2f)), 1f - Mathf.clamp(q * 2f - 1f));
        FactoryAssembly.rect(r, v.x, v.y, rot, pc, 1f);
    }

    /** An old weapon: an arm reaches in from its side, takes hold (a flash) and pulls it out under the top. */
    static void drawPulled(Swap sw, int k, FactoryAssembly.Piece pc, TextureRegion r, float rot, float edge, float age, boolean outline){
        Building b = sw.build;
        v.set(pc.x, pc.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        float sx = v.x, sy = v.y;
        float side = pc.x < 0f || pc.x == 0f && pc.flip ? -1f : 1f;
        w.set(side, 0f).rotate(rot);
        float along = Math.max(edge - ((sx - b.x - FactoryAssembly.shift) * w.x + (sy - b.y) * w.y), 0f);
        float pull = age < grabTime ? 0f : Interp.pow2In.apply(Mathf.clamp((age - grabTime) / pullTime));
        float px = sx + w.x * along * pull, py = sy + w.y * along * pull;
        // the corner arm on its side reaches in, takes it and carries it out
        // (with no arm free - one arm, a mirrored pair - it stays put until the arm is done with the other: holdForArm;
        // it is still in its grab then, so where it sits)
        if(!outline && FactoryAssembly.holdForArm(sw.old, k, FactoryAssembly.job(side, pc.y, px, py, age < grabTime ? age / grabTime : 1f, 0))) age = 0f;
        float grab = age - grabTime;
        Draw.color();
        if(!outline && grab >= 0f && grab < 6f) Draw.mixcol(Color.white, 0.5f * (1f - grab / 6f));
        FactoryAssembly.rect(r, px, py, rot, pc, 1f);
        Draw.mixcol();
    }

    /** A strip turn (q, 0..1 over its window): 0 .. cutEnd the torch cuts round the old panel, the rest the arm lifts it
     * out to under its corner. */
    static final float cutEnd = 0.6f;
    /** A long upgrade (T4, T5: Stages.slow): the arms move at a set pace and the time over goes to the torch (the maker:
     * "the arms move too slowly in T4, T5 - weld longer instead"). A panel lifted out in liftTicks; the cut round it
     * and the weld round a new one go round again and again, a lap each cutLapTicks / weldLapTicks. */
    static final float liftTicks = 30f, cutLapTicks = 90f, weldLapTicks = 110f;
    /** a long upgrade: at most this many laps of the cut round one old panel */
    static final int cutLapsMax = 3;

    /** Where the cut ends in panel i's strip turn (q): cutEnd, or in a long upgrade all but liftTicks of it. */
    static float cutEndOf(Swap sw, int i){
        if(!sw.at.slow) return cutEnd;
        float win = (sw.sTo[i] - sw.sFrom[i]) * sw.ticks;
        return Math.max(cutEnd, 1f - liftTicks / Math.max(win, 1f));
    }

    /** How far out the lifted panel is, u (0..1) of the lift. */
    static float lift(Swap sw, float u){
        return sw.at.slow ? Interp.smooth.apply(u) : Interp.pow2In.apply(u);
    }

    /** How many laps round fit in that many ticks (at least one): only in a long upgrade, else one. */
    static int laps(Swap sw, float ticks, float lap){
        return sw.at.slow ? Math.max(1, Math.round(ticks / lap)) : 1;
    }

    /** Where panel i is, t (0..1) of the way out to under its arm's corner: the offset (the unit's frame) into off. */
    static final Vec2 off = new Vec2();

    static Vec2 away(Swap sw, int i, float t){
        float cx = (sw.x0[i] + sw.x1[i]) / 2f, cy = (sw.y0[i] + sw.y1[i]) / 2f;
        return off.set((sw.outX[i] - cx) * t, (sw.outY[i] - cy) * t);
    }

    /** An old feet or body piece, panel by panel: in place (pass 0) until its panel is cut loose, then lifted out (pass
     * 1); where it is not cut off (the old way: where the old unit has only a scrap - no strip turn), in place until the
     * print line comes to it - not the old way, the line printing over it: above the line and its lip still the old
     * body, below it the new one (the maker: an upgrade, not demolish then build). */
    static void drawStrip(Swap sw, float p, FactoryAssembly.Piece pc, TextureRegion r, float rot, int pass){
        if(r == null) return;
        Building b = sw.build;
        float cap = p < sw.at.printFrom ? -Float.MAX_VALUE : sw.lineY(p) + lip();
        for(int i = 0; i < sw.panels; i++){
            if(!sw.cut[i]){
                if(pass != 0) continue;
                if(sw.oldSwap){
                    if(p < sw.dl[i]) crop(b, pc, r, sw, i, 0f, 0f, rot);
                }else if(cap < sw.y1[i]) cropRect(b, pc, r, sw.x0[i], sw.x1[i], Math.max(sw.y0[i], cap), sw.y1[i], 0f, 0f, rot);
                continue;
            }
            float q = Mathf.clamp((p - sw.sFrom[i]) / (sw.sTo[i] - sw.sFrom[i])), ce = cutEndOf(sw, i);
            if(pass == 0 && q <= ce) crop(b, pc, r, sw, i, 0f, 0f, rot);
            else if(pass == 1 && q > ce && q < 1f){
                away(sw, i, lift(sw, (q - ce) / (1f - ce)));
                crop(b, pc, r, sw, i, off.x, off.y, rot);
            }
        }
    }

    /** The bit of piece pc inside panel i, moved dx along the unit's x. */
    static void crop(Building b, FactoryAssembly.Piece pc, TextureRegion r, Swap sw, int i, float dx, float dy, float rot){
        cropRect(b, pc, r, sw.x0[i], sw.x1[i], sw.y0[i], sw.y1[i], dx, dy, rot);
    }

    /** cropRect's colour, or null for none (white); set and reset round a call */
    static Color cropTint;

    /** The bit of piece pc inside the rect rx0..rx1, ry0..ry1 (the unit's frame), moved dx, dy; its normal map noted. */
    static void cropRect(Building b, FactoryAssembly.Piece pc, TextureRegion r, float rx0, float rx1, float ry0, float ry1, float dx, float dy, float rot){
        float wd = r.width * Draw.scl, ht = r.height * Draw.scl;
        float left = pc.x - wd / 2f, top = pc.y + ht / 2f;
        float lo = Math.max(rx0, left), hi = Math.min(rx1, pc.x + wd / 2f);
        float ylo = Math.max(ry0, pc.y - ht / 2f), yhi = Math.min(ry1, top);
        if(hi - lo <= 0.01f || yhi - ylo <= 0.01f) return;
        float f0 = (lo - left) / wd, f1 = (hi - left) / wd;
        // (a mirrored piece: its picture read the other way)
        if(pc.flip){
            f0 = 1f - f0;
            f1 = 1f - f1;
        }
        cut.set(r);
        cut.u = r.u + (r.u2 - r.u) * f0;
        cut.u2 = r.u + (r.u2 - r.u) * f1;
        cut.v = r.v + (r.v2 - r.v) * (top - yhi) / ht;
        cut.v2 = r.v + (r.v2 - r.v) * (top - ylo) / ht;
        v.set((lo + hi) / 2f + dx, (ylo + yhi) / 2f + dy).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        // (cropTint: the old cell, in the team colour, as the printer leaves it above its bar - PrintGantry)
        if(cropTint != null) Draw.color(cropTint);
        else Draw.color();
        Draw.rect(cut, v.x, v.y, hi - lo, yhi - ylo, rot);
        // its normal map: the same bit, read as the picture is (a mirrored piece: mirrored, so its light turns too)
        if(Surfaces.live != null){
            float a0 = Math.min(f0, f1), a1 = Math.max(f0, f1), b0 = (ylo - (top - ht)) / ht, b1 = (yhi - (top - ht)) / ht;
            Surfaces.live.unitPiece(r, a0, b0, a1, b1, v.x, v.y, (pc.flip ? -1f : 1f) * (hi - lo), yhi - ylo, rot);
        }
    }

    /** The arms in the panel stage (one to four, by corner), each on its own course, the first that fits: stripping its
     * old panel on its turn (the torch round it, then the gripper lifting it out), print head on its share of the line
     * (rastering along the row at the line, as the reconstructor works), welding its new panel round on its turn; else
     * idle (FactoryAssembly). */
    static void panelArms(Swap sw, float p, float rot){
        if(sw.side() && sw.at.gunFrom <= p && p < sw.at.gunTo){
            gunArms(sw, p, rot);
            return;
        }
        float Y = sw.lineY(p);
        for(int j = 0; j < 4; j++){
            if(!sw.armed(j)) continue;
            if(stripArm(sw, p, rot, j)) continue;
            if(chunkArm(sw, p, rot, j)) continue;
            if(sw.pStart[j] <= p && p < sw.pEnd[j] && headArm(sw, rot, j, Y)) continue;
            weldArm(sw, p, rot, j);
        }
    }

    /** The arms while the new weapons are printed (T4, T5): one is print head on the weapon in the middle (rastering
     * along its row at the line, as the body's heads do), then the one that will fit it lifts it out and sets it down
     * beside the unit; the rest idle. */
    static void gunArms(Swap sw, float p, float rot){
        Building b = sw.build;
        for(int o = 0; o < sw.gunN; o++){
            int k = sw.gunOrder[o];
            var pc = sw.nu.pieces.get(k);
            if(sw.gDone[k] <= p && p < sw.gPark[k]){
                // carried: the hand reaches in over the grab, then goes with it
                float q = (p - sw.gDone[k]) / (sw.gPark[k] - sw.gDone[k]);
                float t = Interp.smooth.apply(Mathf.clamp((q - gunGrab) / (1f - gunGrab)));
                v.set(sw.parkX[k] * t, sw.parkY[k] * t).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                FactoryAssembly.jobFor(sw.gCarry[k], v.x, v.y, Mathf.clamp(q / gunGrab), 0);
            }else if(sw.gStart[k] <= p && p < sw.gDone[k]){
                float Y = sw.gunLine(k, p), ht = gunH(pc), yh = Mathf.clamp(Y, -ht / 2f, ht / 2f) - 0.25f;
                gunSpan(pc, yh);
                float period = Math.max(18f, 2f * (gunB - gunA) / headSpeed);
                float time = b instanceof UnitBlock.UnitBuild ub ? ub.time : Time.time;
                float u = time / period;
                float tri = 1f - Math.abs(2f * (u - (float)Math.floor(u)) - 1f);
                v.set(Mathf.lerp(gunA, gunB, Interp.smooth.apply(tri)), yh).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                FactoryAssembly.torchFor(sw.gHead[k], v.x, v.y, headGlow);
            }
        }
        // the new body's chunks, each printed where it waits: its head to and fro along its row at the line (the body's
        // drawn span there, inside the chunk's box; most of the box if that is empty)
        for(int c = 0; c < sw.chunkN; c++){
            if(!(sw.cStart[c] <= p && p < sw.cDone[c])) continue;
            float bx0 = sw.chBox[c * 4], bx1 = sw.chBox[c * 4 + 1];
            float yh = Mathf.clamp(sw.chunkLine(c, p), sw.chBox[c * 4 + 2], sw.chBox[c * 4 + 3]) - 0.25f;
            int k = sw.bin(yh);
            float a = Math.max(sw.rowL[k], bx0), e = Math.min(sw.rowR[k], bx1);
            if(Float.isNaN(sw.rowL[k]) || e <= a){
                float m = (bx0 + bx1) / 2f, h = (bx1 - bx0) * 0.4f;
                a = m - h;
                e = m + h;
            }
            float period = Math.max(18f, 2f * (e - a) / headSpeed);
            float time = b instanceof UnitBlock.UnitBuild ub ? ub.time : Time.time;
            float u = time / period;
            float tri = 1f - Math.abs(2f * (u - (float)Math.floor(u)) - 1f);
            v.set(Mathf.lerp(a, e, Interp.smooth.apply(tri)) + sw.chParkX[c] - sw.chX[c], yh + sw.chParkY[c] - sw.chY[c]).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
            FactoryAssembly.torchFor(sw.cHead[c], v.x, v.y, headGlow);
        }
    }

    /** Arm j on a chunk of the new body it carries (T4, T5): lifting it from where it was printed and setting it in
     * its place (the hand reaches it over the grab, then goes with it), then the torch round it, lap after lap at
     * weldLapTicks, welding it on. False if it has none now. */
    static boolean chunkArm(Swap sw, float p, float rot, int j){
        Building b = sw.build;
        for(int c = 0; c < sw.chunkN; c++){
            if(sw.cCarry[c] != j) continue;
            if(sw.fFrom[c] <= p && p < sw.fTo[c]){
                float q = (p - sw.fFrom[c]) / (sw.fTo[c] - sw.fFrom[c]);
                float t = 1f - Interp.smooth.apply(Mathf.clamp((q - gunGrab) / (1f - gunGrab)));
                v.set(sw.chX[c] + (sw.chParkX[c] - sw.chX[c]) * t, sw.chY[c] + (sw.chParkY[c] - sw.chY[c]) * t).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                FactoryAssembly.jobFor(j, v.x, v.y, Mathf.clamp(q / gunGrab), 0);
                return true;
            }
            if(sw.cwFrom[c] < p && p < sw.cwTo[c]){
                float t = (p - sw.cwFrom[c]) / (sw.cwTo[c] - sw.cwFrom[c]);
                int n = laps(sw, (sw.cwTo[c] - sw.cwFrom[c]) * sw.ticks, weldLapTicks);
                rim(sw.chBox, c, n == 1 ? t : (t * n) % 1f, w);
                v.set(w.x, w.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                FactoryAssembly.torchFor(j, v.x, v.y, Mathf.clamp(t * 12f) * Mathf.clamp((1f - t) * 12f));
                return true;
            }
        }
        return false;
    }

    static float gunA, gunB;

    /** The drawn span of a weapon printed in the middle at height y (its frame): by its pixels, else most of its box;
     * into gunA, gunB. */
    static void gunSpan(FactoryAssembly.Piece pc, float y){
        float wd = gunW(pc), ht = gunH(pc);
        gunA = -wd * 0.4f;
        gunB = wd * 0.4f;
        var m = SpriteMasks.of(pc.region);
        if(m == null) return;
        float rw = pc.region.width * Draw.scl, rh = pc.region.height * Draw.scl;
        int row = (int)((rh / 2f - y) / rh * m.h);
        if(row < 0 || row >= m.h) return;
        int lo = -1, hi = -1;
        for(int i = 0; i < m.w; i++){
            if(m.a[row * m.w + i] <= 0.3f) continue;
            if(lo < 0) lo = i;
            hi = i;
        }
        if(lo < 0) return;
        float a = ((lo + 0.5f) / m.w - 0.5f) * rw, c = ((hi + 0.5f) / m.w - 0.5f) * rw;
        if(pc.flip){
            float t = -a;
            a = -c;
            c = t;
        }
        gunA = a;
        gunB = c;
    }

    static float gunW(FactoryAssembly.Piece pc){
        return Swap.gunW(pc);
    }

    static float gunH(FactoryAssembly.Piece pc){
        return Swap.gunH(pc);
    }

    static boolean stripArm(Swap sw, float p, float rot, int j){
        Building b = sw.build;
        for(int i = 0; i < sw.panels; i++){
            if(sw.arm[i] != j || !sw.cut[i] || !(sw.sFrom[i] < p && p < sw.sTo[i])) continue;
            float q = (p - sw.sFrom[i]) / (sw.sTo[i] - sw.sFrom[i]), ce = cutEndOf(sw, i);
            if(q < ce){
                // round its edge at a steady pace, cutting it loose (a long upgrade: lap after lap)
                float t = q / ce;
                int n = laps(sw, (sw.sTo[i] - sw.sFrom[i]) * sw.ticks * ce, cutLapTicks);
                rim(sw.oldBox, i, n == 1 ? t : (t * n) % 1f, w);
                v.set(w.x, w.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                FactoryAssembly.torchFor(j, v.x, v.y, Mathf.clamp(t * 12f) * Mathf.clamp((1f - t) * 12f));
            }else{
                float cx = (sw.x0[i] + sw.x1[i]) / 2f, cy = (sw.y0[i] + sw.y1[i]) / 2f;
                away(sw, i, lift(sw, (q - ce) / (1f - ce)));
                v.set(cx + off.x, cy + off.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
                FactoryAssembly.jobFor(j, v.x, v.y, 1f, 0);
            }
            return true;
        }
        return false;
    }

    /** Arm j's print head: to and fro along its part of the row at the line (on the hot lip), by the reconstructor's
     * own clock - it stops when the reconstructor does. False if that part is empty or out of reach. */
    static boolean headArm(Swap sw, float rot, int j, float Y){
        Building b = sw.build;
        float yh = Mathf.clamp(Y, sw.yLo, sw.yHi) - 0.25f;
        if(!sw.segment(j, sw.bin(yh), yh)) return false;
        float a = sw.segA, c = sw.segB;
        // (one period for the whole print, mapped onto this row's span: the phase stays put as the rows change)
        float period = sw.headPeriod[j];
        float time = b instanceof UnitBlock.UnitBuild ub ? ub.time : Time.time;
        // (the heads spread over a stroke: two half a stroke apart, as before)
        float u = time / period + sw.headPhase[j];
        float tri = 1f - Math.abs(2f * (u - (float)Math.floor(u)) - 1f);
        v.set(Mathf.lerp(a, c, Interp.smooth.apply(tri)), yh).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
        return FactoryAssembly.torchFor(j, v.x, v.y, headGlow);
    }

    static boolean weldArm(Swap sw, float p, float rot, int j){
        Building b = sw.build;
        for(int i = 0; i < sw.panels; i++){
            if(sw.arm[i] != j || !sw.hasNew[i] || !(sw.wFrom[i] < p && p < sw.wTo[i])) continue;
            // round the printed part on it, once, at a steady pace, welding it on
            float t = (p - sw.wFrom[i]) / (sw.wTo[i] - sw.wFrom[i]);
            int n = laps(sw, (sw.wTo[i] - sw.wFrom[i]) * sw.ticks, weldLapTicks);
            rim(sw.newBox, i, n == 1 ? t : (t * n) % 1f, w);
            v.set(w.x, w.y).rotate(rot).add(b.x + FactoryAssembly.shift, b.y);
            FactoryAssembly.torchFor(j, v.x, v.y, Mathf.clamp(t * 12f) * Mathf.clamp((1f - t) * 12f));
            return true;
        }
        return false;
    }

    /** A point t (0..1) of the way round box i (what the unit has on panel i), a little inside it. */
    static void rim(float[] box, int i, float t, Vec2 out){
        float a = box[i * 4] + 0.3f, c = Math.max(box[i * 4 + 1] - 0.3f, a), d = box[i * 4 + 2] + 0.3f, e = Math.max(box[i * 4 + 3] - 0.3f, d);
        float wd = Math.max(c - a, 0f), ht = Math.max(e - d, 0f), len = 2f * (wd + ht);
        float s = t * len;
        if(s < wd) out.set(a + s, e);
        else if((s -= wd) < ht) out.set(c, e - s);
        else if((s -= ht) < wd) out.set(c - s, d);
        else out.set(a, d + Math.min(s - wd, ht));
    }
}
