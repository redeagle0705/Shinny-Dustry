package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.graphics.g2d.*;
import arc.graphics.g2d.TextureAtlas.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;
import mindustry.graphics.CacheLayer.*;
import mindustry.graphics.Shaders.*;
import mindustry.world.*;
import mindustry.world.blocks.environment.*;

/**
 * Dry ground with a shader of its own, done the way the ice is (IceFx): the floors of every kind of ground are moved
 * into one cache layer whose shader is mshaders-ground.frag. A kind whose strength is 0, or everything when the switch
 * is off, goes back to the game's normal layer and is drawn exactly as before.
 *
 * One layer for all kinds: a layer with a shader costs a clear of the effect buffer, the tiles drawn into it, and that
 * buffer laid over the whole screen - once per frame for every layer that has a tile in view. With a layer per kind
 * (as it was) a varied map seen from far out paid that up to seven times; on a phone that was the largest cost of the
 * whole mod. Now it is paid once, and the shader reads which kind a pixel is from a picture of the map with one texel
 * per tile (kinds).
 *
 * The borders between these floors are drawn as the game draws them (all in one layer, like the normal layer). Where
 * the edge of one floor lies over a tile of another, the edge gets the effect of the tile it lies on.
 *
 * Ores. The game draws an ore with the floor it lies on, into the same layer - so the shader shaded it as part of that
 * floor, and its relief reads the picture as heights: lighter = higher. On dark rock an ore is lighter than the ground
 * and stood up as pebbles; on sand and grass, which are lighter than the ore, the same ore came out as holes dug into
 * the ground (the maker: "the ores look very different on sand and grass from the other tiles"). So the shader is told
 * where the ore is, exactly: the picture of the map also holds, for every tile, where in the game's sprite sheet the
 * ore sprite of that tile is, and the shader reads the sprite's alpha there. What is ore is raised above the ground it
 * lies on, whatever the two colours are, and is left out of what the wind and the cracks do to the ground.
 *
 * Ice. It had a layer of its own (IceFx), and so a second clear of the effect buffer and a second blit over the whole
 * screen in every frame with ice in view. Now (hidden setting mshaders-ice-merge, on by default) the ice floors are one
 * more kind here (8), with the look of mshaders-ice.frag; IceFx then keeps its layer empty. It needs two more texture
 * units for the mirror pictures (8 and 9): a card with fewer than ten keeps the ice in its own layer.
 */
public class FloorFx{
    /** One kind of ground: its number in the shader, its strength setting and the floors it covers (internal names). */
    static class Kind{
        final int id;
        final String setting, uniform;
        final String[] names;
        final Seq<Block> floors = new Seq<>();
        boolean applied;
        /** the ice: switched by its own setting (ShaderMod.iceOn), not by the ground's, and only when merged */
        boolean ice;

        Kind(int id, String setting, String... names){
            this.id = id;
            this.setting = setting;
            this.uniform = "u_a" + id;
            this.names = names;
        }

        Kind ice(){
            ice = true;
            return this;
        }
    }

    final Kind[] kinds = {
        new Kind(1, ShaderMod.floorRock, "stone", "crater-stone", "char", "basalt", "dirt", "dacite", "rhyolite", "rhyolite-crater",
            "rough-rhyolite", "regolith", "yellow-stone", "carbon-stone", "ferric-stone", "ferric-craters", "beryllic-stone",
            "crystalline-stone", "crystal-floor", "yellow-stone-plates", "red-stone", "dense-red-stone", "arkyic-stone", "shale"),
        new Kind(6, ShaderMod.floorHot, "hotrock", "magmarock"),
        new Kind(2, ShaderMod.floorSand, "sand-floor", "darksand"),
        new Kind(5, ShaderMod.floorGrass, "grass", "moss", "spore-moss"),
        new Kind(4, ShaderMod.floorSnow, "salt"),
        new Kind(3, ShaderMod.floorSnow, "snow", "ice-snow"),
        new Kind(7, ShaderMod.floorMetal, "metal-floor", "metal-floor-damaged", "metal-floor-2", "metal-floor-3", "metal-floor-4",
            "metal-floor-5", "dark-panel-1", "dark-panel-2", "dark-panel-3", "dark-panel-4", "dark-panel-5", "dark-panel-6",
            "metal-tiles-1", "metal-tiles-2", "metal-tiles-3", "metal-tiles-4", "metal-tiles-5", "metal-tiles-6", "metal-tiles-7",
            "metal-tiles-8", "metal-tiles-9", "metal-tiles-10", "metal-tiles-11", "metal-tiles-12", "metal-tiles-13"),
        // (ice-snow is left out, as in IceFx: it is snow with lumps of ice; it is snow here)
        new Kind(8, ShaderMod.iceStrength, "ice", "red-ice").ice(),
    };

