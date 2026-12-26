package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.draw.*;

import java.nio.*;

/**
 * Liquid behind glass: the window of a conduit, of a liquid router or tank, of a factory that shows its liquid
 * (slag heater, melter), and of a liquid turret's head (wave, tsunami) - one look for all of them ("one glass and
 * liquid effect, used by all").
 *
 * The game shows the liquid in these as a flat colour (or its liquid animation) seen through a gap in the sprite laid
 * over it, with a few white strokes painted on as the shine of the glass. Here every such window is drawn once more,
 * over what the game drew, through a shader (mshaders-glass.frag):
 *   - the liquid: moving along the pipe, slowly turning in a tank, by what kind of liquid it is - hot ones glow in
 *     seams, cold ones glitter, thick ones move slowly with an oily sheen, gases drift in wisps; seen through curved
 *     glass, so it is bent towards the rim; how full it is shows as the liquid drawing back from the rim;
 *   - the glass: a brighter rim, and a highlight on the side towards the sun that slides as the view moves, in place
 *     of the painted strokes;
 *   - in a turret's head the liquid lags when the head turns and slops back, and every shot sets it rippling.
 *
 * Where the window is comes from the game's own sprites (read once, when the first world is shown): the parts of
 * the liquid's shape that the sprite over it leaves open. Each window is kept as a small picture (Shape):
 *   alpha = how open (the glass's own half-clear pixels count half), blue = how near the rim (0 middle, 1 rim),
 *   red, green = which way the liquid runs there (a conduit only; 0.5 = nowhere).
 * Drawn before the shading of the blocks (the normal maps lie over it like over any block), and for turret heads
 * before theirs.
 */
public class Glass{
    /** A window: its picture in the sheet and how large it is drawn (world units). */
    private static class Shape{
        TextureRegion region;
        /** where in the sheet, pixels (the region is made once the sheet is a texture) */
        int sx, sy, pw, ph;
        float w, h;
        /** a factory: its liquids, in the order they lie over each other (null for anything else) */
        Pour[] liquids;
        /** only the glass goes over the block (a dome): what is behind it is drawn by the block itself, and UnderGlass */
        boolean dome;
    }

    /** One liquid a factory shows: which (null: the one it holds), and how strongly. */
    private record Pour(Liquid liquid, float alpha){}

    /**
     * Factories with domed glass and something moving under it - bubbles, an arc, a crucible's flame - or no liquid at
     * all. The maker: a window whose painted shine is only straight diagonal lines is flat glass and stays as painted
     * (cryofluid mixer); one whose shine curves round is domed, and gets the glass, "with no liquid too".
     */
    private static final ObjectSet<String> domes = ObjectSet.with("silicon-arc-furnace", "electrolyzer", "atmospheric-concentrator",
        "oxidation-chamber", "carbide-crucible", "silicon-crucible", "surge-crucible", "cyanogen-synthesizer",
        "neoplasia-reactor");
    /** Of these, the ones with glass over the middle only, and how far out it reaches (sprite pixels): the neoplasia reactor's
     * four outer openings have no shine painted, they are plain holes. What is under this glass is no liquid of the game's
     * (a still piece lies over it there), so the liquid stays as the game draws it. */
    private static final ObjectMap<String, Integer> middleOnly = ObjectMap.of("neoplasia-reactor", 14);

    private static final int sheetSize = 1024, room = 256;
    /** A conduit's shapes: blendbits 0..4; then the same with the front capped, with the back capped, with both. */
    private static final int shapesPerCap = 5;
    /** Kinds, as the shader reads them (flags, low two bits). */
    private static final int pipe = 0, tank = 1, turret = 2;
    /** Flags beside the kind: only the glass (nothing behind it covered), only the liquid (the glass comes later). */
    private static final int glassOnly = 16, liquidOnly = 32, faintLine = 64;

    private static boolean built, failed;
    private static Pixmap sheet;
    private static Texture texture;
    private static int packX = 1, packY = 1, rowTall;
    private static final ObjectMap<Block, Shape[]> shapes = new ObjectMap<>();
    // (the same, by block id: looked up for every building in view each frame, where the map's hashing showed)
    private static Shape[][] shapesById = new Shape[0][];

    private static Shader shader;
    private static final Blending over = new Blending(Gl.one, Gl.oneMinusSrcAlpha, Gl.one, Gl.oneMinusSrcAlpha);
    private static final Seq<Building> heads = new Seq<>();
    /** Conduits drawn this frame whose end cap is to go over their liquid (drawBlocks). */
    private static final Seq<Conduit.ConduitBuild> capped = new Seq<>();
    private static final float[] glintPos = new float[48], glintCol = new float[48];    private static int drawnBlocks, drawnHeads, lastHeads;

    // the turret being drawn (read by the shader's apply()): its middle, how far its liquid has slopped (world units), how hard it ripples
    private static float centerX, centerY, sloshX, sloshY, ripple;

    /** How the liquid in each turret head moves: x, y, speed x, speed y, last rotation, last heat, ripple. */
    private static final ObjectMap<Building, float[]> sloshes = new ObjectMap<>();
    private static long lastSweep;

    private static final Runnable blockPass = Clock.timed("glass", Glass::drawBlocks), headPass = Clock.timed("glass", Glass::drawHeads);

    public static void init(){
        Events.run(Trigger.update, () -> {
            if(!built && !failed && ShaderMod.inWorld() && on()) build();
        });
        Events.run(Trigger.draw, Glass::queue);
        Events.on(WorldLoadEvent.class, e -> sloshes.clear());
    }

    static boolean on(){
        return Core.settings.getBool(ShaderMod.glassOn, true);
    }

    /** How many windows were drawn last frame (for the test report): blocks, turret heads. */
    static String status(){
        if(failed) return "unavailable";
        if(!built) return "not built";
        return drawnBlocks + " block(s), " + lastHeads + " head(s), " + shapes.size + " kind(s)";
    }

    private static void queue(){
        drawnBlocks = 0;
        // (heads: counted as they are drawn - here, by the turrets' own drawers or the pass - and reported the frame after)
        lastHeads = drawnHeads;
        drawnHeads = 0;
        if(!built || shader == null || !on() || !ShaderMod.inWorld() || Vars.world == null || Vars.renderer.pixelate) return;
        // right after the buildings and before their cracks (Layer.blockCracks) and what is laid over blocks (HitHeat,
        // Beams at Layer.blockOver): drawn later, it hid all of those inside the window; still before the shading of
        // the normal maps (Layer.turret - 1, Scene.shapePass)
        Draw.draw(Layer.blockCracks - 0.05f, blockPass);
        // after the turret heads (Layer.turret), before their shading (Layer.turret + 0.05, Scene.headPass)
        Draw.draw(Layer.turret + 0.02f, headPass);
    }

    // ---------------------------------------------------------------------------------------------------- drawing

    private static void begin(){
        Draw.flush();
        Draw.sort(false);
        Draw.shader(shader);
        Draw.blend(over);
    }

    private static void end(){
        Draw.flush();
        Draw.color();
        Draw.mixcol();
        Draw.shader();
        Draw.blend();
        Draw.sort(true);
    }

