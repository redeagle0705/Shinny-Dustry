package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.*;
import mindustry.entities.part.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.draw.*;

/**
 * Pieces snapping on (the maker, showing a clip of a factory put together part by part and its gears starting to turn:
 * "this is the animation I meant"). On top of the print (ConstructFx): the print line now lays only a dim frame, and the
 * block's own coloured pieces - the block cut into a grid, one tile a piece (a 1x1 block into four) - drop onto it one
 * by one just behind the line, row by row from the bottom, with a little bounce, a squash and a puff of dust where they
 * land. Breaking lifts them off again as the line sinks. When the last piece is in and the block is done: a flash, a
 * ring thrown out from its edges, dust, and a bright band running up it - switched on.
 *
 * Client-side drawing only: what is placed is worked out from the site's progress each frame, the moment a piece came
 * in from the game clock (a pause holds it all). Sites first seen part done (joining, scrolling to them) start with what
 * is already below the line in place.
 */
public class Assembly{
    public static final String setting = "mshaders-construct-assemble";
    static final float dropTime = 16f, liftTime = 14f, puffTime = 14f, finishTime = 44f, fall = 7f;
    static final IntMap<State> states = new IntMap<>();
    static final Seq<Finish> finishes = new Seq<>();
    static final IntSeq gone = new IntSeq();
    static final TextureRegion part = new TextureRegion();
    static final Color tmp = new Color();
    static final Color dust = new Color(0.74f, 0.71f, 0.66f, 1f);
    /** Each block icon layer: -1 the only layer of its block, 0 the base of a block with parts on it, 1.. a part. */
    static ObjectIntMap<TextureRegion> icons;
    static int frame;
    public static int drawnSites, droppingPieces;
    /** While a site's pieces are drawn (drawSite): the block they are of, for their normal maps (Surfaces.piece); null otherwise. */
    static Block recordFor;
    /** A sprite of the same size whose map stands in for a piece's own (a turret's -preview: its body). */
    static TextureRegion recordFallback;
    /** While Assembly draws a blueprint over pieces already landed: only its dashed outline (ConstructFx, u_rimonly). */
    static boolean rimOnly;

    static class State{
        final ConstructBlock.ConstructBuild build;
        final Block block;
        final int n, groups, parts;
        final DrawTurret turret;
        final boolean[] in;
        final float[] at;
        float lastProgress;
        int seen;

        State(ConstructBlock.ConstructBuild cb){
            build = cb;
            block = cb.current;
            n = block.size <= 1 ? 2 : block.size;
            groups = split(block) ? 2 : 1;
            turret = partsOf(block);
            parts = turret == null ? 0 : turret.parts.size;
            in = new boolean[n * n * groups + parts];
            at = new float[in.length];
            for(int k = 0; k < in.length; k++){
                in[k] = cb.progress >= pieceAt(k);
                at[k] = -1000f;
            }
            lastProgress = cb.progress;
        }

        /**
         * The progress at which piece k comes in. Cells: group 0 the base (or the whole block), group 1 what sits on it.
         * A turret with separate parts (scatter, salvo, duo, cyclone - the maker: "the main part first, then the parts one
         * by one"): base over the first half, its main body over the third quarter, then each part whole, one after another.
         */
        float pieceAt(int k){
            int cells = n * n;
            if(k >= cells * groups) return 0.75f + 0.25f * ((k - cells * groups) + 0.35f) / parts;
            int g = k / cells, c = k % cells;
            float t = threshold(c % n, c / n, n);
            if(groups == 1) return t;
            if(g == 0) return t * 0.5f;
            return parts > 0 ? 0.5f + 0.25f * t : 0.5f + 0.5f * t;
        }
    }

    /** A turret whose head is put together from separate parts, or null. */
    static DrawTurret partsOf(Block b){
        return b instanceof Turret t && t.drawer instanceof DrawTurret dt && dt.parts.size > 0 && iconsOf(b).length > 1 ? dt : null;
    }

    static class Finish{
        float x, y, time, rotdeg;
        Block block;
    }