    /** Whether the ice is drawn in this layer (one of the kinds) instead of a layer of its own (IceFx). */
    static boolean iceMerged(){
        FloorFx fx = current;
        return fx != null && fx.ready && fx.unitsForIce && Core.settings.getBool("mshaders-ice-merge", true);
    }

    /** The layer of the ground (null until made). */
    static CacheLayer layer(){
        return current == null ? null : current.layer;
    }

    /** enough texture units for the ice's mirror pictures too: the ground's shader reads eleven pictures with them, eight without (FEW_TEXTURES) */
    private boolean unitsForIce;
    private Scene scene;

    /** The one in use (for the weather on the ground, which needs to know what floor is where). */
    static FloorFx current;
    private ShaderLayer layer;
    private boolean ready;
    /** The kind of each floor, by the floor's id; 0 = none. */
    private byte[] kindOf = {};
    /**
     * Where the sprite of an overlay is in the sprite sheet, by the overlay's id: one entry per variant, x * 65536 + y
     * of its upper left corner in pixels; null = not an overlay drawn the game's plain way, or not on that sheet.
     */
    private int[][] oreAt = {};
    /** The sprite sheet those sprites are on (null = none), and how many pixels across such a sprite is. */
    private Texture oreSheet;
    private int oreSize;
    /**
     * Which kind the floor of every tile is, and where its ore sprite is: one texel per tile. The upper four bits of
     * red = the kind; the lower four bits of red and green = x of the ore sprite in the sheet, blue and alpha = y
     * (both 0 = no ore). (Four bits for the kind since the ice is one: x had thirteen, the sheets are 4096 wide.)
     */
    private Pixmap pixmap;
    private Texture texture;
    private boolean dirty;

    public boolean ready(){
        return ready;
    }

    public void init(Scene scene){
        current = this;
        this.scene = scene;
        try{
            unitsForIce = Gl.getInt(Gl.maxTextureImageUnits) >= 11 && !Core.settings.getBool("mshaders-test-fewunits", false);
        }catch(Throwable t){
            unitsForIce = false;
        }
        try{
            layer = new ShaderLayer(new GroundShader(this, (unitsForIce ? "" : "#define FEW_TEXTURES\n") + ShaderMod.source("mshaders-ground.frag")), false){
                // timed for the developer option "time of each step": the floor tiles of these kinds and the shader over them
                @Override
                public void begin(){
                    Clock.begin("ground");
                    super.begin();
                }

                @Override
                public void end(){
                    super.end();
                    plainOresDone();
                    Clock.end();
                }
            };
            kindOf = new byte[Vars.content.blocks().size];
            for(Kind kind : kinds){
                for(String name : kind.names){
                    Block floor = Vars.content.block(name);
                    if(floor != null && floor.isFloor()){
                        kind.floors.add(floor);
                        kindOf[floor.id] = (byte)kind.id;
                    }
                }
            }
        }catch(Throwable t){
            Log.err("[mshaders] ground shader unavailable, the ground stays as it is", t);
            return;
        }
        // CacheLayer.add() puts a layer right in front of the game's normal layer
        CacheLayer.add(layer);
        ready = true;
        Events.on(WorldLoadEvent.class, e -> rebuild());
        Events.on(TileFloorChangeEvent.class, e -> changed(e.tile));
        Events.on(TileOverlayChangeEvent.class, e -> changed(e.tile));
        apply();
        Events.run(Trigger.preDraw, this::apply);
    }