    private static void drawBlocks(){
        heads.clear();
        float hw = Core.camera.width / 2f, hh = Core.camera.height / 2f;
        int margin = 3;
        int x0 = Math.max((int)((Core.camera.position.x - hw) / Vars.tilesize) - margin, 0);
        int y0 = Math.max((int)((Core.camera.position.y - hh) / Vars.tilesize) - margin, 0);
        int x1 = Math.min((int)((Core.camera.position.x + hw) / Vars.tilesize) + margin, Vars.world.width() - 1);
        int y1 = Math.min((int)((Core.camera.position.y + hh) / Vars.tilesize) + margin, Vars.world.height() - 1);
        centerX = centerY = sloshX = sloshY = ripple = 0f;
        begin();
        int drawn = 0;
        for(int y = y0; y <= y1; y++){
            for(int x = x0; x <= x1; x++){
                Building build = Vars.world.tile(x, y).build;
                if(build == null || build.tile.x != x || build.tile.y != y) continue;
                Shape[] of = build.block.id < shapesById.length ? shapesById[build.block.id] : null;
                if(of == null || (build.liquids == null && (of[0] == null || !of[0].dome))) continue;
                // what the game leaves out (BlockRenderer.drawBlocks): nothing the fog of war hides
                if(build.inFogTo(Vars.player.team()) && !build.wasVisible) continue;
                if(build instanceof Turret.TurretBuild){
                    // (a head the turret's own drawer draws - OwnHead - is not drawn again)
                    // (nor one with parts left with another drawer: over its parts it would be wrong)
                    if(((Turret)build.block).drawer instanceof DrawTurret d && !(d instanceof OwnHead) && d.parts.size == 0) heads.add(build);
                    continue;
                }
                if(draw(build, of)) drawn++;
            }
        }
        // The end caps of plated and reinforced conduits over the liquid: the game draws the cap first and the liquid
        // over it, so the end of a pipe showed the liquid's colour where its cap should close it ("the cap seems to be
        // drawn under the liquid") - the same without this mod. Drawn again here, as the game places them
        // (ConduitBuild.draw: the cap turned with the building at the front, half round at the back).
        if(capped.size > 0){
            Draw.flush();
            Draw.shader();
            Draw.blend();
            Draw.color();
            for(Conduit.ConduitBuild p : capped){
                TextureRegion cap = ((Conduit)p.block).capRegion;
                if(p.capped) Draw.rect(cap, p.x, p.y, p.rotdeg());
                if(p.backCapped) Draw.rect(cap, p.x, p.y, p.rotdeg() + 180f);
            }
            capped.clear();
        }
        end();
        drawnBlocks = drawn;
        sweep();
    }

    private static boolean draw(Building build, Shape[] of){
        if(of[0] != null && of[0].dome){
            put(null, Color.white, 0f, 0f, tank | glassOnly, false, false);
            Draw.rect(of[0].region, build.x, build.y, of[0].w, of[0].h);
            return true;
        }
        Liquid liquid = build.liquids.current();
        if(build instanceof Conduit.ConduitBuild p){
            if(p.blendbits < 0 || p.blendbits >= shapesPerCap) return false;
            // the window less the end caps where it has them (plated, reinforced: Conduit.capRegion, drawn under the top)
            int slot = p.blendbits;
            if(of.length > shapesPerCap){
                if(p.capped) slot += shapesPerCap;
                if(p.backCapped) slot += shapesPerCap * 2;
            }
            if(slot >= of.length || of[slot] == null) slot = p.blendbits;
            if(of[slot] == null) return false;
            Shape s = of[slot];
            Conduit block = (Conduit)p.block;
            if((p.capped || p.backCapped) && block.capRegion != null && block.capRegion.found() && build.liquids.currentAmount() > 0.0001f) capped.add(p);
            // Conduit.ConduitBuild.draw: the liquid at smoothLiquid; the top turned by rotation * 90, mirrored by yscl
            boolean flowing = build.liquids.currentAmount() > 0.0001f && !p.capped;
            put(liquid, p.smoothLiquid, build.rotdeg(), pipe, p.yscl < 0, flowing);
            Draw.rect(s.region, build.x, build.y, s.w, s.h * (p.yscl < 0 ? -1f : 1f), build.rotdeg());
            return true;
        }
        // a liquid bridge: the window for the way it faces (its arrow left out); else the one window
        boolean bridge = build.block instanceof mindustry.world.blocks.distribution.DirectionLiquidBridge;
        Shape s = bridge ? of[Mathf.mod(build.rotation, of.length)] : of[0];
        if(s == null) return false;
        if(s.liquids != null){
            putFactory(build, s.liquids, tank);
            Draw.rect(s.region, build.x, build.y, s.w, s.h);
            return true;
        }
        // LiquidRouter.LiquidRouterBuild.draw (and the bridge's): tiled liquid frames at amount / capacity, not turned
        float amount = build.liquids.currentAmount();
        put(liquid, amount > 0.001f ? amount / build.block.liquidCapacity : 0f, 0f,
            // (a bridge's white arrow fills its small window: a full bright line beside it ran into it)
            bridge ? tank | faintLine : tank, false, false);
        Draw.rect(s.region, build.x, build.y, s.w, s.h);
        return true;
    }

    /**
     * A factory's window: its liquids lie over each other (DrawLiquidTile.draw: each at amount / capacity). Shown as one:
     * the colours laid over each other as the game does, the kind (hot, cold, thick) of the fullest.
     */
    private static void putFactory(Building build, Pour[] pours, int kind){
        Liquid most = null;
        float fill = 0f;
        for(Pour t : pours){
            Liquid liquid = t.liquid != null ? t.liquid : build.liquids.current();
            float f = Mathf.clamp(build.liquids.get(liquid) / Math.max(build.block.liquidCapacity, 0.0001f) * t.alpha);
            // (over an empty one only the new colour counts)
            if(most == null) Tmp.c3.set(liquid.color);
            else Tmp.c3.lerp(liquid.color, fill <= 0f ? 1f : f);
            if(most == null || f > fill){
                most = liquid;
                fill = f;
            }
        }
        put(most, Tmp.c3, fill > 0.001f ? fill : 0f, 0f, kind, false, false);
    }

    /**
     * The liquid of a dome, put among the block's own parts right after the game's liquid: what moves in it (bubbles)
     * is drawn after this and stays in front of it, and the glass comes over all of it (drawBlocks).
     */
    private static class UnderGlass extends DrawBlock{
        final Shape shape;

        UnderGlass(Shape shape){
            this.shape = shape;
        }

        @Override
        public void draw(Building build){
            if(!drawsHeads() || build.liquids == null || shape.region == null) return;
            Draw.draw(Draw.z(), () -> {
                begin();
                try{
                    putFactory(build, shape.liquids, tank | liquidOnly);
                    Draw.rect(shape.region, build.x, build.y, shape.w, shape.h);
                }finally{
                    end();
                }
            });
        }
    }

    /** The heads left to the pass above all turrets (headPass): turrets whose drawer could not be taken over (OwnHead). */
    private static void drawHeads(){
        if(heads.isEmpty()) return;
        begin();
        for(Building build : heads){
            if(build instanceof Turret.TurretBuild t && build.isValid()) head(t);
        }
        end();
    }

    /** One head's window (between begin and end). */
    private static void head(Turret.TurretBuild t){
        Shape[] of = shapes.get(t.block);
        if(of == null || of[0] == null) return;
        Shape s = of[0];
        // the liquid the game shows there (DrawTurret.liquidDraw, if a turret sets it: a modded one that always
        // shows its coolant), else the one it holds now
        Liquid liquid = ((Turret)t.block).drawer instanceof DrawTurret d && d.liquidDraw != null ? d.liquidDraw : t.liquids.current();
        float fill = Mathf.clamp(t.liquids.get(liquid) / Math.max(t.block.liquidCapacity, 0.0001f));
        // DrawTurret.drawTurret: at the head's place (pushed back by its recoil), turned by drawrot()
        float x = t.x + t.recoilOffset.x, y = t.y + t.recoilOffset.y;
        float[] m = slosh(t);
        // each head has a slop of its own: sent to the shader on its own
        Draw.flush();
        centerX = x;
        centerY = y;
        sloshX = m[0];
        sloshY = m[1];
        ripple = m[6];
        put(liquid, fill, t.drawrot(), turret, false, false);
        Draw.rect(s.region, x, y, s.w, s.h, t.drawrot());
        Draw.flush();
        centerX = centerY = sloshX = sloshY = ripple = 0f;
        drawnHeads++;
    }

    /**
     * A turret's drawer that draws the head's window right after the head, in the head's own place among the turrets
     * (Layer.turret, in the order the game draws them). Drawn in one pass over all turrets, a head's window lay over a
     * neighbour whose head or barrel reaches over it. Everything else as the game's DrawTurret (its fields copied in).
     */
    static class OwnHead extends DrawTurret{
        /**
         * The head, its liquid and its strokes (DrawTurret.drawTurret), then its window - before the parts (barrels,
         * plates: DrawTurret.draw draws them after this), which lie over the liquid as the game has them.
         */
        @Override
        public void drawTurret(Turret block, Turret.TurretBuild t){
            super.drawTurret(block, t);
            if(drawsHeads()){
                Draw.draw(turretLayer, () -> {
                    begin();
                    try{
                        head(t);
                    }finally{
                        end();
                    }
                });
            }
        }
    }

