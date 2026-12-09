package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.struct.*;

/**
 * The assembly arms' parts as pixel sprites after the game's own (the maker: "redraw the arm sprites based on
 * Mindustry's sprites, with an outline"): drawn from the spider legs and leg bases (spiroct-leg, spiroct-joint,
 * arkyid-leg-base) - flat metal in two or three tones (#989aa4 lit, #6e7080, #565666 shade), facets cut on the
 * diagonal, dark chevrons along the length, octagonal joints - and, as the game does a unit's parts, each with an
 * outline of its own (Pal.darkerMetal, a unit's outlineColor) drawn under all the parts first, so the arm reads as one
 * outlined piece.
 *
 * Painted into pixmaps on first use (on the GL thread), at the game's 4 px a world unit; the arm segments are painted
 * at their own length (cached by length), not stretched.
 */
public class ArmParts{
    static final int outline = rgb(0x565666), shade = rgb(0x6e7080), metal = rgb(0x989aa4), lit = rgb(0xb0b4bf),
        heat = rgb(0xd9784a), heatDark = rgb(0x9a4a35), clear = 0;
    /** the outline's thickness, in pixels (the game's units have 3 at a bigger scale; 2 for parts this small) */
    static final int pad = 2;

    static class Part{
        TextureRegion fill, line;
        /** the fill's size in pixels */
        int w, h;
    }

    /** how big the parts are drawn (a big unit's arms are heavier) */
    static float scale = 1f;
    /** drawing the outlines (first, all parts) or the fills */
    static boolean lines;
    /** The arm being drawn mirrored top to bottom (-1) or not (1); 0 = each part by its own angle. */
    static float armFlip;
    static Part rod, joint, wrist, mount, nozzle, finger;
    static final IntMap<Part> beams = new IntMap<>();
    static boolean tried;

    static int rgb(int c){
        return (c << 8) | 0xff;
    }

    /** Whether the parts are there (painted now if not yet). */
    static boolean ready(){
        if(!tried){
            tried = true;
            try{
                joint = part(octagon(9, true));
                wrist = part(octagon(6, false));
                mount = part(mountPart());
                nozzle = part(nozzlePart());
                finger = part(fingerPart());
                rod = part(rodPart());
            }catch(Throwable t){
                arc.util.Log.err("[mshaders] the assembly arms' parts could not be painted: plain lines instead", t);
                joint = null;
            }
        }
        return joint != null;
    }

    /** An arm segment painted at length len pixels: the upper (thicker) or the forearm. */
    static Part beam(int len, boolean upper){
        len = Mathf.clamp(len, 8, 160);
        int key = len * 2 + (upper ? 1 : 0);
        Part p = beams.get(key);
        if(p == null){
            try{
                p = part(beamPixmap(len, upper ? 7 : 6, upper));
            }catch(Throwable t){
                p = joint;
            }
            beams.put(key, p);
        }
        return p;
    }

    static Part part(Pixmap fill){
        Part p = new Part();
        p.w = fill.width;
        p.h = fill.height;
        Pixmap line = outlineOf(fill);
        p.fill = region(fill);
        p.line = region(line);
        return p;
    }

    static TextureRegion region(Pixmap p){
        Texture t = new Texture(p);
        Texture.TextureFilter f = Core.atlas.white().texture.getMagFilter();
        t.setFilter(f, f);
        p.dispose();
        return new TextureRegion(t);
    }