    /** Moves each kind into the shader layer or back, as the settings say; the floor is cached again only if something changed. */
    private void apply(){
        boolean on = Core.settings.getBool(ShaderMod.floorsOn, true), changed = false;
        CacheLayer iceLayer = IceFx.layer();
        for(Kind kind : kinds){
            boolean want = kind.ice ? iceMerged() && Core.settings.getBool(ShaderMod.iceOn, true) : on && Core.settings.getInt(kind.setting, 100) > 0;
            if(want == kind.applied) continue;
            kind.applied = want;
            changed = true;
            for(Block floor : kind.floors){
                // leave it alone if another mod has put the floor into a layer of its own (the ice's own layer is ours to
                // take it from: IceFx gives it up in the same frame, in whichever order the two run)
                if(want){
                    if(floor.cacheLayer == CacheLayer.normal || (iceLayer != null && floor.cacheLayer == iceLayer)) floor.cacheLayer = layer;
                }else if(floor.cacheLayer == layer){
                    floor.cacheLayer = CacheLayer.normal;
                }
            }
        }
        // (which floors are in this layer decides which edges the game draws: the picture of edges is made anew)
        if(changed) layersChanged = true;
        if(changed && ShaderMod.inWorld()) Vars.renderer.blocks.floor.reload();
    }

    private int value(Tile tile){
        int id = tile.floorID(), over = tile.overlayID(), x = 0, y = 0;
        if(over > 0 && over < oreAt.length && oreAt[over] != null){
            // the variant the game draws there (OverlayFloor.drawBase)
            int[] variants = oreAt[over];
            int at = variants[Mathf.randomSeed(tile.pos(), 0, Math.max(0, variants.length - 1))];
            x = at >>> 16;
            y = at & 0xffff;
        }
        // row 0 of the pixmap is v = 0 of the texture, so tile y needs no flipping
        return ((id >= 0 && id < kindOf.length ? kindOf[id] * 16 : 0) | x >> 8) << 24 | (x & 0xff) << 16 | (y >> 8) << 8 | (y & 0xff);
    }

    /**
     * Looks up where the sprites of the ores are. Only overlays the game draws its plain way (one sprite of a variant,
     * one tile large: whatever still draws with OverlayFloor.drawBase; no wall ores, which lie on walls), all on one
     * sheet and of one size.
     */
    private void findOres(){
        oreAt = new int[Vars.content.blocks().size][];
        oreSheet = null;
        oreSize = 0;
        for(Block block : Vars.content.blocks()){
            if(!(block instanceof OverlayFloor) || ((OverlayFloor)block).wallOre) continue;
            // (most ores are anonymous subclasses of OreBlock - "new OreBlock(item){{ ... }}" - so the class itself
            // says nothing: what counts is that the drawing is still OverlayFloor's)
            try{
                if(block.getClass().getMethod("drawBase", Tile.class).getDeclaringClass() != OverlayFloor.class) continue;
            }catch(Throwable t){
                continue;
            }
            TextureRegion[] regions = block.variantRegions;
            if(regions == null || regions.length == 0 || block.variants <= 0) continue;
            int[] at = new int[regions.length];
            boolean fits = true;
            for(int i = 0; i < regions.length && fits; i++){
                TextureRegion region = regions[i];
                if(region == null || !region.found() || region.texture == null || region.width != region.height || region.width <= 0){
                    fits = false;
                    break;
                }
                if(oreSheet == null){
                    oreSheet = region.texture;
                    oreSize = region.width;
                }
                int x = Math.round(Math.min(region.u, region.u2) * region.texture.width), y = Math.round(Math.min(region.v, region.v2) * region.texture.height);
                fits = region.texture == oreSheet && region.width == oreSize && x < 4096 && y < 65536 && x + y > 0;
                at[i] = x << 16 | y;
            }
            if(fits) oreAt[block.id] = at;
            else Log.info("[mshaders] overlay @ is not on the ore sheet (@ variants, class @)", block.name, regions.length, block.getClass().getSimpleName());
        }
        int found = 0;
        for(int[] at : oreAt) if(at != null) found++;
        Log.info("[mshaders] ores: @ overlay(s) found on a sheet of @x@, @ px each", found, oreSheet == null ? 0 : oreSheet.width, oreSheet == null ? 0 : oreSheet.height, oreSize);
    }