    private static boolean drawsHeads(){
        return built && shader != null && on() && ShaderMod.inWorld() && !Vars.renderer.pixelate;
    }

    /** The turrets that got a window: their drawer swapped for an OwnHead with the same fields (a plain DrawTurret only). */
    private static void takeHeads(){
        for(Block block : shapes.keys()){
            if(!(block instanceof Turret t) || t.drawer == null || t.drawer.getClass() != DrawTurret.class) continue;
            try{
                OwnHead own = new OwnHead();
                for(Class<?> c = DrawTurret.class; c != null && c != Object.class; c = c.getSuperclass()){
                    for(java.lang.reflect.Field f : c.getDeclaredFields()){
                        if(java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                        f.setAccessible(true);
                        f.set(own, f.get(t.drawer));
                    }
                }
                t.drawer = own;
            }catch(Throwable e){
                // (left as it was: its window then comes in the pass above all turrets)
                Log.err("[mshaders] turret " + t.name + ": window drawn over all turrets", e);
            }
        }
    }

    /**
     * What one window needs, as the colours of its sprite:
     *   colour       the liquid's colour, alpha = how full;
     *   mix colour   red, green = cosine and sine of the turn (0..1), blue = kind + 4 if mirrored + 8 if it flows
     *                + 16 glass only + 32 liquid only + 64 a fainter bright line,
     *                alpha = what kind of liquid (style).
     */
    private static void put(Liquid liquid, float fill, float degrees, int kind, boolean mirrored, boolean flowing){
        put(liquid, liquid.color, fill, degrees, kind, mirrored, flowing);
    }

    private static void put(Liquid liquid, Color c, float fill, float degrees, int kind, boolean mirrored, boolean flowing){
        Draw.color(c.r, c.g, c.b, Mathf.clamp(fill));
        int flags = kind + (mirrored ? 4 : 0) + (flowing ? 8 : 0);
        // (+ 0.5: the colour is packed as 255 * value cut down to a whole number)
        Tmp.c2.set(Mathf.cosDeg(degrees) * 0.5f + 0.5f, Mathf.sinDeg(degrees) * 0.5f + 0.5f, (flags + 0.5f) / 255f, 1f);
        Draw.mixcol(Tmp.c2, ((liquid == null ? 0 : style(liquid)) + 0.5f) / 255f);
    }

    /**
     * What kind of liquid, in one byte: hot (0..3) * 32 + thick (0..3) * 8 + gas * 4 + cold * 2. (The lowest bit is
     * lost: the game packs a colour's alpha without it - Color.toFloatBits.)
     * By what the game says of it, so liquids from other mods get a look too: water (temperature 0.5) is neither hot
     * nor cold, slag (1.0) is as hot as it goes, cryofluid (0.25) is cold; oil (viscosity 0.75) is thick.
     */
    private static int style(Liquid liquid){
        int hot = Mathf.clamp(Math.round((liquid.temperature - 0.55f) / 0.45f * 3f), 0, 3);
        int thick = Mathf.clamp(Math.round((liquid.viscosity - 0.5f) / 0.4f * 3f), 0, 3);
        int gas = liquid.gas ? 1 : 0, cold = liquid.temperature < 0.4f ? 1 : 0;
        return hot * 32 + thick * 8 + gas * 4 + cold * 2;
    }

    /**
     * The liquid in a turret's head: it lags when the head turns (thrown to the side the head turns away from) and
     * slops back, as on a spring; a shot pushes it back a little and sets it rippling.
     * @return x, y (world units, how far it has slopped), speed x, speed y, last rotation, last heat, ripple 0..1
     */
    private static float[] slosh(Turret.TurretBuild t){
        float[] m = sloshes.get(t);
        long frame = Core.graphics.getFrameId();
        if(m == null){
            m = new float[]{0f, 0f, 0f, 0f, t.rotation, t.heat, 0f, frame};
            sloshes.put(t, m);
        }
        // not drawn last frame (out of view, in the fog): what it last saw of the head is old - begin again from now,
        // or the turns and shots meanwhile came all at once
        if(m[7] < frame - 1.5f){
            m[4] = t.rotation;
            m[5] = t.heat;
        }
        m[7] = frame;
        float dt = Vars.state.isPaused() ? 0f : Math.min(Time.delta, 3f);
        if(dt <= 0f) return m;
        // how fast the head turns, degrees per tick, and which way that throws the liquid (across the aim, behind the turn)
        float turn = (((t.rotation - m[4]) % 360f + 540f) % 360f - 180f) / dt;
        m[4] = t.rotation;
        float across = t.rotation + 90f, push = Mathf.clamp(-turn * 0.45f, -2.2f, 2.2f);
        float tx = Angles.trnsx(across, push), ty = Angles.trnsy(across, push);
        // a shot: the heat jumps up (Turret.bullet sets it to 1)
        if(t.heat > m[5] + 0.25f){
            m[6] = 1f;
            m[2] -= Angles.trnsx(t.rotation, 0.35f);
            m[3] -= Angles.trnsy(t.rotation, 0.35f);
        }
        m[5] = t.heat;
        // spring towards where it is thrown, damped
        float k = 0.06f, damp = 0.10f;
        m[2] += ((tx - m[0]) * k - m[2] * damp) * dt;
        m[3] += ((ty - m[1]) * k - m[3] * damp) * dt;
        m[0] += m[2] * dt;
        m[1] += m[3] * dt;
        float len = Mathf.len(m[0], m[1]);
        if(len > 2.5f){
            m[0] *= 2.5f / len;
            m[1] *= 2.5f / len;
        }
        m[6] = Math.max(m[6] - 0.02f * dt, 0f);
        return m;
    }

    /** Now and then: forget heads that are gone. */
    private static void sweep(){
        long frame = Core.graphics.getFrameId();
        if(frame - lastSweep < 300) return;
        lastSweep = frame;
        Seq<Building> gone = null;
        for(Building b : sloshes.keys()){
            if(!b.isValid()){
                if(gone == null) gone = new Seq<>();
                gone.add(b);
            }
        }
        if(gone != null) for(Building b : gone) sloshes.remove(b);
    }

    // ---------------------------------------------------------------------------------------------------- the shapes

    /** Reads the windows out of the game's sprites, once. Not in the middle of a frame's drawing (it draws itself). */
    private static void build(){
        built = true;
        FrameBuffer buffer = null;
        try{
            buffer = new FrameBuffer(room, room);
            ByteBuffer pixels = Buffers.newByteBuffer(room * room * 4);
            sheet = new Pixmap(sheetSize, sheetSize);
            for(Block block : Vars.content.blocks()){
                try{
                    if(block instanceof Conduit c) conduit(c, buffer, pixels);
                    else if(block instanceof LiquidRouter r) router(r, buffer, pixels);
                    else if(block instanceof mindustry.world.blocks.distribution.DirectionLiquidBridge b) bridge(b, buffer, pixels);
                    else if(block instanceof Turret t && t.drawer instanceof DrawTurret d) turret(t, d, buffer, pixels);
                }catch(Throwable e){
                    Log.err("[mshaders] glass of " + block.name + " left out", e);
                }
            }
            // (after all of those: should the sheet run full, a factory goes without. With the game's own sprites - ArtSwitch -
            // factories stay as the game has them: the shine painted on their windows does not come off cleanly)
            if(ArtSwitch.on) for(Block block : Vars.content.blocks()){
                boolean dome = domes.contains(block.name);
                if(shapes.containsKey(block) || block instanceof Turret || !(block.hasLiquids || dome)) continue;
                try{
                    if(dome) dome(block, buffer, pixels);
                    else factory(block, buffer, pixels);
                }catch(Throwable e){
                    Log.err("[mshaders] glass of " + block.name + " left out", e);
                }
            }
            // (to look at the windows: -Dmshaders.glass.dump=<file.png>)
            String dump = System.getProperty("mshaders.glass.dump");
            if(dump != null) PixmapIO.writePng(new arc.files.Fi(dump), sheet);
            texture = new Texture(sheet);
            texture.setFilter(TextureFilter.nearest, TextureFilter.nearest);
            for(Shape[] of : shapes.values()){
                for(Shape s : of) if(s != null) s.region = new TextureRegion(texture, s.sx, s.sy, s.pw, s.ph);
            }
            shader = new Shader(ShaderMod.source("mshaders-shot.vert"), ShaderMod.source("mshaders-glass.frag")){
                @Override
                public void apply(){
                    setUniformf("u_time", Time.time / 60f);
                    setUniformf("u_sunDir", ShaderMod.sunX(), ShaderMod.sunY());
                    setUniformf("u_day", ShaderMod.daylight());
                    setUniformf("u_eye", Core.camera.position.x, Core.camera.position.y);
                    setUniformf("u_texel", 1f / sheetSize, 1f / sheetSize);
                    setUniformf("u_strength", ShaderMod.percent(ShaderMod.glassStrength, 100));
                    setUniformf("u_center", centerX, centerY);
                    setUniformf("u_slosh", sloshX, sloshY, ripple);
                    // the strongest lights of the frame, for their glints on the glass
                    int n = Scene.active != null ? Scene.active.strongLights(glintPos, glintCol, 12) : 0;
                    if(hasUniform("u_glintCount")) setUniformi("u_glintCount", n);
                    // (GL lists array uniforms as "name[0]")
                    if(n > 0 && (hasUniform("u_glints[0]") || hasUniform("u_glints"))){
                        setUniform4fv("u_glints", glintPos, 0, n * 4);
                        setUniform4fv("u_glintColors", glintCol, 0, n * 4);
                    }
                }
            };
            Log.info("[mshaders] glass windows: @ block(s): @", shapes.size, shapes.keys().toSeq().map(b -> b.name).toString(", "));
            takeHeads();
            int most = -1;
            for(Block b : shapes.keys()) most = Math.max(most, b.id);
            Shape[][] byId = new Shape[most + 1][];
            for(var e : shapes) byId[e.key.id] = e.value;
            shapesById = byId;
        }catch(Throwable e){
            Log.err("[mshaders] liquid behind glass stays as the game draws it", e);
            failed = true;
            shapes.clear();
            shapesById = new Shape[0][];
        }finally{
            if(buffer != null) buffer.dispose();
            if(sheet != null){
                sheet.dispose();
                sheet = null;
            }
        }
    }

    /** A conduit: per shape (blendbits 0..4) the bottom (the liquid's channel) where the top leaves it open. */
    private static void conduit(Conduit c, FrameBuffer buffer, ByteBuffer pixels){
        if(c.topRegions == null || c.botRegions == null) return;
        int kinds = Math.min(Math.min(c.topRegions.length, c.botRegions.length), shapesPerCap);
        // a conduit with end caps (plated, reinforced): the game lays the cap in under the top, at the front when nothing
        // takes the liquid there, at the back of a straight piece when nothing feeds it - so the window has those cut
        // out, as four sets of shapes (the cap is the same up and down, so the top's mirroring does not change it)
        boolean caps = c.capRegion != null && c.capRegion.found();
        Shape[] of = new Shape[caps ? shapesPerCap * 4 : shapesPerCap];
        boolean any = false;
        for(int bits = 0; bits < kinds; bits++){
            TextureRegion top = c.topRegions[bits], bottom = c.botRegions[bits];
            if(top == null || !top.found() || bottom == null || !bottom.found()) continue;
            int w = wide(top), h = tall(top);
            float[] over = read(top, w, h, buffer, pixels), under = read(bottom, w, h, buffer, pixels);
            if(over == null || under == null) continue;
            float[] cap = caps ? read(c.capRegion, w, h, buffer, pixels) : null;
            for(int set = 0; set < (cap != null ? 4 : 1); set++){
                boolean front = (set & 1) != 0, back = (set & 2) != 0;
                // (a back cap only on a straight piece: ConduitBuild.onProximityUpdate)
                if(back && bits != 0) continue;
                float[] open = new float[w * h];
                for(int y = 0; y < h; y++){
                    for(int x = 0; x < w; x++){
                        int i = y * w + x;
                        float shut = 0f;
                        if(front) shut = Math.max(shut, cap[i * 4 + 3]);
                        // the back cap: the cap turned half round
                        if(back) shut = Math.max(shut, cap[((h - 1 - y) * w + (w - 1 - x)) * 4 + 3]);
                        open[i] = under[i * 4 + 3] * (1f - over[i * 4 + 3]) * (1f - shut);
                    }
                }
                // The white strokes on a conduit's glass are its arrows - which way it runs - and stay as the game draws
                // them (the maker: "the top of the pipe must not be covered: it shows the direction"). Only the shape
                // of the channel (where the rim is, which way it runs) is worked out as if they were glass, so they
                // leave no rings in the liquid round them.
                float[] whole = open.clone();
                strokes(whole, over, under, w, h);
                of[bits + set * shapesPerCap] = shape(open, whole, w, h, true, null);
                any |= of[bits + set * shapesPerCap] != null;
            }
        }
        if(any) shapes.put(c, of);
    }

    /** A liquid router or tank: the liquid fills its inside (less the padding); the frame over it leaves a window. */
    private static void router(LiquidRouter r, FrameBuffer buffer, ByteBuffer pixels){
        TextureRegion top = r.region, bottom = r.bottomRegion;
        if(top == null || !top.found() || bottom == null || !bottom.found()) return;
        int w = wide(top), h = tall(top);
        float[] over = read(top, w, h, buffer, pixels), under = read(bottom, w, h, buffer, pixels);
        if(over == null || under == null) return;
        // LiquidBlock.drawTiledFrames: the liquid covers the block less liquidPadding on every side (4 pixels a unit)
        float pad = r.liquidPadding * 4f;
        float[] open = new float[w * h];
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                int i = y * w + x;
                boolean inside = x + 0.5f >= pad && x + 0.5f <= w - pad && y + 0.5f >= pad && y + 0.5f <= h - pad;
                open[i] = inside ? under[i * 4 + 3] * (1f - over[i * 4 + 3]) : 0f;
            }
        }
        boolean[] marked = strokes(open, over, under, w, h);
        Shape s = shape(open, open, w, h, false, marked);
        if(s != null) shapes.put(r, new Shape[]{s});
    }

    /**
     * A direction bridge for liquids (the reinforced bridge conduit, DirectionLiquidBridge): drawn as a liquid router
     * is (bottom, the liquid less its padding, the frame over it), with its arrow turned by its rotation on top. The
     * arrow stays (it says which way the bridge goes, as a conduit's arrows): left out of the window, one window for
     * each way the bridge can face.
     */
    private static void bridge(mindustry.world.blocks.distribution.DirectionLiquidBridge b, FrameBuffer buffer, ByteBuffer pixels){
        TextureRegion top = b.region, bottom = b.bottomRegion, arrow = b.dirRegion;
        if(top == null || !top.found() || bottom == null || !bottom.found()) return;
        int w = wide(top), h = tall(top);
        float[] over = read(top, w, h, buffer, pixels), under = read(bottom, w, h, buffer, pixels);
        if(over == null || under == null) return;
        // (read in the middle of the block's own size, as the bottom is: the arrow's sprite is smaller than the block)
        float[] dir = arrow != null && arrow.found() && w == h ? read(arrow, w, h, buffer, pixels) : null;
        float pad = b.liquidPadding * 4f;
        float[] open = new float[w * h];
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                int i = y * w + x;
                boolean inside = x + 0.5f >= pad && x + 0.5f <= w - pad && y + 0.5f >= pad && y + 0.5f <= h - pad;
                open[i] = inside ? under[i * 4 + 3] * (1f - over[i * 4 + 3]) : 0f;
            }
        }
        boolean[] marked = strokes(open, over, under, w, h);
        Shape[] of = new Shape[4];
        boolean any = false;
        for(int rot = 0; rot < 4; rot++){
            float[] seen = open.clone();
            boolean[] cover = marked == null ? null : marked.clone();
            if(dir != null){
                for(int y = 0; y < h; y++){
                    for(int x = 0; x < w; x++){
                        // the arrow turned rot * 90 degrees anticlockwise (Draw.rect, as the game turns it): the pixel
                        // of the unturned arrow that lands here (rows from the bottom up)
                        int sx = x, sy = y;
                        for(int k = 0; k < rot; k++){
                            int nx = sy, ny = w - 1 - sx;
                            sx = nx;
                            sy = ny;
                        }
                        float a = dir[(sy * w + sx) * 4 + 3];
                        int i = y * w + x;
                        seen[i] *= 1f - a;
                        if(cover != null && a > 0.3f) cover[i] = false;
                    }
                }
            }
            // (the shape of the window as such - its rim, its middle - with the arrow counted in, as a conduit's)
            of[rot] = shape(seen, open, w, h, false, cover);
            any |= of[rot] != null;
        }
        if(any) shapes.put(b, of);
    }

    /**
     * A factory that shows its liquid (DrawMulti: a floor, DrawLiquidTile, the block's own sprite over it with a gap in
     * it - slag heater, melter): the gap is the window. It is drawn after the whole block, so only for one with
     * nothing moving under or over the gap: a spinner, bubbles or a piston there would vanish behind the liquid. Still
     * parts over it (the heat arrow, for all four ways it can face) are left out of the window; glows come later still.
     * (The cryofluid mixer is not taken: one of its liquid parts is a subclass, not DrawLiquidTile itself.)
     */
    private static void factory(Block block, FrameBuffer buffer, ByteBuffer pixels){
        DrawBlock[] parts = drawersOf(block);
        if(parts == null || (block.rotate && block.rotateDraw)) return;
        boolean any = false;
        for(DrawBlock part : parts) any |= part instanceof DrawLiquidTile;
        TextureRegion top = block.region;
        if(!any || top == null || !top.found()) return;
        int w = wide(top), h = tall(top);
        if(w != h) return;
        Seq<DrawLiquidTile> liquids = new Seq<>(DrawLiquidTile.class);
        float[] under = null, over = null, shut = new float[w * h];
        boolean[] wet = new boolean[w * h];
        for(DrawBlock part : parts){
            Class<?> kind = part.getClass();
            if(kind == DrawLiquidTile.class){
                // (over the block's own sprite it is no window)
                if(over != null) return;
                DrawLiquidTile t = (DrawLiquidTile)part;
                // DrawLiquidTile.load: a side without a padding of its own has the common one (4 pixels a unit)
                float l = (t.padLeft < 0 ? t.padding : t.padLeft) * 4f, r = (t.padRight < 0 ? t.padding : t.padRight) * 4f;
                float u = (t.padTop < 0 ? t.padding : t.padTop) * 4f, d = (t.padBottom < 0 ? t.padding : t.padBottom) * 4f;
                for(int y = 0; y < h; y++){
                    for(int x = 0; x < w; x++){
                        if(x + 0.5f >= l && x + 0.5f <= w - r && y + 0.5f >= d && y + 0.5f <= h - u) wet[y * w + x] = true;
                    }
                }
                liquids.add(t);
            }else if(kind == DrawDefault.class){
                over = read(top, w, h, buffer, pixels);
                if(over == null) return;
            }else if(kind == DrawRegion.class){
                DrawRegion r = (DrawRegion)part;
                if(r.rotateSpeed != 0f || r.x != 0f || r.y != 0f || r.rotation != 0f || r.buildingRotate || r.region == null || !r.region.found()) return;
                float[] still = read(r.region, w, h, buffer, pixels);
                if(still == null) return;
                if(!liquids.isEmpty()) close(shut, still, w, 0);
                else if(under == null) under = still;
                else for(int i = 3; i < under.length; i += 4) under[i] = Math.max(under[i], still[i]);
            }else if(kind == DrawHeatOutput.class){
                DrawHeatOutput o = (DrawHeatOutput)part;
                for(TextureRegion arrow : new TextureRegion[]{o.top1, o.top2}){
                    if(arrow == null || !arrow.found()) continue;
                    float[] a = read(arrow, w, h, buffer, pixels);
                    if(a == null) return;
                    for(int rot = 0; rot < 4; rot++) close(shut, a, w, rot);
                }
            }else if(!(kind == DrawHeatInput.class || (kind == DrawHeatRegion.class && ((DrawHeatRegion)part).layer >= Layer.blockCracks)
                || (kind == DrawGlowRegion.class && ((DrawGlowRegion)part).layer >= Layer.blockCracks))){
                return;
            }
        }
        if(under == null || over == null) return;
        float[] open = new float[w * h];
        for(int i = 0; i < open.length; i++) open[i] = wet[i] ? under[i * 4 + 3] * (1f - over[i * 4 + 3]) : 0f;
        boolean[] marked = strokes(open, over, under, w, h);
        float[] seen = open.clone();
        for(int i = 0; i < seen.length; i++){
            seen[i] *= 1f - shut[i];
            if(shut[i] > 0.3f) marked[i] = false;
        }
        Shape s = shape(seen, open, w, h, false, marked);
        if(s == null) return;
        s.liquids = liquids.map(t -> new Pour(t.drawLiquid, t.alpha)).toArray(Pour.class);
        shapes.put(block, new Shape[]{s});
    }

    /**
     * A factory with domed glass (domes): the gap in its own sprite, less what lies over it (output pieces, for all four
     * ways they can face). Its liquid, if it shows one, is drawn in its place among the parts (UnderGlass).
     * With the painted shine still in the sprite (the game's own sprites, without the ones of this mod) it is left as
     * the game has it: the shine could only be painted over together with what moves behind it.
     */
    private static void dome(Block block, FrameBuffer buffer, ByteBuffer pixels){
        DrawBlock[] parts = drawersOf(block);
        TextureRegion top = block.region;
        if(parts == null || top == null || !top.found()) return;
        int w = wide(top), h = tall(top);
        float[] over = read(top, w, h, buffer, pixels), under = null, shut = new float[w * h];
        if(over == null || w != h) return;
        Seq<Pour> pours = new Seq<>(Pour.class);
        int after = -1;
        // where the liquid is, if the game has a picture of it (surge crucible: only in the middle one of its five openings)
        float[] pool = null;
        boolean all = false;
        for(int k = 0; k < parts.length; k++){
            DrawBlock part = parts[k];
            if(part instanceof DrawLiquidTile t){
                pours.add(new Pour(t.drawLiquid, t.alpha));
                after = k + 1;
                all = true;
            }else if(part instanceof DrawLiquidRegion t){
                pours.add(new Pour(t.drawLiquid, t.alpha));
                after = k + 1;
                float[] a = t.liquid == null || !t.liquid.found() ? null : read(t.liquid, w, h, buffer, pixels);
                if(a == null){
                    all = true;
                }else{
                    if(pool == null) pool = new float[w * h];
                    for(int i = 0; i < pool.length; i++) pool[i] = Math.max(pool[i], a[i * 4 + 3]);
                }
            }else if(part instanceof DrawRegion r && under == null && r.region != null && r.region.found() && r.region != top && r.rotateSpeed == 0f){
                under = read(r.region, w, h, buffer, pixels);
            }else if(part instanceof DrawHeatOutput o){
                for(TextureRegion piece : new TextureRegion[]{o.top1, o.top2}) lay(shut, piece, w, h, buffer, pixels);
            }else if(part instanceof DrawLiquidOutputs o && o.liquidOutputRegions != null){
                for(TextureRegion[] row : o.liquidOutputRegions) for(TextureRegion piece : row) lay(shut, piece, w, h, buffer, pixels);
            }
        }
        float[] open;
        if(under == null){
            open = pits(over, w, h);
        }else{
            open = new float[w * h];
            for(int i = 0; i < open.length; i++) open[i] = under[i * 4 + 3] * (1f - over[i * 4 + 3]);
            for(boolean stroke : strokes(open, over, under, w, h)) if(stroke) return;
        }
        Integer reach = middleOnly.get(block.name);
        if(reach != null){
            for(int i = 0; i < open.length; i++) if(Mathf.dst(i % w + 0.5f, i / w + 0.5f, w / 2f, h / 2f) > reach) open[i] = 0f;
            pours.clear();
        }
        float[] seen = open.clone();
        for(int i = 0; i < seen.length; i++) seen[i] *= 1f - shut[i];
        Shape s = shape(seen, open, w, h, false, null);
        if(s == null){
            Log.warn("[mshaders] no glass on @: no window found, or no room for it", block.name);
            return;
        }
        s.dome = true;
        Shape wet = s;
        if(pool != null && !all){
            float[] seenWet = seen.clone(), openWet = open.clone();
            boolean part = false;
            for(int i = 0; i < pool.length; i++){
                part |= open[i] > 0.5f && pool[i] < 0.5f;
                seenWet[i] *= pool[i];
                openWet[i] *= pool[i];
            }
            // (behind every window: the same picture does for both)
            if(part) wet = shape(seenWet, openWet, w, h, false, null);
            if(wet == null) Log.warn("[mshaders] the liquid of @ stays as the game has it: no room for it", block.name);
        }
        if(pours.size > 0 && wet != null){
            wet.liquids = pours.toArray();
            Seq<DrawBlock> more = new Seq<>(DrawBlock.class);
            more.addAll(parts);
            more.insert(after, new UnderGlass(wet));
            ((DrawMulti)drawerOf(block)).drawers = more.toArray();
        }
        // (the second only so that it gets its region with the others: UnderGlass draws it)
        shapes.put(block, new Shape[]{s, wet});
    }

    /** Adds to "shut" what a piece covers that is drawn turned to any of the four sides. */
    private static void lay(float[] shut, TextureRegion piece, int w, int h, FrameBuffer buffer, ByteBuffer pixels){
        if(piece == null || !piece.found()) return;
        float[] a = read(piece, w, h, buffer, pixels);
        if(a != null) for(int rot = 0; rot < 4; rot++) close(shut, a, w, rot);
    }

    /**
     * The round openings of a sprite without gaps (silicon crucible: painted, near black, the flame laid over them): the
     * dark patches that are about as wide as high and fill most of that square - not the dark bands round them.
     */
    private static float[] pits(float[] over, int w, int h){
        float[] open = new float[w * h];
        boolean[] dark = new boolean[w * h], done = new boolean[w * h];
        for(int i = 0; i < dark.length; i++) dark[i] = over[i * 4 + 3] > 0.5f && over[i * 4] * 0.3f + over[i * 4 + 1] * 0.55f + over[i * 4 + 2] * 0.15f < 0.26f;
        IntSeq patch = new IntSeq();
        for(int from = 0; from < dark.length; from++){
            if(!dark[from] || done[from]) continue;
            patch.clear();
            patch.add(from);
            done[from] = true;
            int x0 = w, x1 = 0, y0 = h, y1 = 0;
            for(int k = 0; k < patch.size; k++){
                int i = patch.get(k), x = i % w, y = i / w;
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
                for(int d = 0; d < 4; d++){
                    int px = x + (d == 0 ? 1 : d == 1 ? -1 : 0), py = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if(px < 0 || py < 0 || px >= w || py >= h) continue;
                    int j = py * w + px;
                    if(!dark[j] || done[j]) continue;
                    done[j] = true;
                    patch.add(j);
                }
            }
            int pw = x1 - x0 + 1, ph = y1 - y0 + 1;
            if(pw < 6 || ph < 6 || Math.abs(pw - ph) > 2 || patch.size < pw * ph * 0.7f) continue;
            for(int k = 0; k < patch.size; k++) open[patch.get(k)] = 1f;
        }
        return open;
    }

    /** The parts a block is drawn from (the "drawer" of factories, generators and the like), or null. */
    private static DrawBlock[] drawersOf(Block block){
        return drawerOf(block) instanceof DrawMulti m ? m.drawers : null;
    }

    private static Object drawerOf(Block block){
        try{
            return block.getClass().getField("drawer").get(block);
        }catch(NoSuchFieldException | IllegalAccessException e){
            return null;
        }
    }

    /** Adds to "shut" what a square sprite covers, turned rot * 90 degrees anticlockwise (Draw.rect). */
    private static void close(float[] shut, float[] sprite, int w, int rot){
        for(int y = 0; y < w; y++){
            for(int x = 0; x < w; x++){
                int sx = x, sy = y;
                for(int k = 0; k < rot; k++){
                    int nx = sy, ny = w - 1 - sx;
                    sx = nx;
                    sy = ny;
                }
                shut[y * w + x] = Math.max(shut[y * w + x], sprite[(sy * w + sx) * 4 + 3]);
            }
        }
    }

    /**
     * A turret whose head shows its liquid (DrawTurret.liquid: wave, tsunami): the liquid's own sprite is the window.
     * The white strokes the game lays over it (its "-top" sprite) are drawn over by this, and the moving highlight
     * takes their place. A turret put together from parts too, if its drawer is the game's own (taken over by OwnHead:
     * the window goes in before the parts, which lie over it); with another drawer the window could only come over
     * all of them - left out.
     */
    private static void turret(Turret t, DrawTurret d, FrameBuffer buffer, ByteBuffer pixels){
        if(d.liquid == null || !d.liquid.found() || (d.parts.size > 0 && d.getClass() != DrawTurret.class)) return;
        int w = wide(d.liquid), h = tall(d.liquid);
        float[] liquid = read(d.liquid, w, h, buffer, pixels);
        if(liquid == null) return;
        float[] open = new float[w * h];
        for(int i = 0; i < open.length; i++) open[i] = liquid[i * 4 + 3];
        // the white strokes of its "-top" over the window: marked, covered in full by the shader (as a tank's) - a head
        // empty or half full showed them through, beside the moving highlight
        boolean[] marked = null;
        if(d.top != null && d.top.found() && wide(d.top) == w && tall(d.top) == h){
            float[] top = read(d.top, w, h, buffer, pixels);
            if(top != null){
                marked = new boolean[w * h];
                for(int i = 0; i < marked.length; i++) marked[i] = top[i * 4 + 3] > 0.3f && open[i] > 0.5f;
            }
        }
        Shape s = shape(open, open, w, h, false, marked);
        if(s != null) shapes.put(t, new Shape[]{s});
    }

    /**
     * The white strokes painted on the glass (bright pixels of the top, over the channel, with open glass on both
     * sides of them within a few pixels) count as window too: the moving highlight takes their place.
     * @return which pixels they were
     */
    private static boolean[] strokes(float[] open, float[] over, float[] under, int w, int h){
        boolean[] glass = new boolean[w * h], stroke = new boolean[w * h];
        for(int i = 0; i < glass.length; i++) glass[i] = open[i] > 0.5f;
        // the bright strokes themselves: every bright pixel that joins the open glass, however wide (the stripes across
        // a tank's window are five pixels, the shine in a router's a blot of eight)
        IntQueue queue = new IntQueue();
        for(int i = 0; i < glass.length; i++) if(glass[i]) queue.addLast(i);
        while(queue.size > 0){
            int i = queue.removeFirst(), x = i % w, y = i / w;
            for(int k = 0; k < 8; k++){
                int px = x + (k == 0 || k == 4 || k == 5 ? 1 : k == 1 || k == 6 || k == 7 ? -1 : 0);
                int py = y + (k == 2 || k == 4 || k == 6 ? 1 : k == 3 || k == 5 || k == 7 ? -1 : 0);
                if(px < 0 || py < 0 || px >= w || py >= h) continue;
                int j = py * w + px;
                if(glass[j] || stroke[j] || over[j * 4 + 3] < 0.3f || under[j * 4 + 3] < 0.5f) continue;
                float luma = over[j * 4] * 0.3f + over[j * 4 + 1] * 0.55f + over[j * 4 + 2] * 0.15f;
                if(luma < 0.8f) continue;
                stroke[j] = true;
                queue.addLast(j);
            }
        }
        for(int i = 0; i < glass.length; i++){
            if(stroke[i]){
                glass[i] = true;
                open[i] = Math.max(open[i], under[i * 4 + 3]);
            }
        }
        // ... and the outline they are drawn with (the grey of the frame, so known only by lying right next to a
        // stroke, between glass): left standing, it was a thin line through the liquid where each stroke had been
        for(int pass = 0; pass < 2; pass++){
            boolean[] add = new boolean[w * h];
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    int i = y * w + x;
                    if(glass[i] || under[i * 4 + 3] < 0.5f || !touches(stroke, w, h, x, y) || !between(glass, w, h, x, y, 2)) continue;
                    add[i] = true;
                }
            }
            for(int i = 0; i < add.length; i++){
                if(add[i]){
                    glass[i] = stroke[i] = true;
                    open[i] = Math.max(open[i], under[i * 4 + 3]);
                }
            }
        }
        return stroke;
    }

    /** Is there glass on both sides of that pixel, within "reach" pixels (left and right, up and down, or across)? */
    private static boolean between(boolean[] glass, int w, int h, int x, int y, int reach){
        return (near(glass, w, h, x, y, -1, 0, reach) && near(glass, w, h, x, y, 1, 0, reach))
            || (near(glass, w, h, x, y, 0, -1, reach) && near(glass, w, h, x, y, 0, 1, reach))
            || (near(glass, w, h, x, y, -1, -1, reach) && near(glass, w, h, x, y, 1, 1, reach))
            || (near(glass, w, h, x, y, -1, 1, reach) && near(glass, w, h, x, y, 1, -1, reach));
    }

    /** Does that pixel touch a stroke (the eight around it)? */
    private static boolean touches(boolean[] stroke, int w, int h, int x, int y){
        for(int dy = -1; dy <= 1; dy++){
            for(int dx = -1; dx <= 1; dx++){
                int px = x + dx, py = y + dy;
                if((dx != 0 || dy != 0) && px >= 0 && py >= 0 && px < w && py < h && stroke[py * w + px]) return true;
            }
        }
        return false;
    }

    private static boolean near(boolean[] glass, int w, int h, int x, int y, int dx, int dy, int reach){
        for(int k = 1; k <= reach; k++){
            int px = x + dx * k, py = y + dy * k;
            if(px < 0 || py < 0 || px >= w || py >= h) return false;
            if(glass[py * w + px]) return true;
        }
        return false;
    }

    /**
     * For a window between two walls (the closed pixels fall into exactly two pieces): the rim worked out across the
     * channel, written into "rims" (1 at either wall, 0 midway). Anything else is left as it is.
     */
    private static void across(boolean[] in, float[] rims, int w, int h){
        int n = w * h;
        int[] wall = new int[n];
        java.util.Arrays.fill(wall, -1);
        int walls = 0;
        IntQueue queue = new IntQueue();
        for(int s = 0; s < n; s++){
            if(in[s] || wall[s] >= 0) continue;
            if(walls >= 2) return;
            wall[s] = walls;
            queue.addLast(s);
            while(queue.size > 0){
                int i = queue.removeFirst(), x = i % w, y = i / w;
                for(int k = 0; k < 4; k++){
                    int px = x + (k == 0 ? 1 : k == 1 ? -1 : 0), py = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
                    if(px < 0 || py < 0 || px >= w || py >= h) continue;
                    int j = py * w + px;
                    if(in[j] || wall[j] >= 0) continue;
                    wall[j] = walls;
                    queue.addLast(j);
                }
            }
            walls++;
        }
        if(walls != 2) return;
        // 0 on the one wall, 1 on the other; in between each pixel the mean of the four around it (past the edge of the
        // sprite: the pixel at the edge - the channel runs on), many times over
        float[] u = new float[n];
        for(int i = 0; i < n; i++) u[i] = in[i] ? 0.5f : wall[i];
        for(int t = 0; t < 600; t++){
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    int i = y * w + x;
                    if(!in[i]) continue;
                    float l = u[y * w + Math.max(x - 1, 0)], r = u[y * w + Math.min(x + 1, w - 1)];
                    float b = u[Math.max(y - 1, 0) * w + x], tp = u[Math.min(y + 1, h - 1) * w + x];
                    u[i] = (l + r + b + tp) / 4f;
                }
            }
        }
        // a pixel next to a wall is half a pixel from it: stretched so it comes out as the distance did there
        for(int i = 0; i < n; i++) if(in[i]) rims[i] = Mathf.clamp(Math.abs(u[i] * 2f - 1f));
    }

    /**
     * A field made softer: each pixel of the window the mean of the window's pixels around it (3 x 3), "times" times
     * over. Pixels outside the window keep their value (and count in: the rim stays at the rim); past the edge of the
     * sprite counts as the pixel at the edge.
     */
    private static float[] soften(float[] field, boolean[] in, int w, int h, int times){
        float[] a = field.clone(), b = new float[field.length];
        for(int t = 0; t < times; t++){
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    int i = y * w + x;
                    if(!in[i]){
                        b[i] = a[i];
                        continue;
                    }
                    float sum = 0f;
                    for(int dy = -1; dy <= 1; dy++){
                        for(int dx = -1; dx <= 1; dx++){
                            int px = Mathf.clamp(x + dx, 0, w - 1), py = Mathf.clamp(y + dy, 0, h - 1);
                            sum += a[py * w + px];
                        }
                    }
                    b[i] = sum / 9f;
                }
            }
            float[] swap = a;
            a = b;
            b = swap;
        }
        return a;
    }

    private static int wide(TextureRegion r){
        return r instanceof TextureAtlas.AtlasRegion a && a.originalWidth > 0 ? a.originalWidth : r.width;
    }

    private static int tall(TextureRegion r){
        return r instanceof TextureAtlas.AtlasRegion a && a.originalHeight > 0 ? a.originalHeight : r.height;
    }

    /**
     * The sprite as the game draws it (its packed pixels in the middle of its full size), read back: r, g, b, a per
     * pixel, rows from the bottom up. Null if it does not fit.
     */
    private static float[] read(TextureRegion region, int w, int h, FrameBuffer buffer, ByteBuffer pixels){
        if(w < 2 || h < 2 || w > room || h > room) return null;
        Draw.flush();
        Mat before = new Mat(Draw.proj());
        buffer.begin(Color.clear);
        try{
            Draw.proj(new Mat().setOrtho(0f, 0f, room, room));
            Draw.reset();
            Draw.blend(Blending.disabled);
            Draw.rect(region, w / 2f, h / 2f, region.width, region.height);
            Draw.flush();
            pixels.clear();
            Gl.pixelStorei(Gl.packAlignment, 1);
            Gl.readPixels(0, 0, w, h, Gl.rgba, Gl.unsignedByte, pixels);
        }finally{
            // (whatever happens, the buffer is let go and the drawing set back as it was)
            Draw.blend();
            buffer.end();
            Draw.proj(before);
        }
        float[] out = new float[w * h * 4];
        for(int i = 0; i < out.length; i++) out[i] = (pixels.get(i) & 0xff) / 255f;
        return out;
    }

    /**
     * The picture of a window, put into the sheet. Rows of "open" go from the bottom up.
     * @param flows work out which way the liquid runs (a conduit: in from the back and the sides, out at the front, +x)
     * @param marked the painted strokes (a tank; null for none): red 1 there, for the shader to cover them in full
     */
    private static Shape shape(float[] open, float[] whole, int w, int h, boolean flows, boolean[] marked){
        // "open" says how much of each pixel is seen through; "whole" is the shape of the window as such (a conduit's
        // arrows, which stay, counted in) - the rim and the way the liquid runs go by that
        int n = w * h, filled = 0;
        boolean[] in = new boolean[n];
        for(int i = 0; i < n; i++) if(in[i] = whole[i] > 0.5f) filled++;
        if(filled < 4) return null;

        // how far each open pixel is from the closed ones (two sweeps, 1 straight and 1.41 across); past the edge of
        // the sprite counts as open (a conduit's channel runs on into the next tile)
        float[] d = new float[n];
        for(int i = 0; i < n; i++) d[i] = in[i] ? 1e6f : 0f;
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                int i = y * w + x;
                if(!in[i]) continue;
                if(x > 0) d[i] = Math.min(d[i], d[i - 1] + 1f);
                if(y > 0) d[i] = Math.min(d[i], d[i - w] + 1f);
                if(x > 0 && y > 0) d[i] = Math.min(d[i], d[i - w - 1] + 1.414f);
                if(x < w - 1 && y > 0) d[i] = Math.min(d[i], d[i - w + 1] + 1.414f);
            }
        }
        for(int y = h - 1; y >= 0; y--){
            for(int x = w - 1; x >= 0; x--){
                int i = y * w + x;
                if(!in[i]) continue;
                if(x < w - 1) d[i] = Math.min(d[i], d[i + 1] + 1f);
                if(y < h - 1) d[i] = Math.min(d[i], d[i + w] + 1f);
                if(x < w - 1 && y < h - 1) d[i] = Math.min(d[i], d[i + w + 1] + 1.414f);
                if(x > 0 && y < h - 1) d[i] = Math.min(d[i], d[i + w - 1] + 1.414f);
            }
        }
        // how far the middle is from the rim: for a channel that runs off the edge of the sprite, as it is where it runs
        // off (a bend's corner lies further from the walls than the channel is wide - measured there, its rim did not
        // meet the straight piece next to it); else the furthest of all
        float most = 1f, edgeMost = 0f;
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                int i = y * w + x;
                if(!in[i] || d[i] >= 1e5f) continue;
                most = Math.max(most, d[i]);
                if(x == 0 || y == 0 || x == w - 1 || y == h - 1) edgeMost = Math.max(edgeMost, d[i]);
            }
        }
        if(flows && edgeMost >= 1f) most = edgeMost;
        float[] rims = new float[n];
        for(int i = 0; i < n; i++) rims[i] = in[i] ? Mathf.clamp(1f - (d[i] - 0.5f) / Math.max(most - 0.5f, 0.5f)) : 1f;
        // A channel between exactly two walls (a straight conduit, a bend): the rim as how far across from one wall to
        // the other - a smooth field, 0 on one wall and 1 on the other, solved between them (as heat would spread).
        // Straight, that is the same as the distance; round a bend it follows the curve, where the distance to the
        // nearer wall left a crease from the inner corner to the outer one.
        if(flows) across(in, rims, w, h);
        // Softened a little: the distance has a crease along the middle of a corner, and a bend came out as a square
        // block with a bevelled edge instead of a pipe that curves round (the maker: "the turn looks a bit odd").
        rims = soften(rims, in, w, h, 4);

        // which way the liquid runs: downhill towards where it goes out (the open pixels on the front edge, +x). (It was
        // worked out as "away from where it comes in", from the back and both sides at once: in a junction those three
        // fronts met in the middle, the way flipped from pixel to pixel there, and the running liquid came out as a
        // checkerboard of noise - "pixels look like noise where the pipe is not straight". With one outlet every arm
        // curves round into it smoothly.)
        float[] way = null;
        if(flows){
            // the way along the channel to the outlet, straight steps 1 and diagonal ones 1.41, swept back and forth
            // until it settles (round a corner it takes a few sweeps); straight steps alone left stair-step creases
            // at the inner corners of a junction, and the noise stayed there
            float[] steps = new float[n];
            for(int i = 0; i < n; i++) steps[i] = in[i] && i % w == w - 1 ? 0f : -1f;
            float far = 1e6f;
            for(int i = 0; i < n; i++) if(in[i] && steps[i] < 0f) steps[i] = far;
            for(int sweep = 0; sweep < 40; sweep++){
                boolean changed = false;
                for(int pass = 0; pass < 2; pass++){
                    for(int k = 0; k < n; k++){
                        int i = pass == 0 ? k : n - 1 - k, x = i % w, y = i / w;
                        if(!in[i] || steps[i] == 0f) continue;
                        float best = steps[i];
                        for(int dy = -1; dy <= 1; dy++){
                            for(int dx = -1; dx <= 1; dx++){
                                if(dx == 0 && dy == 0) continue;
                                int px = x + dx, py = y + dy;
                                if(px < 0 || py < 0 || px >= w || py >= h) continue;
                                int j = py * w + px;
                                if(!in[j] || steps[j] >= far) continue;
                                best = Math.min(best, steps[j] + (dx != 0 && dy != 0 ? 1.414f : 1f));
                            }
                        }
                        if(best < steps[i] - 0.0001f){
                            steps[i] = best;
                            changed = true;
                        }
                    }
                }
                if(!changed) break;
            }
            for(int i = 0; i < n; i++) if(!in[i] || steps[i] >= far) steps[i] = -1f;            way = new float[n * 2];
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    int i = y * w + x;
                    if(!in[i] || steps[i] < 0){
                        way[i * 2] = 1f;
                        continue;
                    }
                    float l = x > 0 && steps[i - 1] >= 0 ? steps[i - 1] : steps[i], r = x < w - 1 && steps[i + 1] >= 0 ? steps[i + 1] : steps[i];
                    float b = y > 0 && steps[i - w] >= 0 ? steps[i - w] : steps[i], t = y < h - 1 && steps[i + w] >= 0 ? steps[i + w] : steps[i];
                    // downhill: towards fewer steps to the outlet
                    float gx = l - r, gy = b - t, len = Mathf.len(gx, gy);
                    if(len < 0.01f){
                        gx = 1f;
                        gy = 0f;
                        len = 1f;
                    }
                    way[i * 2] = gx / len;
                    way[i * 2 + 1] = gy / len;
                }
            }
            // softened too (counted in steps across and along, the way turns all at once on the corner's diagonal),
            // then made length one again
            float[] wx = new float[n], wy = new float[n];
            for(int i = 0; i < n; i++){
                wx[i] = way[i * 2];
                wy[i] = way[i * 2 + 1];
            }
            wx = soften(wx, in, w, h, 6);
            wy = soften(wy, in, w, h, 6);
            for(int i = 0; i < n; i++){
                float len = Mathf.len(wx[i], wy[i]);
                if(len < 0.01f){
                    way[i * 2] = 1f;
                    way[i * 2 + 1] = 0f;
                }else{
                    way[i * 2] = wx[i] / len;
                    way[i * 2 + 1] = wy[i] / len;
                }
            }
        }

        // into the sheet, a row at a time (a pixel of room around each)
        if(packX + w + 1 > sheetSize){
            packX = 1;
            packY += rowTall + 2;
            rowTall = 0;
        }
        if(packY + h + 1 > sheetSize) return null;
        int sx = packX, sy = packY;
        packX += w + 2;
        rowTall = Math.max(rowTall, h);
        for(int y = 0; y < h; y++){
            for(int x = 0; x < w; x++){
                int i = y * w + x;
                float a = Mathf.clamp(open[i]);
                // the rim: 0 in the middle, 1 at the edge; closed pixels count as rim (so the slope across the rim is right)
                float rim = rims[i];
                float r = way == null ? (marked != null && marked[i] ? 1f : 0.5f) : way[i * 2] * 0.5f + 0.5f, g = way == null ? 0.5f : way[i * 2 + 1] * 0.5f + 0.5f;
                // the sheet's rows go from the top down
                sheet.set(sx + x, sy + (h - 1 - y), Color.rgba8888(r, g, rim, a));
            }
        }
        // the ring of room around it: a copy of the picture's own edge. The shader reads one texel to each side for the
        // slope of the rim; at the end of a conduit's channel (open right to the edge, going on into the next tile) it
        // read the empty room there - a bright seam across the pipe at every tile.
        for(int x = -1; x <= w; x++){
            int cx = Mathf.clamp(x, 0, w - 1);
            sheet.set(sx + x, sy - 1, sheet.get(sx + cx, sy));
            sheet.set(sx + x, sy + h, sheet.get(sx + cx, sy + h - 1));
        }
        for(int y = 0; y < h; y++){
            sheet.set(sx - 1, sy + y, sheet.get(sx, sy + y));
            sheet.set(sx + w, sy + y, sheet.get(sx + w - 1, sy + y));
        }
        Shape s = new Shape();
        s.sx = sx;
        s.sy = sy;
        s.pw = w;
        s.ph = h;
        s.w = w / 4f;
        s.h = h / 4f;
        return s;
    }
}