    static boolean on(){
        return Core.settings.getBool(setting, true) && ConstructFx.blocksActive();
    }

    public static boolean install(){
        try{
            Events.run(Trigger.draw, Assembly::draw);
            Events.on(WorldLoadEvent.class, e -> {
                states.clear();
                finishes.clear();
            });
            return true;
        }catch(Throwable t){
            Log.err("[mshaders] pieces snapping on are left out", t);
            return false;
        }
    }

/** The progress at which piece (i, j) - column i, row j from the bottom - comes in: just behind the line, staggered along the row. */
    static float threshold(int i, int j, int n){
        float stagger = ((i * 5 + j * 3) % n) / (float)n;
        return (j + 0.5f + 0.3f * stagger) / n;
    }

    /**
     * Blocks with parts on a base - a turret's head on its stand, a drill's rotor and top, a crafter's top over its
     * bottom (the maker: "build the base first, then the turning part, 50/50"): the base is put up over the first half,
     * the rest over the second.
     */
    static boolean split(Block b){
        return iconsOf(b).length > 1;
    }

    /** Where the beam head's line is: on the half being built. */
    static float headProgress(Block b, float p){
        if(!on() || !split(b)) return p;
        if(p < 0.5f) return p * 2f;
        if(partsOf(b) == null) return p * 2f - 1f;
        return p < 0.75f ? (p - 0.5f) * 4f : (p - 0.75f) * 4f;
    }

    /** The progress layer region is printed at: its own half. */
    static float layerProgress(TextureRegion region, float p){
        int layer = icons == null ? -1 : icons.get(region, -1);
        if(layer < 0) return p;
        // (2: the head of a turret with parts - its frame laid while its main body goes on)
        return layer == 0 ? Mathf.clamp(p * 2f) : layer == 2 ? Mathf.clamp((p - 0.5f) * 4f) : Mathf.clamp(p * 2f - 1f);
    }

    /**
     * Whether the block-build shader is now drawing a construction site's own icon, so it should print only the dim
     * frame: ConstructBuild sets time = Time.time and one of the block's generated icons. (BlockProducer and Accelerator
     * use their own clocks, UnitAssembler a unit's icon - they keep the full print, having no pieces dropped on.)
     */
    static boolean frameFor(TextureRegion region, float time){
        if(region == null || time != Time.time || !on()) return false;
        if(icons == null){
            var map = new ObjectIntMap<TextureRegion>();
            for(Block b : Vars.content.blocks()){
                // (a block of another mod with an icon missing: this list is made of all blocks, so it stopped the game as
                // soon as anything at all was built)
                TextureRegion[] layers = iconsOf(b);
                for(int l = 0; l < layers.length; l++){
                    int code = layers.length == 1 ? -1 : l == 0 ? 0 : partsOf(b) != null ? 2 : 1;
                    // (a region shared by blocks - the stands of turrets - keeps the highest meaning)
                    map.put(layers[l], Math.max(code, map.get(layers[l], -1)));
                }
            }
            icons = map;
        }
        return icons.containsKey(region);
    }