    private void rebuild(){
        int w = Vars.world.width(), h = Vars.world.height();
        if(texture != null) texture.dispose();
        if(pixmap != null) pixmap.dispose();
        texture = null;
        pixmap = null;
        if(w <= 0 || h <= 0) return;
        try{
            findOres();
        }catch(Throwable t){
            Log.err("[mshaders] the ores are not found in the sprite sheet, they are shaded as the ground is", t);
            oreAt = new int[0][];
            oreSheet = null;
        }
        pixmap = new Pixmap(w, h);
        for(Tile tile : Vars.world.tiles){
            pixmap.set(tile.x, tile.y, value(tile));
        }
        texture = new Texture(pixmap);
        texture.setFilter(TextureFilter.nearest, TextureFilter.nearest);
        dirty = false;
        layersChanged = false;
        rebuildEdges(w, h);
    }

    private void changed(Tile tile){
        if(pixmap == null || tile == null || tile.x < 0 || tile.y < 0 || tile.x >= pixmap.width || tile.y >= pixmap.height) return;
        int now = value(tile);
        if(pixmap.get(tile.x, tile.y) != now){
            pixmap.set(tile.x, tile.y, now);
            dirty = true;
        }
        // the edges: this tile's own texel, and whether it and the eight round it have an edge drawn over them
        if(edgePix != null){
            for(int dx = -1; dx <= 1; dx++){
                for(int dy = -1; dy <= 1; dy++){
                    Tile t = Vars.world.tile(tile.x + dx, tile.y + dy);
                    if(t == null) continue;
                    int v = edgeValue(t);
                    if(edgePix.get(t.x, t.y) != v){
                        edgePix.set(t.x, t.y, v);
                        edgeDirty = true;
                    }
                }
            }
        }
    }

    // ---- edges ----
    // Where two floors meet, the game draws the edge of one over the tile of the other (Floor.drawEdges): the floor
    // whose blend id is higher reaches into its neighbour with the matching part of its "-edge" sprite (3x3 parts of a
    // tile each; the middle one is the floor's own tile). The shader went by the tile alone, so such an edge took the
    // look of the tile under it: a strip of grass along the border with no wind and no blades standing, sand with no
    // ripples, and the look stopped short at the tile line (the maker: "the effect does not reach the middle, the
    // corners are left half done"). Now the shader works out, as the game does, which neighbour's edge covers each
    // pixel - reading that edge sprite's alpha there - and gives the pixel that floor's look.
    //
    // One more picture, one texel per tile (on top of the rows of the map, a table of the floors):
    //   tile texel  red = floor id (low 8 bits); green = floor id (high 6 bits) | 64 if an edge lies on this tile |
    //               128 if this floor draws its edges out here (Floor.drawEdgeOut, and it is in this layer: the game
    //               draws an edge only between floors of the same layer); blue, alpha = its blend id + 1 (realBlendId)
    //   table texel (floor id i at x = i % width, y = height + i / width): red = 32 if the floor has edge sprites on
    //               the sheet | x of the edge sprite (high 5 bits); green = x (low 8 bits); blue, alpha = y
    private Pixmap edgePix;
    private Texture edgeTex;
    private boolean edgeDirty, layersChanged;
    /** by floor id: x << 16 | y of the floor's edge sprite on the ore sheet, -1 = none there */
    private int[] edgeAt = {};