    /** The outline: every clear pixel within pad of the fill, solid, on a sheet pad bigger each side. */
    static Pixmap outlineOf(Pixmap fill){
        int w = fill.width + pad * 2, h = fill.height + pad * 2;
        Pixmap o = new Pixmap(w, h);
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                boolean near = false;
                for(int dy = -pad; dy <= pad && !near; dy++){
                    for(int dx = -pad; dx <= pad && !near; dx++){
                        if(dx * dx + dy * dy > pad * pad + 1) continue;
                        int fx = x - pad + dx, fy = y - pad + dy;
                        if(fx < 0 || fy < 0 || fx >= fill.width || fy >= fill.height) continue;
                        near = (fill.get(fx, fy) & 0xff) != 0;
                    }
                }
                o.set(x, y, near ? outline : clear);
            }
        }
        return o;
    }

    /** Whether (x, y) is cut off a w x h box with corners chamfered by c. */
    static boolean cut(int x, int y, int w, int h, int c){
        int ex = Math.min(x, w - 1 - x), ey = Math.min(y, h - 1 - y);
        return ex + ey < c;
    }

    /** A segment seen side on, running right: chamfered ends, lit along its upper half and in shade below (cut on the
     * diagonal at the ends, as the game's legs are), a dark groove down the middle, and dark chevrons pointing along
     * it - two on the upper arm, one on the forearm. */
    static Pixmap beamPixmap(int len, int th, boolean upper){
        Pixmap p = new Pixmap(len, th);
        int mid = th / 2;
        for(int y = 0; y < th; y++){
            for(int x = 0; x < len; x++){
                if(cut(x, y, len, th, 2)){
                    p.set(x, y, clear);
                    continue;
                }
                int col = y < mid ? metal : shade;
                // the top edge catches the light
                if(y == 0 || y == 1 && (x < 2 || x > len - 3)) col = lit;
                // the end caps: a facet in shade
                if(x <= 1 || x >= len - 2) col = y < mid ? shade : outline;
                p.set(x, y, col);
            }
        }
        // the groove
        for(int x = 3; x < len - 3; x++) p.set(x, mid, outline);
        // chevrons: ">" pointing along, half a beam tall each side of the groove
        int n = upper ? 2 : 1;
        for(int i = 0; i < n; i++){
            int cx = len * (i + 1) / (n + 1) + 1;
            for(int y = 1; y < th - 1; y++){
                int off = Math.abs(y - mid);
                int x = cx - off;
                if(x > 2 && x < len - 3){
                    p.set(x, y, outline);
                    if(x - 1 > 2) p.set(x - 1, y, y < mid ? shade : outline);
                }
            }
        }
        return p;
    }

    /** The ram alongside the upper arm: a bright polished rod. */
    static Pixmap rodPart(){
        int w = 10, h = 3;
        Pixmap p = new Pixmap(w, h);
        for(int y = 0; y < h; y++) for(int x = 0; x < w; x++) p.set(x, y, y == 0 ? lit : y == 1 ? metal : shade);
        return p;
    }

    /** An octagonal joint, as the game's leg joints: a face lit in the upper left, a dark pin in the middle. */
    static Pixmap octagon(int s, boolean pin){
        Pixmap p = new Pixmap(s, s);
        int c = Math.max(s / 3, 2);
        float m = (s - 1) / 2f;
        for(int y = 0; y < s; y++){
            for(int x = 0; x < s; x++){
                if(cut(x, y, s, s, c)){
                    p.set(x, y, clear);
                    continue;
                }
                float dx = x - m, dy = y - m;
                // (pixmap y runs down: the upper left is dx + dy < 0)
                int col = dx + dy < -0.5f ? metal : shade;
                if(pin && Math.abs(dx) <= 1f && Math.abs(dy) <= 1f) col = outline;
                p.set(x, y, col);
            }
        }
        return p;
    }

    /** The mount on the wall: a chamfered plate like the spiders' leg bases - lit on its upper left, a dark socket
     * and four bolts. */
    static Pixmap mountPart(){
        int s = 12;
        Pixmap p = new Pixmap(s, s);
        for(int y = 0; y < s; y++){
            for(int x = 0; x < s; x++){
                if(cut(x, y, s, s, 3)){
                    p.set(x, y, clear);
                    continue;
                }
                int col = x + y < s - 1 ? lit : x + y < s + 2 ? metal : shade;
                p.set(x, y, col);
            }
        }
        // the socket
        for(int y = 4; y < 8; y++) for(int x = 4; x < 8; x++) if(!cut(x - 4, y - 4, 4, 4, 1)) p.set(x, y, outline);
        int[][] bolts = {{2, 5}, {9, 5}, {5, 2}, {5, 9}};
        for(int[] b : bolts) p.set(b[0], b[1], outline);
        return p;
    }

    /** The welding torch head, pointing right: a chamfered body, a dark band and a tip gone dark from the heat. */
    static Pixmap nozzlePart(){
        int w = 9, h = 5;
        Pixmap p = new Pixmap(w, h);
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                boolean tip = x >= w - 3;
                if(tip && (y == 0 || y == h - 1) || cut(x, y, w, h, 1)){
                    p.set(x, y, clear);
                    continue;
                }
                int col;
                if(tip) col = x == w - 1 ? heatDark : y <= 1 ? heat : heatDark;
                else if(x == w - 4) col = outline;
                else col = y <= 1 ? metal : shade;
                p.set(x, y, col);
            }
        }
        return p;
    }

    /** One finger of the gripper, pointing right: a claw, lit above, in shade below. */
    static Pixmap fingerPart(){
        int w = 6, h = 3;
        Pixmap p = new Pixmap(w, h);
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                if(x == w - 1 && y != 1){
                    p.set(x, y, clear);
                    continue;
                }
                p.set(x, y, y == 0 ? metal : shade);
            }
        }
        return p;
    }

    /** A part laid from (x1, y1) to (x2, y2): its fill over that length, its own thickness across. */
    static void span(Part r, float x1, float y1, float x2, float y2){
        float len = Mathf.dst(x1, y1, x2, y2);
        if(len < 0.01f) return;
        float s = Draw.scl * scale, o = lines ? pad * 2 * s : 0f;
        float a = Mathf.angle(x2 - x1, y2 - y1);
        Draw.rect(lines ? r.line : r.fill, (x1 + x2) / 2f, (y1 + y2) / 2f, len + o, (r.h * s + o) * flip(a), a);
    }

    static void at(Part r, float x, float y, float rot){
        float s = Draw.scl * scale, o = lines ? pad * 2 * s : 0f;
        // (a round part laid at 0 - a joint, the wrist - keeps its lit edge up whichever way the arm is mirrored)
        Draw.rect(lines ? r.line : r.fill, x, y, r.w * s + o, (r.h * s + o) * (rot == 0f ? 1f : flip(rot)), rot);
    }

    /** A part pointing left is mirrored top to bottom (as the game flips a leg on the far side), so its lit edge stays
     * up and the four arms are lit alike. An arm is mirrored as a whole, by the side of the building it stands on
     * (armFlip): part by part, a part swinging past straight up popped over, and an upper arm and its forearm could be
     * lit on opposite edges. */
    static float flip(float angle){
        if(armFlip != 0f) return armFlip;
        return Mathf.cosDeg(angle) < -0.01f ? -1f : 1f;
    }
}