    private static void draw(){
        if(Surfaces.live != null) Surfaces.live.beginPieces();
        if(!on() || Vars.state.isMenu() && !MenuWorld.showing()){
            if(states.size > 0) states.clear();
            finishes.clear();
            return;
        }
        frame++;
        drawnSites = 0;
        droppingPieces = 0;
        float z = Draw.z();
        Draw.z(Layer.blockBuilding + 0.5f);
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f + 48f, hh = Core.camera.height / 2f + 48f;
        BuildScan.sites().each(b -> {
            if(!(b instanceof ConstructBlock.ConstructBuild cb) || cb.current == null || cb.current == Blocks.air || iconsOf(cb.current).length == 0) return;
            if(Math.abs(cb.x - cx) > hw || Math.abs(cb.y - cy) > hh) return;
            State st = states.get(cb.id);
            if(st == null || st.build != cb || st.block != cb.current){
                st = new State(cb);
                states.put(cb.id, st);
            }
            st.seen = frame;
            for(int k = 0; k < st.in.length; k++){
                boolean want = cb.progress >= st.pieceAt(k);
                if(want != st.in[k]){
                    st.in[k] = want;
                    st.at[k] = Time.time;
                }
            }
            st.lastProgress = cb.progress;
            drawnSites++;
            drawSite(st);
        });

        // sites gone since the last frame: those that became their block get their moment
        gone.clear();
        var keys = states.keys();
        while(keys.hasNext){
            int key = keys.next();
            if(states.get(key).seen != frame) gone.add(key);
        }
        for(int i = 0; i < gone.size; i++){
            State st = states.remove(gone.get(i));
            if(st == null || st.build.tile == null) continue;
            Building now = st.build.tile.build;
            if(now != null && now != st.build && now.block == st.block && st.lastProgress > 0.5f){
                Finish f = new Finish();
                f.x = now.x;
                f.y = now.y;
                f.rotdeg = now.rotdeg();
                f.block = st.block;
                f.time = Time.time;
                finishes.add(f);
            }
        }
        for(int i = finishes.size - 1; i >= 0; i--){
            Finish f = finishes.get(i);
            float p = (Time.time - f.time) / finishTime;
            if(p >= 1f || p < 0f){
                finishes.remove(i);
                continue;
            }
            drawFinish(f, p);
        }
        Draw.mixcol();
        Draw.blend(Blending.normal);
        Draw.reset();
        Draw.z(z);
    }

    private static final TextureRegion[] none = {};

    /** The icons of a block; none if any of them is missing. */
    static TextureRegion[] iconsOf(Block b){
        try{
            TextureRegion[] layers = b.getGeneratedIcons();
            if(layers == null) return none;
            for(TextureRegion r : layers) if(r == null) return none;
            return layers;
        }catch(Throwable t){
            return none;
        }
    }

    /** The rotation the game draws layer l of a block at (ConstructBuild.draw). */
    static float layerRot(Block block, int l, float rotdeg){
        boolean noRot = block.regionRotated1 == -1 && block.regionRotated2 == -1;
        return block.rotate && (noRot || block.regionRotated1 == l || block.regionRotated2 == l) ? rotdeg + block.visualRotationOffset : 0f;
    }

    /**
     * Draw the part of layer r that shows over the world-space fraction [fx0, fx1] x [fy0, fy1] of the block's
     * footprint (0, 0 = bottom left on screen), with the layer turned by rot as the game draws it; moved by (ox, oy),
     * scaled by (sx, sy) round its own middle.
     */
    static void drawPart(TextureRegion r, float x, float y, float rot, float fx0, float fy0, float fx1, float fy1, float ox, float oy, float sx, float sy){
        float wl = r.width * Draw.scl, hl = r.height * Draw.scl;
        // world fraction -> icon fraction (icon a to the right, b up), undoing the turn
        int q = Mathf.mod(Math.round(rot / 90f), 4);
        float a0, b0, a1, b1;
        switch(q){
            case 1 -> { a0 = fy0; a1 = fy1; b0 = 1f - fx1; b1 = 1f - fx0; }
            case 2 -> { a0 = 1f - fx1; a1 = 1f - fx0; b0 = 1f - fy1; b1 = 1f - fy0; }
            case 3 -> { a0 = 1f - fy1; a1 = 1f - fy0; b0 = fx0; b1 = fx1; }
            default -> { a0 = fx0; a1 = fx1; b0 = fy0; b1 = fy1; }
        }
        float du = r.u2 - r.u, dv = r.v2 - r.v;
        part.texture = r.texture;
        part.u = r.u + du * a0;
        part.u2 = r.u + du * a1;
        // (v is the image's top)
        part.v = r.v2 - dv * b1;
        part.v2 = r.v2 - dv * b0;
        float mx = x - wl / 2f + wl * (fx0 + fx1) / 2f, my = y - hl / 2f + hl * (fy0 + fy1) / 2f;
        Draw.rect(part, mx + ox, my + oy, (a1 - a0) * wl * sx, (b1 - b0) * hl * sy, rot);
        // (and its normal map, the same part of it, for the lighting: as the finished block)
        if(recordFor != null && Surfaces.live != null){
            Surfaces.live.piece(recordFor, r, recordFallback, a0, b0, a1, b1, mx + ox, my + oy, (a1 - a0) * wl * sx, (b1 - b0) * hl * sy, rot);
        }
    }