    private int edgeValue(Tile tile){
        Floor floor = tile.floor();
        int id = floor.id;
        boolean out = floor.drawEdgeOut && floor.cacheLayer == layer;
        int blend = Mathf.clamp(floor.realBlendId(tile) + 1, 0, 65535);
        boolean covered = false;
        for(Point2 p : Geometry.d8){
            Tile n = tile.nearby(p);
            if(n == null || n.floor() == floor) continue;
            Floor other = n.floor();
            if(!other.drawEdgeOut || other.cacheLayer != floor.cacheLayer || edgeAt.length <= other.id || edgeAt[other.id] < 0) continue;
            int otherBlend = Mathf.clamp(other.realBlendId(n) + 1, 0, 65535);
            if(otherBlend > blend || edgeAt.length <= id || edgeAt[id] < 0){
                covered = true;
                break;
            }
        }
        int g = (id >> 8 & 63) | (covered ? 64 : 0) | (out ? 128 : 0);
        return (id & 0xff) << 24 | g << 16 | (blend >> 8) << 8 | (blend & 0xff);
    }

    /** Where the edge sprite of each floor is on the ore sheet (the sprite of its blend group, as Floor.edges does). */
    private void findEdges(){
        edgeAt = new int[Vars.content.blocks().size];
        java.util.Arrays.fill(edgeAt, -1);
        if(oreSheet == null) return;
        int found = 0;
        for(Block block : Vars.content.blocks()){
            if(!(block instanceof Floor floor) || floor.blendGroup == null) continue;
            AtlasRegion region = Core.atlas.find(floor.blendGroup.name + "-edge");
            if(region == null || !region.found() || region.texture != oreSheet || region.width != 96 || region.height != 96) continue;
            int x = region.getX(), y = region.getY();
            if(x >= 8192 || y >= 65536) continue;
            edgeAt[block.id] = x << 16 | y;
            found++;
        }
        Log.info("[mshaders] floor edges: @ floor(s) with an edge sprite on the sheet", found);
    }

    private void rebuildEdges(int w, int h){
        if(edgeTex != null) edgeTex.dispose();
        if(edgePix != null) edgePix.dispose();
        edgeTex = null;
        edgePix = null;
        try{
            findEdges();
            int n = Vars.content.blocks().size, rows = (n + w - 1) / w;
            edgePix = new Pixmap(w, h + rows);
            for(Tile tile : Vars.world.tiles) edgePix.set(tile.x, tile.y, edgeValue(tile));
            for(int i = 0; i < n; i++){
                int at = edgeAt[i];
                int v = at < 0 ? 0 : (32 | (at >>> 16) >> 8) << 24 | ((at >>> 16) & 0xff) << 16 | ((at & 0xffff) >> 8) << 8 | (at & 0xff);
                edgePix.set(i % w, h + i / w, v);
            }
            edgeTex = new Texture(edgePix);
            edgeTex.setFilter(TextureFilter.nearest, TextureFilter.nearest);
            edgeDirty = false;
        }catch(Throwable t){
            Log.err("[mshaders] floor edges keep the look of the tile under them", t);
            if(edgePix != null) edgePix.dispose();
            edgePix = null;
            edgeTex = null;
        }
    }

    /** @return the picture of edges (call after {@link #kinds()}); null = none */
    Texture edges(){
        if(edgeTex != null && edgeDirty){
            // (an upload binds it to the active unit: to 4, where the ground shader puts it)
            Gl.activeTexture(Gl.texture4);
            edgeTex.draw(edgePix);
            edgeDirty = false;
        }
        return edgeTex;
    }

    /** @return the picture of kinds, brought up to date; null when there is no world */
    Texture kinds(){
        if(texture == null || layersChanged || pixmap.width != Vars.world.width() || pixmap.height != Vars.world.height()) rebuild();
        if(texture != null && dirty){
            // an upload binds the picture to the active texture unit: to 2, where the ground shader puts it anyway (on
            // whichever unit happened to be active it could take the place of another effect's picture for the frame)
            Gl.activeTexture(Gl.texture2);
            texture.draw(pixmap);
            dirty = false;
        }
        return texture;
    }

    private static int oreSampler;
    private static final IntSeq oreUnits = new IntSeq();

    /**
     * The ore sheet is read without its half-size copy (Mips) and without anisotropic filtering, as it was before the
     * copies: on the texture unit given, until {@link #plainOresDone()}. The shader works out where to read for each
     * tile - the place jumps from one ore sprite to another (or none) at every tile edge. The graphics card takes such a
     * jump between two screen pixels for a picture shrunk hundreds of times, and there read the copy, and across a wide
     * stretch of the sheet: along every edge of an ore tile a line of ore where there is none, or none where there is
     * (the maker: "now only the ores still have the grid").
     * A sampler object (OpenGL 3.3) on that unit does it, leaving the sheet itself as it is for everything else drawn
     * from it. Without OpenGL 3 nothing is done (there are no copies then either: Mips makes them on desktop only).
     */
    static void plainOres(int unit, Texture ores){
        // (the hidden setting is for comparing: off = the sheet is read with its copies, as it was)
        if(Core.gl30 == null || oreSampler < 0 || !Core.settings.getBool("mshaders-ore-plain", true)) return;
        // Sampler objects came with OpenGL 3.3 (or the extension). On a 3.0 - 3.2 driver without it the call would
        // jump to nothing and take the game down, which no catch can stop: ask first.
        if(oreSampler == 0 && !(Core.graphics.getGLVersion().atLeast(3, 3) || Core.graphics.supportsExtension("GL_ARB_sampler_objects"))){
            oreSampler = -1;
            return;
        }
        try{
            if(oreSampler == 0){
                java.nio.IntBuffer id = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
                Core.gl30.glGenSamplers(1, id);
                oreSampler = id.get(0);
                // GL_TEXTURE_WRAP_S, _T: GL_CLAMP_TO_EDGE
                Core.gl30.glSamplerParameteri(oreSampler, 0x2802, 0x812F);
                Core.gl30.glSamplerParameteri(oreSampler, 0x2803, 0x812F);
            }
            // the filter the sheet has up close (Linear Filtering or not), for both; GL_TEXTURE_MAX_ANISOTROPY_EXT 1
            int filter = ores.getMagFilter().glEnum;
            Core.gl30.glSamplerParameteri(oreSampler, 0x2801, filter);
            Core.gl30.glSamplerParameteri(oreSampler, 0x2800, filter);
            Core.gl30.glSamplerParameterf(oreSampler, 0x84FE, 1f);
            Gl.getError();
            Core.gl30.glBindSampler(unit, oreSampler);
            oreUnits.add(unit);
        }catch(Throwable t){
            Log.err("[mshaders] the ore sheet is read as it is", t);
            oreSampler = -1;
        }
    }

    /** Takes the sampler of {@link #plainOres} off its units again: call after the layer has been drawn. */
    static void plainOresDone(){
        if(oreUnits.isEmpty() || Core.gl30 == null) return;
        for(int i = 0; i < oreUnits.size; i++) Core.gl30.glBindSampler(oreUnits.get(i), 0);
        oreUnits.clear();
    }

    /**
     * The ores for another floor's shader (the ice's): the picture of kinds and the ore sheet on the texture units
     * given, and the uniforms that read them - so an ore lying on ice stands up as it does on any other ground. Call
     * before the shader binds its own pictures (a pending upload here goes through unit 2); leaves unit 0 active.
     */
    static void bindOres(arc.graphics.gl.Shader s, int kindsUnit, int oresUnit){
        FloorFx fx = current;
        Texture kinds = fx == null || !fx.ready ? null : fx.kinds();
        Texture ores = kinds == null ? null : fx.oreSheet;
        boolean lift = ores != null && Core.settings.getBool("mshaders-ore-lift", true);
        if(kinds != null) kinds.bind(kindsUnit);
        if(lift){
            ores.bind(oresUnit);
            plainOres(oresUnit, ores);
        }
        Gl.activeTexture(Gl.texture0);
        if(s.hasUniform("u_kinds")) s.setUniformi("u_kinds", kindsUnit);
        if(s.hasUniform("u_ores")) s.setUniformi("u_ores", oresUnit);
        if(s.hasUniform("u_tiles")) s.setUniformf("u_tiles", kinds == null ? 0f : kinds.width, kinds == null ? 0f : kinds.height);
        if(s.hasUniform("u_sheet")) s.setUniformf("u_sheet", lift ? ores.width : 0f, lift ? ores.height : 0f);
        if(s.hasUniform("u_oreSize")) s.setUniformf("u_oreSize", fx == null ? 0f : fx.oreSize);
        if(s.hasUniform("u_px")) s.setUniformf("u_px", Core.camera.width / Math.max(Core.graphics.getWidth(), 1));
        if(s.hasUniform("u_relief")) s.setUniformf("u_relief", ShaderMod.percent(ShaderMod.floorRelief, 100));
        if(s.hasUniform("u_sunDir")) s.setUniformf("u_sunDir", ShaderMod.sunX(), ShaderMod.sunY());
    }