    // how a piece is now: set by anim()
    static float aox, aoy, asx, asy, aalpha, aflash, aland;
    static Color amix;

    /** Where piece k is in its coming in (or going off): false when it is not to be drawn. */
    static boolean anim(State st, int k, float cs, float px, float py, boolean shadow){
        float age = Time.time - st.at[k];
        aox = 0f; aoy = 0f; asx = 1f; asy = 1f; aalpha = 1f; aflash = 0f; amix = Color.white;
        aland = st.in[k] ? age - dropTime : -1f;
        if(st.in[k]){
            if(age < dropTime){
                // falling in: gravity, then a little bounce; its shadow growing under it
                float p = age / dropTime;
                float drop = p < 0.62f ? 1f - (p / 0.62f) * (p / 0.62f) : 0.16f * Mathf.slope((p - 0.62f) / 0.38f);
                aoy = fall * drop;
                aalpha = Mathf.clamp(p * 4f);
                droppingPieces++;
                if(shadow){
                    Draw.color(0f, 0f, 0f, 0.28f * Mathf.clamp(p * 1.5f));
                    Fill.rect(px, py, cs * (0.7f + 0.3f * p), cs * (0.7f + 0.3f * p));
                }
            }else if(age - dropTime < 6f){
                // squash as it lands, a white flash
                float s = 1f - (age - dropTime) / 6f;
                asx = 1f + 0.10f * s;
                asy = 1f - 0.10f * s;
                aoy = -cs * 0.05f * s;
                aflash = 0.65f * s;
            }
            return true;
        }
        if(age >= liftTime) return false;
        // lifted off as the block is broken: up, turning red, fading
        float q = age / liftTime;
        aoy = 5f * Interp.pow2Out.apply(q);
        asx = asy = 1f - 0.25f * q;
        aalpha = 1f - q;
        aflash = 0.5f * q;
        amix = Pal.remove;
        return true;
    }

    static void puff(float px, float py, float w){
        if(aland < 0f || aland >= puffTime) return;
        float q = aland / puffTime;
        Draw.color(dust, 0.55f * (1f - q));
        for(int s = -1; s <= 1; s += 2){
            Fill.circle(px + s * w * (0.45f + 0.45f * Interp.pow2Out.apply(q)), py - w / 2f + 0.8f + 1.4f * q, 0.7f + 1.6f * q);
        }
    }

    private static void drawSite(State st){
        recordFor = st.block;
        try{
            drawSiteNow(st);
        }finally{
            recordFor = null;
            recordFallback = null;
        }
    }

    private static void drawSiteNow(State st){
        var cb = st.build;
        Block block = st.block;
        int n = st.n, cells = n * n;
        float side = block.size * Vars.tilesize, cs = side / n;
        float rotdeg = cb.rotdeg();
        TextureRegion[] layers = block.getGeneratedIcons();
        // a turret's head turned as the game draws the site's icon - and as the turret will face when done: v8 turrets
        // start facing the way they were placed (Turret.placeEnded: rotation = rotdeg) (the maker: "the turn isn't applied")
        float headRot = layerRot(block, layers.length > 1 ? 1 : 0, rotdeg);

        // once the base is up, the yellow light takes the shape of what goes on it - the turret, facing as it will
        // (the maker: "after the base is in, show the turret in that yellow light"); the pieces land over it
        if(st.groups > 1 && cb.constructColor < 0.5f){
            float show = Mathf.clamp((cb.progress - 0.42f) / 0.08f);
            if(show > 0f) drawGhost(st, layers, rotdeg, headRot, show);
        }

        // a turret's parts: those that sit under its body first, then the cells, then the rest of the parts
        for(int pass = 0; pass < 3; pass++){
            if(pass != 1){
                if(st.turret == null) continue;
                for(int pi = 0; pi < st.parts; pi++){
                    DrawPart part = st.turret.parts.get(pi);
                    if(part.under != (pass == 0)) continue;
                    int k = cells * st.groups + pi;
                    if(!anim(st, k, cs, cb.x, cb.y, false)) continue;
                    Draw.color(1f, 1f, 1f, aalpha);
                    if(aflash > 0f) Draw.mixcol(tmp.set(amix), aflash);
                    // (at rest, facing as the head is drawn)
                    part.draw(DrawPart.params.set(0f, 0f, 0f, 0f, 0f, 0f, cb.x + aox, cb.y + aoy, headRot + 90f));
                    if(aalpha >= 0.5f && Surfaces.live != null) Surfaces.live.catchPart(block, part, cb.x + aox, cb.y + aoy, headRot + 90f);
                    Draw.mixcol();
                    puff(cb.x, cb.y, cs);
                }
                continue;
            }
            for(int k = 0; k < cells * st.groups; k++){
                int g = k / cells, c = k % cells, i = c % n, j = c / n;
                float fx0 = i / (float)n, fy0 = j / (float)n, fx1 = (i + 1f) / n, fy1 = (j + 1f) / n;
                float px = cb.x - side / 2f + (i + 0.5f) * cs, py = cb.y - side / 2f + (j + 0.5f) * cs;
                if(!anim(st, k, cs, px, py, true)) continue;

                Draw.color(1f, 1f, 1f, aalpha);
                if(aflash > 0f) Draw.mixcol(tmp.set(amix), aflash);
                if(g == 1 && st.turret != null){
                    // the turret's main body on its own (its outline under it), without the parts
                    recordFallback = null;
                    if(st.turret.outline != null && st.turret.outline.found()) drawPart(st.turret.outline, cb.x, cb.y, headRot, fx0, fy0, fx1, fy1, aox, aoy, asx, asy);
                    recordFallback = block.region;
                    if(block.region != null && block.region.found()) drawPart(block.region, cb.x, cb.y, headRot, fx0, fy0, fx1, fy1, aox, aoy, asx, asy);
                }else{
                    // (group 0: the base - or the whole block; group 1: what sits on it)
                    int l0 = st.groups == 1 ? 0 : g == 0 ? 0 : 1, l1 = st.groups == 1 || g == 1 ? layers.length : 1;
                    recordFallback = block.region;
                    for(int l = l0; l < l1; l++){
                        TextureRegion r = layers[l];
                        if(r == null || !r.found()) continue;
                        drawPart(r, cb.x, cb.y, layerRot(block, l, rotdeg), fx0, fy0, fx1, fy1, aox, aoy, asx, asy);
                    }
                }
                Draw.mixcol();
                puff(px, py, cs);
            }
        }
        Draw.color();
    }