    static class GroundShader extends SurfaceShader{
        final FloorFx owner;

        GroundShader(FloorFx owner, String source){
            super(ShaderMod.source("screenspace.vert"), source);
            this.owner = owner;
        }

        @Override
        public void apply(){
            Texture kinds = owner.kinds();
            if(kinds != null) kinds.bind(2);
            Texture ores = kinds == null ? null : owner.oreSheet;
            if(ores != null){
                ores.bind(3);
                plainOres(3, ores);
            }
            // (the hidden setting is for comparing: off = an edge takes the look of the tile under it, as it did)
            Texture edges = ores == null || !Core.settings.getBool("mshaders-floor-edges", true) ? null : owner.edges();
            if(edges != null) edges.bind(4);
            super.apply(); // u_campos, u_resolution, u_time, u_noise; ends with texture unit 0 active
            Gl.activeTexture(Gl.texture0);
            if(hasUniform("u_kinds")) setUniformi("u_kinds", 2);
            if(hasUniform("u_tiles")) setUniformf("u_tiles", kinds == null ? 0f : kinds.width, kinds == null ? 0f : kinds.height);
            if(hasUniform("u_ores")) setUniformi("u_ores", 3);
            // (the hidden setting is for comparing: off = the ores are shaded as part of the ground, as they were)
            boolean lift = ores != null && Core.settings.getBool("mshaders-ore-lift", true);
            if(hasUniform("u_sheet")) setUniformf("u_sheet", lift ? ores.width : 0f, lift ? ores.height : 0f);
            if(hasUniform("u_oreSize")) setUniformf("u_oreSize", owner.oreSize);
            if(hasUniform("u_edges")) setUniformi("u_edges", 4);
            if(hasUniform("u_edgeSize")) setUniformf("u_edgeSize", edges == null ? 0f : edges.width, edges == null ? 0f : edges.height);
            if(hasUniform("u_edgeSheet")) setUniformf("u_edgeSheet", ores == null ? 0f : ores.width, ores == null ? 0f : ores.height);
            for(Kind kind : owner.kinds){
                if(hasUniform(kind.uniform)) setUniformf(kind.uniform, ShaderMod.percent(kind.setting, 100));
            }
            if(hasUniform("u_px")) setUniformf("u_px", Core.camera.width / Math.max(Core.graphics.getWidth(), 1));
            if(hasUniform("u_relief")) setUniformf("u_relief", ShaderMod.percent(ShaderMod.floorRelief, 100));
            if(hasUniform("u_sunDir")) setUniformf("u_sunDir", ShaderMod.sunX(), ShaderMod.sunY());
            Skies.applyGround(this);
            // the ice, when it is one of the kinds: its strength and the mirror pictures (units 8 and 9; as IceFx does)
            boolean ice = false;
            for(Kind kind : owner.kinds) if(kind.ice) ice = kind.applied;
            boolean mirror = ice && owner.scene != null && Core.settings.getBool(ShaderMod.reflectOn, true) && owner.scene.bindReflection(this, 8, 9);
            Gl.activeTexture(Gl.texture0);
            if(hasUniform("u_ice")) setUniformf("u_ice", ice ? ShaderMod.percent(ShaderMod.iceStrength, 100) : 0f);
            if(hasUniform("u_reflect")) setUniformf("u_reflect", mirror ? ShaderMod.percent(ShaderMod.reflectStrength, 100) : 0f);
        }
    }
}