    /**
     * Once the base is up, the build blueprint (the yellow dashed outline over a dark hatch) shows what goes on it - the
     * turret, facing as it will - in the spots its pieces have not come to yet (the maker: "this yellow light, showing
     * the turret after the base is in"). The game's own blueprint of the head is there in the first half, but in the
     * second it sits under the base pieces' lit copies (Surfaces draws those at Layer.turret - 1), so it is drawn again
     * here, over them, with the same shader at no progress. No normal maps.
     */
    private static void drawGhost(State st, TextureRegion[] layers, float rotdeg, float headRot, float show){
        var shader = Shaders.blockbuild;
        if(shader == null) return;
        var cb = st.build;
        Block block = st.block;
        int n = st.n, cells = n * n;
        boolean any = false, partsLeft = false;
        for(int c = 0; c < cells && !any; c++) any = !st.in[cells + c];
        for(int pi = 0; pi < st.parts && !partsLeft; pi++) partsLeft = !st.in[cells * st.groups + pi];
        if(!any && !partsLeft) return;
        boolean rims = partsLeft;
        Runnable body = () -> {
            Block keep = recordFor;
            recordFor = null;
            Draw.shader(shader);
            Draw.color(Pal.accent, show);
            for(int l = 1; l < layers.length; l++){
                TextureRegion r = layers[l];
                if(r == null || !r.found()) continue;
                shader.region = r;
                shader.time = Time.time;
                shader.alpha = 1f;
                shader.progress = 0.001f;
                float rot = st.turret != null ? headRot : layerRot(block, l, rotdeg);
                // the cells still to come: the whole blueprint; those in, while a turret part is still to come: its outline
                for(int pass = 0; pass < (rims ? 2 : 1); pass++){
                    rimOnly = pass == 1;
                    for(int c = 0; c < cells; c++){
                        if(st.in[cells + c] != rimOnly) continue;
                        int i = c % n, j = c / n;
                        drawPart(r, cb.x, cb.y, rot, i / (float)n, j / (float)n, (i + 1f) / n, (j + 1f) / n, 0f, 0f, 1f, 1f);
                    }
                    Draw.flush();
                }
                rimOnly = false;
            }
            Draw.shader();
            Draw.color();
            recordFor = keep;
        };
        // (kept by the sorting brush for its layer, drawn when that layer comes)
        float z = Draw.z();
        Draw.draw(Layer.turret - 0.85f, body);
        Draw.z(z);
    }

    private static void drawFinish(Finish f, float p){
        Block block = f.block;
        TextureRegion[] layers = block.getGeneratedIcons();
        float side = block.size * Vars.tilesize, half = side / 2f;

        // a flash over the whole block
        Draw.blend(Blending.additive);
        float fl = (1f - p) * (1f - p);
        Draw.color(1f, 1f, 1f, 0.38f * fl);
        Draw.mixcol(Color.white, 1f);
        for(int l = 0; l < layers.length; l++){
            TextureRegion r = layers[l];
            if(r == null || !r.found()) continue;
            Draw.rect(r, f.x, f.y, layerRot(block, l, f.rotdeg));
        }
        // switched on: a bright band running up it
        float sp = Mathf.clamp((p - 0.12f) / 0.55f);
        if(sp > 0f && sp < 1f){
            float c = -0.15f + 1.3f * sp, w = 0.13f;
            float y0 = Mathf.clamp(c - w), y1 = Mathf.clamp(c + w);
            if(y1 > y0){
                Draw.color(tmp.set(Pal.accent).lerp(Color.white, 0.5f), 0.75f * Mathf.slope(sp));
                Draw.mixcol(tmp, 1f);
                for(int l = 0; l < layers.length; l++){
                    TextureRegion r = layers[l];
                    if(r == null || !r.found()) continue;
                    drawPart(r, f.x, f.y, layerRot(block, l, f.rotdeg), 0f, y0, 1f, y1, 0f, 0f, 1f, 1f);
                }
            }
        }
        Draw.mixcol();
        Draw.blend(Blending.normal);

        // a ring thrown out from its edges
        float rr = half + 1f + 9f * Interp.pow3Out.apply(p);
        Lines.stroke(2.2f * (1f - p));
        Draw.color(Pal.accent, 0.9f * (1f - p));
        Lines.rect(f.x - rr, f.y - rr, rr * 2f, rr * 2f);

        // dust round its foot
        Draw.color(dust, 0.5f * (1f - p));
        int puffs = 6 + block.size * 2;
        for(int i = 0; i < puffs; i++){
            float ang = i * 360f / puffs + Mathf.randomSeed(i * 31L + block.id, -12f, 12f);
            float d = half * 0.85f + (4f + block.size) * Interp.pow2Out.apply(p);
            Fill.circle(f.x + Angles.trnsx(ang, d), f.y + Angles.trnsy(ang, d), 0.8f + 2.4f * p);
        }
        Draw.color();

        if(Vars.renderer.lights instanceof LightTap tap){
            tap.addAt(f.x, f.y, side + 14f, Pal.accent, 0.5f * (1f - p), 0f);
        }
    }
}
