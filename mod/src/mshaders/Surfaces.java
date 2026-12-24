package mshaders;

import arc.*;
import arc.files.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.Rect;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.part.*;
import mindustry.entities.units.WeaponMount;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.UnitType;
import mindustry.type.Weapon;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.units.*;
import mindustry.world.draw.*;

/**
 * Which way each pixel of a block's surface points, so the block can be lit by calculation instead of by the shading
 * painted into its sprite. A picture per sprite says so, in one of two ways:
 *
 *   - a NORMAL MAP: the colour is the direction (red = left 0 .. right 255, green = down 0 .. up 255, blue = towards
 *     the viewer; flat is 128,128,255; transparent where the sprite is);
 *   - a HEIGHT MAP: the brightness is how high the pixel stands (black = low, white = high; transparent where the
 *     sprite is). Easier to draw - no angles to work out. The lean of each pixel is worked out while drawing, from
 *     the heights around it on the screen (mshaders-shape.frag): a pixel faces away from its higher neighbours.
 *
 * The game draws only colour. To know, for every pixel of the screen, which way the surface there points, the maps of
 * the buildings in view are drawn a second time - only those buildings - into a picture of their own ({@link #draw}).
 * HOW: by letting the game draw each of those buildings once more, with a brush of the mod's own in its hand
 * ({@link Catcher}): every sprite the game lays down - where, how large, turned how far, mirrored or not, on which
 * layer - is caught, and where that sprite has a map, the map is laid down in its place. So a drill's rotator, a
 * turbine, the barrels of a turret, the frame of a conveyor, a door standing open are all where the game puts them,
 * with no rule of the mod's own for any kind of block ("read what each part has once at load, then no exceptions are
 * needed"). Before, each kind of block had a rule of its own here, and a block the rules did not know (the water
 * extractor, a pump and not a drill) had only its base shaded.
 *   - What the game draws on the turret layer (the heads of turrets and mass drivers, and their parts) it draws later
 *     than the buildings: those go into a picture of their own, laid on once the game has drawn the heads
 *     ({@link #drawHeads}).
 *   - Left out: sprites laid on as light (another blending: glow, heat) or see-through (a shadow, the fading copy of a
 *     spinning sprite), and anything above the turret layer.
 *   - Drawn a second time, a building must not change: the game's clock stands still meanwhile (Time.delta = 0: a
 *     water extractor turns its rotator on in its draw(), and would turn twice as fast) and lights are not taken.
 * A sprite that is turned or mirrored has its directions turned and mirrored with it (both travel in the sprite's
 * colour, mshaders-normals.frag). The shading pass then reads that picture.
 *
 * Files, by sprite name (the name the game's own sprite has):
 *   normal maps:  mshaders-normals/<sprite>.png  in the game's data folder, then  normals/<sprite>.png  in the mod;
 *   height maps:  mshaders-heightmaps/<sprite>.png  in the data folder, then  heightmaps/<sprite>.png  in the mod.
 *   gloss maps:   mshaders-gloss/<sprite>.png  in the data folder, then  gloss/<sprite>.png  in the mod - a picture
 *                 that says how glossy each pixel of that sprite is: black = matt, mid grey = half polished,
 *                 white = polished metal. Where it is transparent, and for a sprite without one, the
 *                 pixel is as glossy as the table of gloss by colour says for the colour the sprite has there
 *                 (GlossColors.java, mshaders/gloss-colors.properties) - so a map is needed only where one colour
 *                 shines in two ways - and where the table says nothing, as glossy as the block is as a whole
 *                 (Gloss.java: what it is built from). It goes along
 *                 with the sprite's normal or height map and does nothing without one.
 * (The data folder comes first so a picture can be tried without rebuilding the mod.)
 * FOLDERS INSIDE THOSE FOLDERS: a picture is found by its name alone, however deep it lies - so the pictures can be
 * sorted the way the game sorts its sprites and the way sprites-override/ has to be
 * (gloss/blocks/distribution/conveyors/conveyor-0-0.png, normals/units/weapons/missiles-mount.png), or lie loose as
 * before. Where one name is there twice in a folder, the picture saved last counts ({@link #shelf}).
 *
 * DRAWING WITH THE GAME OPEN: those folders are looked at twice a second, and when a picture in them has been saved,
 * added or removed, all maps are read again - what is on screen changes within a second or two, without a restart.
 * One more folder can be watched: a folder laid out like the mod's own assets (normals/, heightmaps/, gloss/,
 * sprites-override/), named in a one-line file "mshaders-watch.txt" in the data folder or in the mod's folder
 * ({@link #watched}). Its pictures come before the mod's own - unless the mod's own copy was saved later: of those
 * two, the one saved last counts. (The data folder still comes before both.) The maker's deploy script puts that file there, pointing at the folder the
 * pictures are drawn in; the jar that is published has none.
 * Sprite names: any sprite a block draws with, by its own name - <name>, <name>-rotator, <name>-top, <name>-turbine,
 * <name>-open, block-<size> (the base plate turrets share), factory-top-<size>, conduit-top-<shape>, scrap-wall2, ...
 * At load the block is looked through for them ({@link #spritesOf}: its fields, its drawer, the parts of a turret).
 * Numbered twice (a conveyor: <name>-<shape 0..6>-<frame 0..3>), a picture without the last number serves every frame
 * (<name>-<shape>), and a frame without a picture uses the nearest frame that has one, so the shading does not blink
 * while the belt runs.
 * Where a sprite has both kinds of map, the setting "prefer height maps" picks.
 *
 * UNITS have maps the same way, in the same folders, by the names of their sprites:
 *   <unit>            its body (the sprite points up; the game turns it to where the unit looks);
 *   <weapon>          each of its weapons, by the weapon's own sprite name - "large-weapon" serves every unit that
 *                     carries that weapon. The game draws one sprite for both sides, flipped on one of them;
 *   <unit>-leg, <unit>-base   for a unit that walks on two legs: the leg (one sprite, flipped for the other side) and
 *                     the hip the body sits on;
 *   <unit>-treads     for a tank: its treads;
 *   <unit>-leg, -leg-base, -foot, -joint, -joint-base, -base   for a unit on many legs: the upper part of a leg (hip to
 *                     knee) and the lower (knee to foot; -leg serves for both when the game has no -leg-base) - each
 *                     drawn pointing right and stretched along its length, mirrored across it for the legs of one side -
 *                     the foot, the knee, where a leg meets the body, and the base the body sits on.
 *   <unit>-segment0, -segment1...   for a unit that crawls (latum, renale: UnitType.drawCrawl): each piece of its
 *                     tail, pointing up like the body and turned the way the game turns that piece.
 *   <weapon>-blade, <unit>-side...   the moving parts of a weapon or a body (RegionPart: conquer, obviate, collaris...),
 *                     each by its own sprite's name, laid where the game draws it at that moment ({@link #drawParts}).
 * The cell in the team's colour needs none: it lies on the body and takes the body's shading. A weapon without a map
 * of its own does NOT take the body's shading: it is a thing of its own lying on the body, so its shape is cut out of
 * the body's map and it keeps the look the game gives it. Units move about on
 * several layers, later than the buildings, so their maps go into a picture of their own, once per layer the game
 * draws such units on ({@link #collectUnits}, {@link #drawUnits}).
 */
public class Surfaces{
    /** The two kinds of picture, and the folders they are looked for in. */
    private static final int byNormal = 0, byHeight = 1;
    private static final String[] folders = {"normals", "heightmaps"};
    /** The folder of the pictures that say how glossy each pixel is; found by the same sprite names. */
    private static final String glossFolder = "gloss";
    /** The folder of the sprites drawn for this mod: gloss by colour goes by their colours (GlossColors.java). */
    private static final String spriteFolder = "sprites-override";
    /** True while the gloss maps are left out and the table of gloss by colour alone counts (a developer option, to compare). */
    private boolean mapsOff;
    private int byColour;
    /**
     * How the gloss travels: in the blue of every pixel, beside what the pixel is. A direction needs only its red and
     * green (the part pointing up follows from them), a height only its red - so blue is free, and is split in two:
     *   blue 0 .. 0.3    a height;     gloss = blue / 0.3
     *   blue 0.6 .. 1    a direction;  gloss = (blue - 0.6) / 0.4
     * The gap in between is what tells the two kinds apart (mshaders-normals.frag, mshaders-shape.frag).
     * That is the picture of the frame. In the pictures kept here one more thing has to be said: "this pixel has no
     * gloss of its own, it takes the block's". That is the very top of each range; a pixel's own gloss fills the
     * range up to "ownShare" of it (mshaders-normals.frag puts the block's gloss in where it finds the top).
     */
    private static final float heightBlue = 0.3f, normalBlue = 0.6f, ownShare = 0.88f;
    /** How glossy the block being drawn is (Gloss.of): it rides along in the alpha of each sprite's colour. */
    private float shine = Gloss.plain;

    /** Per block: its sprites that have a map, by sprite name, each [byNormal] and [byHeight] (null without that kind). */
    private final ObjectMap<Block, ObjectMap<String, TextureRegion[]>> layers = new ObjectMap<>();
    /** Conveyors drawn in this frame that carry items (filled by draw, used by drawCovers). */
    private final Seq<Conveyor.ConveyorBuild> carrying = new Seq<>();
    /** Buildings that one of those items reaches under (filled by drawCovers, used by eraseOver and redrawOver). */
    private final Seq<Building> over = new Seq<>();

    /** One sprite the game laid down while a building was drawn again, and the map laid down in its place. */
    private static final class Shot{
        TextureRegion map;
        /** As the game handed them to its batch: the lower left corner, the point it turns about, the size (negative: mirrored). */
        float x, y, originX, originY, width, height, degrees;
        /** The layer the game drew it on, and how glossy its block is. */
        float z, shine;
        /** A construction site's piece: its own part of the map (Assembly via piece()). */
        final TextureRegion cut = new TextureRegion();
        /** A unit's part without a map: its own sprite, to empty the picture where it lies (map is null then). */
        TextureRegion sprite;
    }
    /** Caught for the picture of the buildings, and for the picture of the heads (drawHeads; kept until the next frame). */
    private final Seq<Shot> shots = new Seq<>(), headShots = new Seq<>(), spare = new Seq<>();
    /** Copies of the maps the game draws over the robot arms (a factory's top, blockOver + 0.1): laid again after the
     * arms are wiped out (layOverArms), as the wipe took them too - an arm-shaped flat patch on the top's beams (the
     * maker: "it still shows"). */
    private final Seq<Shot> overArms = new Seq<>();
    /** The unit being made in a factory or reconstructor, in its shape (its blueprint, the parts put on it - with or
     * without a map of their own): the building's map is wiped there (eraseUnits), so the unit is not shaded with the
     * relief of the floor under it (the maker: "the building's normal map is laid over the unit being made"). */
    private final Seq<Shot> unitCovers = new Seq<>();
    private long coverFrame = -1;
    /** The one the game's frame uses (Scene's): Assembly notes the pieces of construction sites here. */
    static Surfaces live;
    /**
     * Pieces of construction sites (Assembly: the blocks being put together), noted while the frame is queued, laid by
     * layPieces when it is played back (the maker: "while building and removing, the normal maps are gone").
     */
    private final Seq<Shot> pieces = new Seq<>();
    /** Where caught() puts what lies below the turret layer: shots, or pieces while a site's turret parts are caught. */
    private Seq<Shot> below = shots;
    private static final java.util.Comparator<Shot> shotsByLayer = (a, b) -> Float.compare(a.z, b.z);
    /** The maps of the block being drawn again (null: catch nothing), and whether what it draws on the turret layer is wanted. */
    private ObjectMap<String, TextureRegion[]> catching;
    /** the building being drawn a second time (capture), if it is one; null for a part (catchPart) */
    private Building catchingBuild;
    private boolean catchHeads;
    /** Blocks the game could not draw a second time (an error in their draw()): left out from then on. */
    private final ObjectSet<Block> broken = new ObjectSet<>();
    private final Catcher catcher = new Catcher();
    /** mshaders-test-surflog: the blocks already told about, and what the one being drawn lays down. */
    private final ObjectSet<Block> told = new ObjectSet<>();
    private StringBuilder telling;

    /**
     * The brush put in the game's hand while a building is drawn a second time: it draws nothing, it only notes each
     * sprite (Draw.rect and all that leads to it ends here) with the layer, colour and blending set at that moment.
     */
    private final class Catcher extends Batch{
        @Override
        protected void draw(Texture texture, float[] spriteVertices, int offset, int count){
            // shapes (Fill, Lines) and meshes: not sprites, nothing to look up
        }

        @Override
        protected void draw(TextureRegion region, float x, float y, float originX, float originY, float width, float height, float rotation){
            if(partsOf != null) caughtPart(region, x, y, originX, originY, width, height, rotation, z, getPackedColor(), blending);
            else caught(region, x, y, originX, originY, width, height, rotation, z, getPackedColor(), blending);
        }

        @Override
        protected void flush(){
        }

        @Override
        protected void setupMatrices(){
            // (no shader of its own to hand a projection to)
        }
    }
    /** The shading of the heads is laid on this much above the turret layer (Scene.queue); parts the game draws later than that are left out. */
    public static final float headPassOffset = 0.05f;
    private Texture atlas;
    private Boolean filtered;

    /** The pictures of one kind of unit: for each of its sprites [byNormal] and [byHeight], or null without any. */
    private static class UnitLook{
        TextureRegion[] body, leg, hip, treads;
        /** Units on many legs (UnitType.drawLegs): the foot, the lower part of a leg, the knee, where a leg meets the body. */
        TextureRegion[] foot, legBase, joint, jointBase;
        /** One per weapon of the unit type, in the order of the unit's mounts. */
        TextureRegion[][] weapons;
        /** Units that crawl (UnitType.drawCrawl): one per piece of the tail, UnitType.segments of them. */
        TextureRegion[][] segments;
        /** The moving parts (RegionPart) of the body and the weapons, by sprite name; null if none of them has a picture. */
        ObjectMap<String, TextureRegion[]> parts;
        /** The names of all their sprites, with or without a picture (only with parts). */
        ObjectSet<String> partNames;
        /** How far from the unit's own layer those weapons with a picture lie that need a shading pass of their own (passAt). */
        final FloatSeq far = new FloatSeq();
        /** How glossy the unit is as a whole (Gloss.of). */
        float gloss;
    }
    /** The kinds of unit that have a picture for at least one of their sprites. */
    private final ObjectMap<UnitType, UnitLook> looks = new ObjectMap<>();
    /** The units' maps by sprite name (body, legs, weapons...), and how glossy their unit is: for the parts of a unit
     * being put together in a factory or reconstructor (FactoryAssembly, ReconAssembly - the maker: "while it is made
     * no normal map is on, it went bald") */
    private final ObjectMap<String, TextureRegion[]> unitNamed = new ObjectMap<>();
    private final ObjectFloatMap<String> unitShine = new ObjectFloatMap<>();
    /** The units in view that have pictures, lowest first (collectUnits), and the layers the game draws them on. */
    private final Seq<Unit> units = new Seq<>();
    private final FloatSeq unitLayers = new FloatSeq();
    /**
     * How far above the layer of its units their shading is laid on: past the 0.01 by which larger units lie above
     * smaller ones and past the weapons that are drawn a little above their unit (Weapon.layerOffset up to 0.02).
     */
    public static final float unitPassOffset = 0.035f;

    /** The pictures read so far while loading: each file is read once, however many sprites it serves. */
    private final Seq<Pixmap> maps = new Seq<>();
    private final ObjectIntMap<String> known = new ObjectIntMap<>();
    private final int[] found = new int[2];
    private int glossMaps;

    public void init(){
        live = this;
        Events.run(mindustry.game.EventType.Trigger.draw, this::drawMapCheck);
        try{
            load();
        }catch(Throwable t){
            layers.clear();
            looks.clear();
            Log.err("[mshaders] normal and height maps unreadable, blocks keep their painted shading", t);
        }
        try{
            read = last = holding();
        }catch(Throwable ignored){
        }
    }

    /**
     * The same filtering the game gives its own sprites (Graphics > Linear Filtering): with it a turned sprite has smooth
     * edges. Read pixel by pixel instead, the shading of a turned rotator came out in jagged steps over smooth colour.
     */
    /** One pixel of the texture all maps are in, in texture coordinates (0 while there is none). */
    public float texelX(){
        return atlas == null ? 0f : 1f / atlas.width;
    }

    public float texelY(){
        return atlas == null ? 0f : 1f / atlas.height;
    }

    private void applyFilter(){
        boolean linear = Core.settings.getBool("linear", true);
        if(atlas == null || (filtered != null && filtered == linear)) return;
        filtered = linear;
        TextureFilter filter = linear ? TextureFilter.linear : TextureFilter.nearest;
        atlas.setFilter(filter, filter);
    }

    /** How many blocks and kinds of unit have a map of either kind. */
    public int count(){
        return layers.size + looks.size;
    }

    private static Fi find(int kind, String name){
        Fi file = find(folders[kind], name);
        // a normal map not drawn yet: a copy of the grey sprite put there to draw on, read as a map it shaded at random
        // (the build leaves out those that are the same as their base in sprites-override - but not one without such a
        // twin, and the game reads the watched folder as it is)
        if(file != null && kind == byNormal && template(file)) return null;
        return file;
    }

    /** By file and its date: true if it is a template, not a normal map. */
    private static final ObjectMap<String, Boolean> templates = new ObjectMap<>();

    /**
     * True for a picture that is not a normal map yet: most of what it covers is no normal at all - a direction one unit
     * long facing the viewer ((128, 128, 255) facing straight up). A sprite's greys, or Erekir's colours, are not.
     */
    static boolean template(Fi file){
        String key = file.path() + "@" + file.lastModified();
        Boolean known = templates.get(key);
        if(known != null) return known;
        boolean grey = false;
        try{
            Pixmap p = new Pixmap(file);
            int seen = 0, flat = 0;
            for(int y = 0; y < p.height; y++){
                for(int x = 0; x < p.width; x++){
                    int c = p.get(x, y);
                    if((c & 0xff) < 128) continue;
                    float nx = ((c >>> 24) - 128f) / 127f, ny = ((c >>> 16 & 0xff) - 128f) / 127f, nz = ((c >>> 8 & 0xff) - 128f) / 127f;
                    seen++;
                    // (not a direction one unit long that faces the viewer: a sprite's colour, not a normal)
                    float len = (float)Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if(nz < -0.05f || Math.abs(len - 1f) > 0.2f) flat++;
                }
            }
            p.dispose();
            grey = seen > 0 && flat > seen * 0.25f; // (drawn maps: under 3% of it; half-drawn ones from 44%)
        }catch(Throwable ignored){
        }
        templates.put(key, grey);
        return grey;
    }

    private static Fi find(String folder, String name){
        // the player's own picture in the data folder comes before everything
        Fi file = shelf("data:" + folder, Vars.dataDirectory.child("mshaders-" + folder)).get(name);
        if(file != null) return file;
        mindustry.mod.Mods.LoadedMod mod = Vars.mods.getMod(ShaderMod.class);
        file = shelf("own:" + folder, mod == null || mod.root == null ? null : mod.root.child(folder)).get(name);
        // as before there were folders inside the folders: whatever the game's file tree has under that plain name
        if(file == null) file = Vars.tree.get(folder + "/" + name + ".png");
        Fi watch = watched();
        if(watch != null){
            // The watched folder against the mod's own copy of the same picture: the one saved last counts. (The
            // watched folder always came first at the start - and a gloss map the maker had saved into the game's
            // mod folder was passed over for an older one in the watched folder: "I painted it black and it still
            // shines.") A deploy copies the watched folder's pictures with their dates, so untouched copies tie, and
            // the watched folder wins a tie.
            Fi drawn = shelf("watch:" + folder, watch.child(folder)).get(name);
            if(drawn != null && !(file.exists() && file.lastModified() > drawn.lastModified() + 3000L)) return drawn;
        }
        return file.exists() ? file : null;
    }

    /** The pictures of each folder that has been looked through since the maps were last read, by sprite name. */
    private static final ObjectMap<String, ObjectMap<String, Fi>> shelves = new ObjectMap<>();

    /**
     * Every picture in a folder and in the folders inside it, by its name without ".png". The maker sorts the
     * pictures into folders the way sprites-override/ is sorted (blocks/distribution/conveyors/...), and a sprite's
     * name is one of a kind in the game, so the name alone says which picture is meant. A name that is there twice -
     * a picture saved loose into the folder out of habit, beside the sorted one - goes to the one saved last, and the
     * log says so.
     * @param key which folder (kept until the maps are read again), dir may be null or missing
     */
    private static ObjectMap<String, Fi> shelf(String key, Fi dir){
        ObjectMap<String, Fi> shelf = shelves.get(key);
        if(shelf != null) return shelf;
        ObjectMap<String, Fi> made = new ObjectMap<>();
        shelves.put(key, made);
        try{
            if(dir != null && dir.exists() && dir.isDirectory()){
                dir.walk(file -> {
                    if(!file.extEquals("png")) return;
                    String name = file.nameWithoutExtension();
                    Fi other = made.get(name);
                    if(other == null){
                        made.put(name, file);
                        return;
                    }
                    boolean later = file.lastModified() > other.lastModified();
                    Log.warn("[mshaders] @ is there twice: @ and @ - the one saved last is used (@)", name, other.path(), file.path(), (later ? file : other).path());
                    if(later) made.put(name, file);
                });
            }
        }catch(Throwable t){
            Log.err("[mshaders] the pictures in " + key + " could not be listed", t);
        }
        return made;
    }

    private static Fi watchDir;
    private static boolean watchLooked;

    /**
     * The folder pictures are drawn in while the game is open, or null: the folder named in the first line of
     * "mshaders-watch.txt" in the game's data folder, else of the file of that name in this mod's own folder.
     */
    public static Fi watched(){
        if(watchLooked) return watchDir;
        watchLooked = true;
        try{
            Fi note = Vars.dataDirectory.child("mshaders-watch.txt");
            if(!note.exists()){
                mindustry.mod.Mods.LoadedMod mod = Vars.mods.getMod(ShaderMod.class);
                note = mod == null ? null : mod.root.child("mshaders-watch.txt");
            }
            if(note != null && note.exists()){
                String path = note.readString().replace("\uFEFF", "").split("\n")[0].trim();
                Fi dir = path.isEmpty() ? null : new Fi(path);
                if(dir != null && dir.exists() && dir.isDirectory()){
                    watchDir = dir;
                    Log.info("[mshaders] pictures are also read from @, and read again when they change", dir.absolutePath());
                }
            }
        }catch(Throwable t){
            Log.err("[mshaders] the folder to watch could not be found", t);
        }
        return watchDir;
    }

    /** When the folders are next looked at (milliseconds), what they held when the maps were last read, and what they held at the last look. */
    private long nextLook;
    private long read = Long.MIN_VALUE, last = Long.MIN_VALUE;

    /** What the folders of maps hold right now, as one number: the names, sizes and dates of the pictures in them. */
    private static long holding(){
        long sum = 17;
        Fi watch = watched();
        // the mod's own folder too, where it is a folder and not a jar: a picture saved there counts as well (find)
        mindustry.mod.Mods.LoadedMod mod = watch == null ? null : Vars.mods.getMod(ShaderMod.class);
        Fi own = mod == null || mod.root == null || !mod.file.isDirectory() ? null : mod.root;
        for(String folder : new String[]{folders[byNormal], folders[byHeight], glossFolder}){
            for(int place = 0; place < 3; place++){
                Fi dir = place == 0 ? (watch == null ? null : watch.child(folder)) : place == 1 ? Vars.dataDirectory.child("mshaders-" + folder) : (own == null ? null : own.child(folder));
                if(dir == null || !dir.exists() || !dir.isDirectory()) continue;
                // the folders inside too; a picture moved from one of them to another counts as a change (path)
                long[] part = {0};
                dir.walk(file -> {
                    if(!file.extEquals("png")) return;
                    part[0] = part[0] * 31 + file.path().hashCode();
                    part[0] = part[0] * 31 + file.lastModified();
                    part[0] = part[0] * 31 + file.length();
                });
                sum = sum * 31 + part[0];
            }
        }
        // the table of gloss by colour: saved, it is read again like a picture
        for(Fi file : GlossColors.files()){
            if(file == null) continue;
            sum = sum * 31 + file.lastModified();
            sum = sum * 31 + file.length();
        }
        return sum;
    }

    /**
     * To be called every frame: twice a second it looks whether a map has been saved, added or removed, and if so
     * reads all maps again. A picture that is being written right now differs from look to look, so the folders must
     * hold the same at two looks in a row before anything is read.
     * @return true if the maps were just read again
     */
    public boolean watch(){
        long now = Time.millis();
        if(now < nextLook) return false;
        nextLook = now + 500;
        long holds;
        try{
            holds = holding();
        }catch(Throwable t){
            return false;
        }
        if(holds == read || holds != last){
            last = holds;
            return false;
        }
        read = holds;
        reload();
        return true;
    }

    /** To be called every frame: reads the maps again when "gloss by colour only" has been switched. */
    public void sync(){
        if(Core.settings.getBool(ShaderMod.devGlossTable, false) != mapsOff) reload();
    }

    /** Reads all maps again now, whatever the folders held before (the "read pictures again" button). */
    public void reloadNow(){
        try{
            read = last = holding();
        }catch(Throwable ignored){
        }
        reload();
    }

    /** How many normal maps, height maps and gloss maps were read last. */
    public int[] counts(){
        return new int[]{found[byNormal], found[byHeight], glossMaps};
    }

    private void reload(){
        Texture old = atlas;
        layers.clear();
        looks.clear();
        atlas = null;
        filtered = null;
        try{
            load();
        }catch(Throwable t){
            // a picture that cannot be read (half saved, not a picture): nothing is shaded until the next change
            for(Pixmap map : maps) map.dispose();
            maps.clear();
            layers.clear();
            looks.clear();
            Log.err("[mshaders] maps could not be read again", t);
        }
        if(old != null) old.dispose();
    }

    /**
     * Puts a map into the form it is kept in: red and green = the direction (made exactly one long first), or red =
     * the height; blue = the gloss of the pixel, in the range of its kind (heightBlue, normalBlue), or the top of that
     * range for "as glossy as the block". "gloss" is the gloss map of the sprite, or null.
     */
    private static boolean encode(Pixmap map, int kind, Pixmap gloss, Pixmap colours, Pixmap team, String sprite, String owner){
        if(gloss != null && (gloss.width != map.width || gloss.height != map.height)){
            Log.warn("[mshaders] a gloss map of @x@ does not fit its @x@ sprite and is left out", gloss.width, gloss.height, map.width, map.height);
            gloss = null;
        }
        // the sprite itself, for gloss by colour: only where it lies pixel on pixel under the map
        if(colours != null && (colours.width != map.width || colours.height != map.height)) colours = null;
        if(team != null && (team.width != map.width || team.height != map.height)) team = null;
        boolean told = false;
        for(int x = 0; x < map.width; x++){
            for(int y = 0; y < map.height; y++){
                int c = map.get(x, y);
                if((c & 0xff) < 128) continue;
                int g = gloss == null ? 0 : gloss.get(x, y);
                // the pixel's own gloss in the lower part of the range; the top of the range = the block's
                float glossy;
                if((g & 0xff) >= 128){
                    glossy = level(g) * ownShare;
                }else{
                    // no gloss painted here: what the table says for the colour the sprite has here (GlossColors.java)
                    int paint = colours == null ? 0 : colours.get(x, y);
                    // the piece in the team's colour lies over the sprite: there the table is asked for "team" first
                    int by = team != null && (team.get(x, y) & 0xff) >= 128 ? GlossColors.of(sprite, owner, GlossColors.team) : -1;
                    if(by < 0 && colours != null) by = GlossColors.of(sprite, owner, (paint & 0xff) < 128 ? GlossColors.clear : paint >>> 8);
                    glossy = by < 0 ? 1f : by / 255f * ownShare;
                    told |= by >= 0;
                }
                if(kind == byHeight){
                    map.set(x, y, Color.rgba8888((c >>> 24) / 255f, 0f, heightBlue * glossy, 1f));
                }else{
                    float nx = (c >>> 24) / 255f * 2f - 1f, ny = (c >>> 16 & 0xff) / 255f * 2f - 1f, nz = (c >>> 8 & 0xff) / 255f * 2f - 1f;
                    float len = Math.max((float)Math.sqrt(nx * nx + ny * ny + nz * nz), 0.001f);
                    map.set(x, y, Color.rgba8888(nx / len * 0.5f + 0.5f, ny / len * 0.5f + 0.5f, normalBlue + (1f - normalBlue) * glossy, 1f));
                }
            }
        }
        return told;
    }

    /**
     * Every sprite that block may draw with, by name: what the block holds in its fields (region, rotatorRegion, topRegion,
     * the regions of a conveyor or conduit, variantRegions, ...), and what its drawer holds (DrawBlock, a DrawMulti and
     * the drawers in it, the parts of a turret and the parts within them: DrawPart) - read once, at load. Other things a
     * block holds (the units a factory makes, the items it uses) are not looked into: their sprites are not the block's.
     */
    private static ObjectSet<String> spritesOf(Block block){
        ObjectSet<String> names = new ObjectSet<>();
        lookInto(block, names, new ObjectSet<>(), 0);
        return names;
    }

    private static void lookInto(Object of, ObjectSet<String> names, ObjectSet<Object> seen, int depth){
        if(of == null || depth > 8 || !seen.add(of)) return;
        for(Class<?> c = of.getClass(); c != null && c != Object.class; c = c.getSuperclass()){
            for(java.lang.reflect.Field field : c.getDeclaredFields()){
                if(java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                Class<?> type = field.getType();
                if(!(TextureRegion.class.isAssignableFrom(type) || DrawBlock.class.isAssignableFrom(type) || DrawPart.class.isAssignableFrom(type)
                    || Seq.class.isAssignableFrom(type) || (type.isArray() && !type.getComponentType().isPrimitive()))) continue;
                Object value;
                try{
                    field.setAccessible(true);
                    value = field.get(of);
                }catch(Throwable t){
                    continue;
                }
                take(value, names, seen, depth);
            }
        }
    }

    private static void take(Object value, ObjectSet<String> names, ObjectSet<Object> seen, int depth){
        if(value instanceof TextureAtlas.AtlasRegion named){
            if(named.name != null && named.found()) names.add(named.name);
        }else if(value instanceof DrawBlock || value instanceof DrawPart){
            lookInto(value, names, seen, depth + 1);
        }else if(value instanceof Object[] all){
            for(Object one : all) take(one, names, seen, depth + 1);
        }else if(value instanceof Seq<?> seq){
            for(int i = 0; i < seq.size; i++) take(seq.get(i), names, seen, depth + 1);
        }
    }

    /** "conveyor-2" for "conveyor-2-3": a sprite numbered twice, without its last number (a shape, without its frame); else null. */
    private static String unnumbered(String name){
        int dash = name.lastIndexOf('-');
        if(dash <= 0 || !number(name, dash + 1, name.length())) return null;
        int before = name.lastIndexOf('-', dash - 1);
        return before > 0 && number(name, before + 1, dash) ? name.substring(0, dash) : null;
    }

    private static boolean number(String s, int from, int to){
        if(from >= to) return false;
        for(int i = from; i < to; i++) if(!Character.isDigit(s.charAt(i))) return false;
        return true;
    }

    /**
     * Reads that picture, with the gloss map that goes with it, unless it has been read already.
     * @param sprite the name of the sprite it is for, owner the name of its block (null for a unit's)
     * @return its place among the pictures (maps)
     */
    private int read(int kind, Fi file, Fi glossFile, String sprite, String owner){
        if(mapsOff) glossFile = null;
        // gloss by colour goes by the sprite's own picture, and the table may say something else for this sprite or block
        Fi paint = GlossColors.any() ? find(spriteFolder, sprite) : null;
        // the piece in the team's colour that the game lays over the base of a block (Block.teamRegion: <name>-team)
        Fi side = paint != null && sprite.equals(owner) && GlossColors.of(sprite, owner, GlossColors.team) >= 0 ? find(spriteFolder, sprite + "-team") : null;
        String key = kind + ":" + file.path() + (glossFile == null ? "" : "|" + glossFile.path())
            + (paint == null ? "" : "|" + paint.path() + (GlossColors.has(sprite) ? "|" + sprite : "") + (GlossColors.has(owner) ? "|" + owner : "") + (side == null ? "" : "|" + side.path()));
        int index = known.get(key, -1);
        if(index >= 0) return index;
        Pixmap map = new Pixmap(file);
        if(kind == byHeight){
            Pixmap made = fromHeight(map);
            map.dispose();
            map = made;
        }
        Pixmap gloss = glossFile == null ? null : new Pixmap(glossFile);
        Pixmap colours = paint == null ? null : new Pixmap(paint), team = side == null ? null : new Pixmap(side);
        if(encode(map, kind, gloss, colours, team, sprite, owner)) byColour++;
        if(colours != null) colours.dispose();
        if(team != null) team.dispose();
        if(gloss != null){
            gloss.dispose();
            glossMaps++;
        }
        map = fitted(map, sprite);
        index = maps.size;
        maps.add(map);
        known.put(key, index);
        found[kind]++;
        return index;
    }

    /**
     * The map on a canvas as large as the game's own sprite, in its middle. The map is drawn over the sprite at the
     * sprite's size; when packing, the game outlines a turret's head and, where the drawing reaches the edge, makes the
     * picture larger by the outline on every side (fuse: 96 -> 104). The map, drawn to the original 96, was then
     * stretched over 104: its pattern a few pixels off the sprite's, more the further from the middle, and the outline
     * covered unevenly (the maker, looking at the sprite in red and its map in green: "look at the fuse - the outline is
     * thick in one place and thin in another").
     */
    private static Pixmap fitted(Pixmap map, String sprite){
        if(sprite == null) return map;
        TextureRegion r = Core.atlas.find(sprite);
        if(r == null || !r.found()) return map;
        int w = r.width, h = r.height;
        if(w < map.width || h < map.height || (w == map.width && h == map.height)) return map;
        Pixmap out = new Pixmap(w, h);
        out.fill(0);
        out.draw(map, (w - map.width) / 2, (h - map.height) / 2);
        map.dispose();
        resized++;
        return out;
    }

    /** How many maps were put on a larger canvas to match their sprite (fitted). */
    private static int resized;

    /**
     * The sprites of a unit that can have a picture: body, leg and hip (two-legged units; the leg is also the upper part
     * of a leg of a unit on many legs, the hip its base), treads (tanks), foot, lower leg, knee and the knee where a leg
     * meets the body (units on many legs), then one per weapon, then one per piece of a crawling unit's tail, then the
     * moving parts of the body and the weapons.
     */
    private static String[] unitSprites(UnitType type){
        // (the game loads the pieces for every type, UnitType.segments of them; only crawling units draw them)
        Seq<String> parts = new Seq<>();
        partSprites(type.parts, parts);
        for(Weapon weapon : type.weapons) partSprites(weapon.parts, parts);
        int before = unitWeapons + type.weapons.size + Math.max(type.segments, 0);
        String[] names = new String[before + parts.size];
        names[0] = type.name;
        names[1] = type.name + "-leg";
        names[2] = type.name + "-base";
        names[3] = type.name + "-treads";
        names[4] = type.name + "-foot";
        names[5] = type.name + "-leg-base";
        names[6] = type.name + "-joint";
        names[7] = type.name + "-joint-base";
        for(int i = 0; i < type.weapons.size; i++) names[unitWeapons + i] = type.weapons.get(i).name;
        for(int i = 0; i < type.segments; i++) names[unitWeapons + type.weapons.size + i] = type.name + "-segment" + i;
        for(int i = 0; i < parts.size; i++) names[before + i] = parts.get(i);
        return names;
    }

    /** The sprites of those parts and of the parts within them, each name once. */
    private static void partSprites(Seq<DrawPart> parts, Seq<String> into){
        for(DrawPart part : parts){
            if(!(part instanceof RegionPart region)) continue;
            if(region.drawRegion && region.regions != null){
                for(TextureRegion r : region.regions){
                    if(r instanceof TextureAtlas.AtlasRegion named && named.found() && named.name != null && !into.contains(named.name)) into.add(named.name);
                }
            }
            partSprites(region.children, into);
        }
    }

    /** Where the weapons begin among the sprites of a unit (unitSprites). */
    private static final int unitWeapons = 8;

    private void load(){
        shelves.clear();
        maps.clear();
        known.clear();
        found[byNormal] = found[byHeight] = 0;
        glossMaps = byColour = 0;
        mapsOff = Core.settings.getBool(ShaderMod.devGlossTable, false);
        // the mod's own pictures left out (ArtSwitch): no normal maps either - they are drawn for those sprites
        if(!ArtSwitch.on) return;
        GlossColors.load();
        Seq<Block> owners = new Seq<>();
        IntSeq kinds = new IntSeq(), which = new IntSeq();
        Seq<UnitType> unitOwners = new Seq<>();
        Seq<String> unitNames = new Seq<>();
        unitNamed.clear();
        unitShine.clear();
        IntSeq unitKinds = new IntSeq(), unitSlots = new IntSeq(), unitWhich = new IntSeq();
        for(UnitType type : Vars.content.units()){
            String[] names = unitSprites(type);
            for(int kind = 0; kind < 2; kind++){
                for(int slot = 0; slot < names.length; slot++){
                    if(names[slot] == null || names[slot].isEmpty()) continue;
                    Fi file = find(kind, names[slot]);
                    if(file == null) continue;
                    unitOwners.add(type);
                    unitNames.add(names[slot]);
                    unitKinds.add(kind);
                    unitSlots.add(slot);
                    unitWhich.add(read(kind, file, find(glossFolder, names[slot]), names[slot], null));
                }
            }
        }
        Seq<String> spriteNames = new Seq<>();
        ObjectMap<Block, ObjectSet<String>> namesOf = new ObjectMap<>();
        for(Block block : Vars.content.blocks()){
            if(!block.hasBuilding()) continue;
            ObjectSet<String> names;
            try{
                names = spritesOf(block);
            }catch(Throwable t){
                Log.err("[mshaders] the sprites of " + block.name + " could not be looked through", t);
                continue;
            }
            namesOf.put(block, names);
            for(String name : names){
                for(int kind = 0; kind < 2; kind++){
                    Fi file = find(kind, name);
                    // numbered twice (a conveyor's shape and frame): a picture without the last number serves every frame
                    String shape = unnumbered(name);
                    if(file == null && shape != null) file = find(kind, shape);
                    if(file == null) continue;
                    // how glossy each pixel of that sprite is, if somebody has drawn that
                    Fi glossFile = find(glossFolder, name);
                    if(glossFile == null && shape != null) glossFile = find(glossFolder, shape);
                    owners.add(block);
                    kinds.add(kind);
                    spriteNames.add(name);
                    which.add(read(kind, file, glossFile, name, block.name));
                }
            }
        }
        if(maps.isEmpty()) return;

        // All maps in one texture, in rows (Shelf: one row grew wider than a graphics chip takes as more were drawn).
        // Each has a rim one pixel wide around it that repeats its outermost pixels: read between pixels at the very
        // edge of a sprite, the texture then gives the edge pixel itself instead of half of it (which showed as dots
        // along the line where two conveyor tiles meet).
        int rim = 1;
        IntSeq boxW = new IntSeq(), boxH = new IntSeq();
        for(Pixmap map : maps){
            boxW.add(map.width + rim * 2);
            boxH.add(map.height + rim * 2);
        }
        Shelf shelf = new Shelf(boxW, boxH, Shelf.limit());
        Pixmap all = new Pixmap(shelf.width, shelf.height);
        TextureRegion[] regions = new TextureRegion[maps.size];
        for(int i = 0; i < maps.size; i++){
            Pixmap map = maps.get(i);
            int x = shelf.x[i], y = shelf.y[i];
            for(int px = -rim; px < map.width + rim; px++){
                for(int py = -rim; py < map.height + rim; py++){
                    // Colour is kept only where the map is opaque (colour times alpha): when the texture is read
                    // between pixels, a transparent neighbour then adds nothing, and dividing by the alpha that
                    // comes out gives the direction of the opaque pixels alone (mshaders-normals.frag).
                    int c = map.get(Mathf.clamp(px, 0, map.width - 1), Mathf.clamp(py, 0, map.height - 1));
                    all.set(x + rim + px, y + rim + py, (c & 0xff) >= 128 ? (c | 0xff) : 0);
                }
            }
        }
        atlas = new Texture(all);
        applyFilter();
        all.dispose();
        Log.info("[mshaders] @ map(s) (@ set in the middle of a larger sprite) in a texture of @x@ (rows up to @ wide)", maps.size, resized, shelf.width, shelf.height, Shelf.limit());
        for(int i = 0; i < maps.size; i++){
            regions[i] = new TextureRegion(atlas, shelf.x[i] + rim, shelf.y[i] + rim, maps.get(i).width, maps.get(i).height);
            maps.get(i).dispose();
        }
        for(int i = 0; i < owners.size; i++){
            ObjectMap<String, TextureRegion[]> of = layers.get(owners.get(i), ObjectMap::new);
            TextureRegion[] pair = of.get(spriteNames.get(i));
            if(pair == null) of.put(spriteNames.get(i), pair = new TextureRegion[2]);
            pair[kinds.get(i)] = regions[which.get(i)];
        }
        for(int i = 0; i < unitOwners.size; i++){
            UnitType type = unitOwners.get(i);
            UnitLook look = looks.get(type, () -> {
                UnitLook made = new UnitLook();
                made.weapons = new TextureRegion[type.weapons.size][];
                made.segments = new TextureRegion[Math.max(type.segments, 0)][];
                made.gloss = Gloss.of(type);
                return made;
            });
            int slot = unitSlots.get(i);
            // (past the weapons: the pieces of a crawling unit's tail)
            int segment = slot - unitWeapons - look.weapons.length;
            boolean part = segment >= look.segments.length;
            if(part && look.parts == null) look.parts = new ObjectMap<>();
            TextureRegion[] of = part ? look.parts.get(unitNames.get(i)) : slot == 0 ? look.body : slot == 1 ? look.leg : slot == 2 ? look.hip : slot == 3 ? look.treads : slot == 4 ? look.foot
                : slot == 5 ? look.legBase : slot == 6 ? look.joint : slot == 7 ? look.jointBase : segment >= 0 ? look.segments[segment] : look.weapons[slot - unitWeapons];
            if(of == null){
                of = new TextureRegion[2];
                if(part) look.parts.put(unitNames.get(i), of);
                else if(slot == 0) look.body = of;
                else if(slot == 1) look.leg = of;
                else if(slot == 2) look.hip = of;
                else if(slot == 3) look.treads = of;
                else if(slot == 4) look.foot = of;
                else if(slot == 5) look.legBase = of;
                else if(slot == 6) look.joint = of;
                else if(slot == 7) look.jointBase = of;
                else if(segment >= 0) look.segments[segment] = of;
                else look.weapons[slot - unitWeapons] = of;
            }
            of[unitKinds.get(i)] = regions[unitWhich.get(i)];
            TextureRegion[] named = unitNamed.get(unitNames.get(i));
            if(named == null) unitNamed.put(unitNames.get(i), named = new TextureRegion[2]);
            named[unitKinds.get(i)] = regions[unitWhich.get(i)];
            unitShine.put(unitNames.get(i), look.gloss);
        }
        for(ObjectMap.Entry<UnitType, UnitLook> e : looks){
            UnitLook look = e.value;
            if(look.parts != null){
                Seq<String> names = new Seq<>();
                partSprites(e.key.parts, names);
                for(Weapon weapon : e.key.weapons) partSprites(weapon.parts, names);
                look.partNames = ObjectSet.with(names);
            }
            for(int i = 0; i < look.weapons.length; i++){
                Weapon weapon = e.key.weapons.get(i);
                if(near(weapon.layerOffset) || look.far.contains(weapon.layerOffset)) continue;
                if(look.weapons[i] != null || hasPart(look, weapon.parts)) look.far.add(weapon.layerOffset);
            }
        }
        maps.clear();
        known.clear();
        // a frame without a picture (numbered twice: a conveyor's shape and frame) borrows the nearest frame of the same
        // shape that has one, so the shading does not blink while the belt runs
        for(ObjectMap.Entry<Block, ObjectMap<String, TextureRegion[]>> e : layers){
            ObjectSet<String> held = namesOf.get(e.key);
            if(held == null) continue;
            // (as a list: arc's sets cannot be gone through twice at once)
            Seq<String> names = held.toSeq();
            for(int n = 0; n < names.size; n++){
                String name = names.get(n);
                String shape = unnumbered(name);
                if(shape == null) continue;
                int frame = Integer.parseInt(name.substring(shape.length() + 1));
                TextureRegion[] own = e.value.get(name);
                for(int kind = 0; kind < 2; kind++){
                    if(own != null && own[kind] != null) continue;
                    TextureRegion near = null;
                    int best = Integer.MAX_VALUE;
                    for(int j = 0; j < names.size; j++){
                        String other = names.get(j);
                        TextureRegion[] theirs = e.value.get(other);
                        if(theirs == null || theirs[kind] == null || other.equals(name) || !shape.equals(unnumbered(other))) continue;
                        int away = Math.abs(Integer.parseInt(other.substring(shape.length() + 1)) - frame) * 2;
                        if(Integer.parseInt(other.substring(shape.length() + 1)) < frame) away++;
                        if(away < best){
                            best = away;
                            near = theirs[kind];
                        }
                    }
                    if(near == null) continue;
                    if(own == null) e.value.put(name, own = new TextureRegion[2]);
                    own[kind] = near;
                }
            }
        }
        Log.info("[mshaders] surface maps: @ normal map(s) and @ height map(s) for @ block(s) and @ kind(s) of unit, @ of them with a gloss map@, @ with gloss by colour",
            found[byNormal], found[byHeight], layers.size, looks.size, glossMaps, mapsOff ? " (gloss maps are left out: developer option)" : "", byColour);
    }

    /** The layer the game draws that unit on (UnitType.draw). */
    private static float layerOf(Unit unit){
        UnitType type = unit.type;
        return unit.elevation > 0.5f || (type.flying && unit.dead) ? type.flyingLayer : type.groundLayer + Mathf.clamp(type.hitSize / 4000f, 0f, 0.01f);
    }

    /** Whether any of those parts has a picture. */
    private static boolean hasPart(UnitLook look, Seq<DrawPart> parts){
        if(look.parts == null || parts.isEmpty()) return false;
        Seq<String> names = new Seq<>();
        partSprites(parts, names);
        return names.contains(look.parts::containsKey);
    }

    /** Whether what the game draws this far from a unit's own layer is on screen by the unit's shading pass, with nothing else likely in between. */
    private static boolean near(float offset){
        return offset > -0.06f && offset < 0.021f;
    }

    /**
     * The pass that shades what a unit on the layer z draws on the layer at: the unit's own for all that lies close to
     * it. A weapon further off gets the pass of the layer it is really on - conquer's cannon lies a tenth above it (and
     * was left out: the pass came before the cannon), disrupt's launchers twenty below (shaded with the body, their light
     * showed on the energy balls drawn over them). A unit held by a factory is drawn again all at once (drawHeld): all
     * of it in the one pass.
     * @return NaN for what no pass can shade: drawn just after the pass of its layer, or down among the blocks
     */
    private float passAt(float at, float z, boolean whole){
        float main = passOf(z), own = passOf(at);
        if(whole || near(at - z)) return main;
        // below the unit, but drawn just after the pass of its layer: the next one comes after it too
        if(at < z && at > own + unitPassOffset - 0.005f) own = Mathf.round(own * 10f + 1f) / 10f;
        if(at < z && own >= main) return main;
        return own == main || at > own + unitPassOffset - 0.005f || own < liftedLayer - 0.05f ? Float.NaN : own;
    }

    /** Whether that unit is one held by a factory or reconstructor (redrawCarried). */
    private boolean isHeld(Unit unit){
        for(int i = 0; i < held.size; i++) if(held.get(i).unit == unit) return true;
        return false;
    }

    /** The passes a unit drawn on that layer needs: its own, and those of its weapons that lie on other layers. */
    private void addPasses(Unit unit, float z){
        addPass(z);
        FloatSeq far = looks.get(unit.type).far;
        if(far.isEmpty() || isHeld(unit)) return;
        for(int i = 0; i < far.size; i++){
            float pass = passAt(z + far.items[i], z, false);
            if(!Float.isNaN(pass) && !unitLayers.contains(pass)) unitLayers.add(pass);
        }
    }

    /** Units whose layers differ by less than a tenth are shaded together: the layer rounded to tenths. */
    private static float passOf(float layer){
        return Mathf.round(layer * 10f) / 10f;
    }

    private final java.util.Comparator<Unit> byLayer = (a, b) -> Float.compare(zOf(a), zOf(b));

    /**
     * Finds the units in view that have a map. To be called once a frame, before the frame is played back.
     * @return the layers they are on, each rounded to tenths - one shading pass is due right after each ({@link #drawUnits})
     */
    public FloatSeq collectUnits(){
        units.clear();
        unitLayers.clear();
        pods.clear();
        if(Vars.player == null) return unitLayers;
        // (a rectangle of its own: Tmp.r1 is anybody's, and the checks below may use it)
        Rect view = Core.camera.bounds(viewRect);
        collectPods(view);
        collectFloating(view);
        if(looks.isEmpty()) return unitLayers;
        for(Unit unit : Groups.unit){
            if(!looks.containsKey(unit.type)) continue;
            float reach = Math.max(unit.hitSize * 2f, 16f) + 8f;
            // (legs reach well beyond the body: a toxopid's feet are some ten tiles out)
            if(unit instanceof Legsc) reach = Math.max(reach, unit.type.legLength * 1.5f + 16f);
            if(unit.x + reach < view.x || unit.x - reach > view.x + view.width || unit.y + reach < view.y || unit.y - reach > view.y + view.height) continue;
            // nothing the fog of war hides (UnitType.draw); units made of segments (Segmentc: none in the game itself) are
            // drawn on a layer of their own per piece - not yet
            if(!unit.isValid() || unit.inFogTo(Vars.player.team()) || unit instanceof Segmentc) continue;
            units.add(unit);
            addPasses(unit, layerOf(unit));
        }
        // units carried as payload (the maker: "units carried as payload first"): not in the unit group, drawn by what
        // carries them at its own layer - a flying carrier just under itself, a payload conveyor or router at blockOver
        // (UnitPayload.draw: the whole unit, full size, through UnitType.draw; no legs, no shadow)
        carried.clear();
        for(Unit carrier : Groups.unit){
            if(!(carrier instanceof Payloadc pc) || !pc.hasPayload() || !carrier.isValid() || carrier.inFogTo(Vars.player.team())) continue;
            if(!(pc.payloads().first() instanceof mindustry.world.blocks.payloads.UnitPayload up)) continue;
            // UnitType.draw: the payload at min(z - 0.01, 99) - 0.02 of the carrier's own layer
            addCarried(up.unit, Math.min(layerOf(carrier) - 0.01f, 99f) - 0.02f, view);
        }
        // those on blocks are drawn again over the blocks' own shading (redrawCarried): their pass follows that
        for(var up : onBlocks) addCarried(up.unit, liftedLayer, view);
        // (and those held by factories: their maps are emptied again over the block holding them, clearHeld)
        for(var up : held) addCarried(up.unit, liftedLayer, view);
        // where two units overlap, the one on the higher layer is on top - here as in the game
        if(units.size > 1) units.sort(byLayer);
        return unitLayers;
    }

    /**
     * Launch pods in flight (LaunchPayload, sent up by a launch pad) and pods coming down onto a landing pad (drawn by
     * LandingPadBuild.draw): not units, and drawn far above the building layers, so neither list had them - the pod on
     * the pad had its map, the one in the air lost it (the maker: "the launched pod's normal map is gone?", then "the
     * normal map disappears when it lands"). The game draws both at layer 129, the picture the pad's podRegion (or
     * "launchpod" for a launched pod over anything else). Each entry: a LaunchPayload or a LandingPadBuild.
     */
    private final Seq<Object> pods = new Seq<>();
    /** The layer the game draws a pod in flight on (LaunchPayload.draw, LandingPadBuild.draw). */
    private static final float podLayer = 129f;
    /** Maps found by sprite name alone, for a pod's picture whose pad is not under it (null: there is none). */
    private final ObjectMap<String, TextureRegion[]> podMaps = new ObjectMap<>();
    /** Landing pads near the view (looked for every ten frames, or at once when the view moved away). */
    private final Seq<mindustry.world.blocks.campaign.LandingPad.LandingPadBuild> landingPads = new Seq<>();
    private long padLook = -100;
    private float padX, padY, padR;
    /** One pod as it is drawn this frame (podAt): where, how large, turned, how opaque, its picture. */
    private float podX, podY, podScale, podTurn, podAlpha;
    private TextureRegion podSprite;
    private Block podOn;

    private void collectPods(Rect view){
        if(layers.isEmpty()) return;
        float reach = 40f;
        for(Drawc d : Groups.draw){
            if(!(d instanceof LaunchPayload pod) || !pod.isAdded()) continue;
            // (it grows to 2.3 times its size on the way up: room for that)
            float x = pod.cx(), y = pod.cy();
            if(x + reach < view.x || x - reach > view.x + view.width || y + reach < view.y || y - reach > view.y + view.height) continue;
            if(pod.inFogTo(Vars.player.team())) continue;
            addPod(pod);
        }
        float cx = view.x + view.width / 2f, cy = view.y + view.height / 2f, half = Mathf.dst(view.width, view.height) / 2f;
        if(Core.graphics.getFrameId() - padLook >= 10 || Mathf.dst(cx, cy, padX, padY) + half + 24f > padR){
            padLook = Core.graphics.getFrameId();
            padX = cx;
            padY = cy;
            padR = half + 96f;
            landingPads.clear();
            for(var data : Vars.state.teams.present){
                Vars.indexer.eachBlock(data.team, cx, cy, padR, b -> b instanceof mindustry.world.blocks.campaign.LandingPad.LandingPadBuild, b -> landingPads.add((mindustry.world.blocks.campaign.LandingPad.LandingPadBuild)b));
            }
        }
        for(var pad : landingPads){
            // (it comes down from 100-130 units above the pad: room for that)
            if(!pad.isValid() || pad.arriving == null || pad.x + reach < view.x || pad.x - reach > view.x + view.width || pad.y + reach < view.y || pad.y - 170f > view.y + view.height) continue;
            if(pad.inFogTo(Vars.player.team())) continue;
            addPod(pad);
        }
    }

    private void addPod(Object pod){
        if(!podAt(pod) || podMap() == null) return;
        pods.add(pod);
        float pass = passOf(podLayer);
        if(!unitLayers.contains(pass)) unitLayers.add(pass);
    }

    /** Where and how the game draws that pod this frame, into podX ... podOn. */
    private boolean podAt(Object o){
        if(o instanceof LaunchPayload pod){
            // LaunchPayload.draw: growing as it rises (towards the view), turning, fading out; drifting a little off its pad
            podOn = pod.blockOn();
            podSprite = podOn instanceof mindustry.world.blocks.campaign.LaunchPad pad ? pad.podRegion : Core.atlas.find("launchpod");
            podAlpha = pod.fout(Interp.pow5Out);
            podScale = (1f - podAlpha) * 1.3f + 1f;
            podTurn = pod.fin() * (130f + Mathf.randomSeedRange(pod.id(), 50f));
            podX = pod.cx();
            podY = pod.cy();
            return true;
        }
        if(o instanceof mindustry.world.blocks.campaign.LandingPad.LandingPadBuild pad && pad.arriving != null){
            // LandingPadBuild.draw: coming down from above, shrinking to its size, turning less and less, fading in
            float fin = Mathf.clamp(pad.arrivingTimer), fout = 1f - fin;
            podOn = pad.block;
            podSprite = ((mindustry.world.blocks.campaign.LandingPad)pad.block).podRegion;
            podAlpha = Interp.pow5Out.apply(fin);
            podScale = (1f - podAlpha) * 1.3f + 1f;
            podX = pad.x;
            podY = pad.y + Interp.pow4In.apply(fout) * (100f + Mathf.randomSeedRange(pad.id() + 2, 30f));
            podTurn = fout * (90f + Mathf.randomSeedRange(pad.id(), 50f));
            return true;
        }
        return false;
    }

    /** The map of the pod podAt last found: its pad's, or whichever block has one by the picture's name. */
    private TextureRegion podMap(){
        TextureRegion sprite = podSprite;
        TextureRegion map = podOn == null || sprite == null ? null : mapOf(podOn, sprite);
        if(map != null || !(sprite instanceof TextureAtlas.AtlasRegion named) || named.name == null) return map;
        TextureRegion[] pair = podMaps.get(named.name);
        if(pair == null && !podMaps.containsKey(named.name)){
            for(ObjectMap<String, TextureRegion[]> of : layers.values()){
                pair = of.get(named.name);
                if(pair != null) break;
            }
            podMaps.put(named.name, pair);
        }
        return pair == null ? null : pair[first] != null ? pair[first] : pair[1 - first];
    }

    private void drawPod(Object pod){
        if(!podAt(pod)) return;
        TextureRegion map = podMap(), sprite = podSprite;
        if(map == null) return;
        shine = podOn != null ? Gloss.of(podOn) : Gloss.plain;
        // the cover rides in blue next to the mirroring (mshaders-normals.frag): the shading fades with the pod
        Draw.color(Mathf.cosDeg(podTurn) * 0.5f + 0.5f, Mathf.sinDeg(podTurn) * 0.5f + 0.5f, fadeBlue(podAlpha), shine);
        // drawn at the size of the game's picture, whatever the size of the map
        float w = sprite.width * sprite.scl() * podScale, h = sprite.height * sprite.scl() * podScale;
        Draw.rect(map, podX, podY, w, h, podTurn);
    }

    /**
     * Blue of a map's colour: which way it is mirrored (0, 1/4, 1/2, 3/4) and, a little above that, how much of the map
     * to lay - 0.1 for none (mshaders-normals.frag reads it back). Nothing above the mirroring: all of it.
     */
    static float fadeBlue(float cover){
        return (1f - Mathf.clamp(cover)) * 0.1f;
    }

    /** Units carried as payload this frame, and the layer each is drawn at (that of what carries it). */
    private final ObjectFloatMap<Unit> carried = new ObjectFloatMap<>();
    private final Rect viewRect = new Rect();
    /** Payload conveyors, routers and mass drivers in view (looked for every ten frames). */
    private final Seq<Building> payloadBlocks = new Seq<>();
    private long payloadLook = -100;

    private void addCarried(Unit unit, float z, Rect view){
        if(unit == null || unit.type == null || !looks.containsKey(unit.type) || units.contains(unit, true)) return;
        float reach = Math.max(unit.hitSize * 2f, 16f) + 8f;
        if(unit.x + reach < view.x || unit.x - reach > view.x + view.width || unit.y + reach < view.y || unit.y - reach > view.y + view.height) return;
        if(unit instanceof Segmentc) return;
        carried.put(unit, z);
        units.add(unit);
        addPasses(unit, z);
    }

    /** The units on payload conveyors, routers and mass drivers in view this frame. */
    private final Seq<mindustry.world.blocks.payloads.UnitPayload> onBlocks = new Seq<>();
    /**
     * Where those are drawn again: just after the blocks' own shading (normal maps at Layer.turret - 1, the shadows and
     * ambient occlusion on the blocks' tops at turret - 0.85, the snow on them at turret - 0.9), before the turrets' heads.
     */
    static final float liftedLayer = Layer.turret - 0.8f;

    /**
     * The units carried on blocks, drawn once more over the blocks' shading. The game draws them at blockOver (35), and
     * everything the mod lays over the blocks later - their normal-map shading, the shade and ambient occlusion on their
     * tops - was laid over the unit too ("the unit on the payload conveyor gets covered by the normal maps and the
     * ambient occlusion"). Drawn again, the same way and with nothing between 35 and here that belongs over them, the unit
     * is whole on top; its own shading (collectUnits) follows. To be called once a frame while the frame is queued.
     */
    public void redrawCarried(boolean covered){
        onBlocks.clear();
        // (nothing laid over the blocks this frame: nothing to draw them again over)
        if(!covered || Vars.player == null || !Vars.state.isGame() && !Vars.state.isMenu()) return;
        Rect view = Core.camera.bounds(liftRect);
        float cx = view.x + view.width / 2f, cy = view.y + view.height / 2f, half = Mathf.dst(view.width, view.height) / 2f;
        // looked for again every ten frames, or at once when the view has moved out of the circle last looked in
        if(Core.graphics.getFrameId() - payloadLook >= 10 || Mathf.dst(cx, cy, lookX, lookY) + half + 24f > lookR){
            payloadLook = Core.graphics.getFrameId();
            lookX = cx;
            lookY = cy;
            lookR = half + 96f;
            payloadBlocks.clear();
            for(var data : Vars.state.teams.present){
                Vars.indexer.eachBlock(data.team, cx, cy, lookR, b -> b instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild
                    || b instanceof mindustry.world.blocks.payloads.PayloadMassDriver.PayloadDriverBuild
                    || b instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild
                    || b instanceof mindustry.world.blocks.units.Reconstructor.ReconstructorBuild, payloadBlocks::add);
            }
        }
        held.clear();
        heldBy.clear();
        for(Building b : payloadBlocks){
            if(!b.isValid()) continue;
            // A unit factory or reconstructor holding a unit: a finished one on its way out (stuck there while the front
            // is blocked - the maker: "when something blocks the front of a unit factory", "with copper walls even their
            // normal maps show"), or one coming in. The game draws it at 35 too, under the block's frame (35.1); what
            // hangs out over the next block was covered by that block's shading. Only that part is drawn again.
            if(b instanceof mindustry.world.blocks.units.UnitBlock.UnitBuild ub && ub.payload != null && ub.payload.unit != null){
                // (a reconstructor turning it into the next unit draws it its own way, dissolving: left as it is)
                if(b instanceof mindustry.world.blocks.units.Reconstructor.ReconstructorBuild rb && rb.constructing() && rb.hasArrived()) continue;
                Unit unit = ub.payload.unit;
                float dx = unit.x - b.x, dy = unit.y - b.y;
                // (still in the middle: nothing of it over the next block)
                if(Math.max(Math.abs(dx), Math.abs(dy)) < 0.5f || unit.type == null || unit.inFogTo(Vars.player.team())) continue;
                // (over a block that passes payloads on - a factory or reconstructor next in the line, a payload conveyor -
                // the game has that block's top over it too: left as the game draws it)
                float edge = b.block.size * Vars.tilesize / 2f + 1f;
                Building next = Math.abs(dx) >= Math.abs(dy) ? Vars.world.buildWorld(b.x + Math.signum(dx) * edge, unit.y) : Vars.world.buildWorld(unit.x, b.y + Math.signum(dy) * edge);
                if(next != null && next != b && (next.block.acceptsPayload || next.block.outputsPayload)) continue;
                held.add(ub.payload);
                heldBy.add(b);
                continue;
            }
            mindustry.world.blocks.payloads.Payload p = null;
            if(b instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild pcb){
                // only while the unit lies wholly on its conveyor: half off it, onto a factory or reconstructor next to it,
                // it goes under that block's top in the game, and lifted it would lie over it
                if(pcb.item instanceof mindustry.world.blocks.payloads.UnitPayload up && up.unit != null){
                    float halfBlock = b.block.size * Vars.tilesize / 2f, r = up.unit.hitSize / 2f;
                    float dx = up.unit.x - b.x, dy = up.unit.y - b.y;
                    if(Math.abs(dx) + r <= halfBlock && Math.abs(dy) + r <= halfBlock) p = up;
                    else{
                        // Half off it: over the conveyor it came from or goes to next (passed from one to the next), or
                        // over bare ground at the end of the line, the game draws it over all of that too - lifted whole.
                        // Left out of that before, the next conveyor's shading and ambient occlusion lay over it and its
                        // own map was missing (the maker: "the other normal maps cover the unit on the payload conveyor,
                        // the unit's own normal map is gone, and the ambient occlusion lies across its middle").
                        float edge = halfBlock + 1f;
                        Building next = Math.abs(dx) >= Math.abs(dy) ? Vars.world.buildWorld(b.x + Math.signum(dx) * edge, b.y) : Vars.world.buildWorld(b.x, b.y + Math.signum(dy) * edge);
                        if(next == null || next instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild) p = up;
                    }
                }
            }
            // (the mass driver: only a loaded payload lies over its top in the game - one being taken in or set down lies
            // under it; and none while a shot is on its way, PayloadDriverBuild.draw)
            else if(b instanceof mindustry.world.blocks.payloads.PayloadMassDriver.PayloadDriverBuild pd && pd.effectDelayTimer <= 0f && pd.loaded) p = pd.payload;
            if(p instanceof mindustry.world.blocks.payloads.UnitPayload up && up.unit != null && up.unit.type != null && !up.unit.inFogTo(Vars.player.team())) onBlocks.add(up);
        }
        if(onBlocks.isEmpty() && held.isEmpty()) return;
        float z = Draw.z();
        Draw.z(liftedLayer);
        for(var up : onBlocks) drawAgain(up);
        // the held ones only beyond their block's edge (cut there when the frame is drawn: Draw.draw)
        if(!held.isEmpty()) Draw.draw(liftedLayer, drawHeld);
        Draw.z(z);
    }

    private final Runnable drawHeld = this::drawHeld;
    /** A batch of the mod's own for the held units: they are drawn while the game's is playing its frame back. */
    private SpriteBatch heldBatch;
    private final arc.math.Mat heldProj = new arc.math.Mat();

    /**
     * The held units drawn again, each cut at the edge of the block holding it. While its frame is played back the game's
     * batch draws straight away, in the order things come - a unit's parts would lose their order (weapons under the
     * body drawn over it): so they go through a batch of the mod's own that sorts them, with the same projection,
     * shader and blending, one unit at a time under its scissor.
     */
    private void drawHeld(){
        Draw.flush();
        arc.graphics.gl.Shader shader = Draw.getShader();
        Blending blend = Draw.getBlend();
        heldProj.set(Draw.proj());
        Batch outer = Core.batch;
        if(heldBatch == null) heldBatch = new SpriteBatch(1000);
        Core.batch = heldBatch;
        try{
            Draw.sort(false);
            Draw.proj(heldProj);
            if(shader == null) Draw.shader();
            else Draw.shader(shader);
            Draw.blend(blend);
            for(int i = 0; i < held.size; i++) drawOutside(held.get(i), heldBy.get(i));
        }finally{
            Draw.sort(false);
            Draw.shader();
            Draw.blend(Blending.normal);
            Core.batch = outer;
        }
    }

    /** That unit drawn as its carrier draws it, a second time. */
    private static void drawAgain(mindustry.world.blocks.payloads.UnitPayload up){
        // the second time without what the first laid down see-through already (the soft shadow round it: twice, it
        // was twice as dark), and without counting down its warning sign a second time in the frame
        var type = up.unit.type;
        boolean soft = type.drawSoftShadow;
        float overlay = up.overlayTime;
        type.drawSoftShadow = false;
        up.overlayTime = 0f;
        try{
            up.draw();
        }finally{
            type.drawSoftShadow = soft;
            up.overlayTime = overlay;
        }
    }

    /** Units held by unit factories and reconstructors this frame, and those blocks (the same order). */
    private final Seq<mindustry.world.blocks.payloads.UnitPayload> held = new Seq<>();
    private final Seq<Building> heldBy = new Seq<>();
    private final java.nio.IntBuffer glBox = arc.util.Buffers.newIntBuffer(16);
    private final Rect outside = new Rect();

    /**
     * What lies beyond the side of the block the unit has moved to (world units): the next block over, as far as the unit
     * can reach. The unit moves straight in or out, along one of the block's axes.
     */
    private Rect outside(Unit unit, Building b){
        float half = b.block.size * Vars.tilesize / 2f, dx = unit.x - b.x, dy = unit.y - b.y;
        float far = half + Math.max(unit.hitSize, unit.type.fullIcon.width * unit.type.fullIcon.scl()) * 2f + 16f;
        if(Math.abs(dx) >= Math.abs(dy)) return dx > 0f ? outside.set(b.x + half, b.y - far, far - half, far * 2f) : outside.set(b.x - far, b.y - far, far - half, far * 2f);
        return dy > 0f ? outside.set(b.x - far, b.y + half, far * 2f, far - half) : outside.set(b.x - far, b.y - far, far * 2f, far - half);
    }

    /** The held unit drawn again, cut at the edge of the block holding it (a scissor over what is drawn into now). */
    private void drawOutside(mindustry.world.blocks.payloads.UnitPayload up, Building b){
        if(up.unit == null || up.unit.type == null || !b.isValid()) return;
        Draw.flush();
        Rect r = outside(up.unit, b);
        // world to the pixels of what is drawn into (the window, or the game's own buffer): the batch's projection, then
        // the viewport
        Gl.getIntegerv(Gl.viewport, glBox);
        int vx = glBox.get(0), vy = glBox.get(1), vw = glBox.get(2), vh = glBox.get(3);
        arc.math.Mat proj = Draw.proj();
        Tmp.v1.set(r.x, r.y).mul(proj);
        Tmp.v2.set(r.x + r.width, r.y + r.height).mul(proj);
        int x0 = vx + (int)Math.floor((Math.min(Tmp.v1.x, Tmp.v2.x) * 0.5f + 0.5f) * vw), x1 = vx + (int)Math.ceil((Math.max(Tmp.v1.x, Tmp.v2.x) * 0.5f + 0.5f) * vw);
        int y0 = vy + (int)Math.floor((Math.min(Tmp.v1.y, Tmp.v2.y) * 0.5f + 0.5f) * vh), y1 = vy + (int)Math.ceil((Math.max(Tmp.v1.y, Tmp.v2.y) * 0.5f + 0.5f) * vh);
        if(x1 <= x0 || y1 <= y0) return;
        // (a scissor already set - none is, in the game's world drawing - is put back as it was)
        boolean was = Gl.isEnabled(Gl.scissorTest);
        int bx = 0, by = 0, bw = 0, bh = 0;
        if(was){
            Gl.getIntegerv(Gl.scissorBox, glBox);
            bx = glBox.get(0);
            by = glBox.get(1);
            bw = glBox.get(2);
            bh = glBox.get(3);
            x0 = Math.max(x0, bx);
            y0 = Math.max(y0, by);
            x1 = Math.min(x1, bx + bw);
            y1 = Math.min(y1, by + bh);
            if(x1 <= x0 || y1 <= y0) return;
        }
        Gl.enable(Gl.scissorTest);
        Gl.scissor(x0, y0, x1 - x0, y1 - y0);
        try{
            // (sorted: the parts by their own layers, as the game sorts them)
            Draw.sort(true);
            Draw.z(liftedLayer);
            drawAgain(up);
            Draw.flush();
            Draw.sort(false);
        }finally{
            if(was) Gl.scissor(bx, by, bw, bh);
            else Gl.disable(Gl.scissorTest);
        }
    }

    /**
     * After the maps of the units of that pass are drawn: the held units' maps emptied again over the blocks holding them
     * - that part of the unit is under the block's frame, drawn as the game draws it, and keeps the block's shading.
     * To be called with the picture of the units still bound; leaves the blending and colour as it found them.
     */
    public void clearHeld(float pass){
        if(held.isEmpty() || passOf(liftedLayer) != pass) return;
        Draw.flush();
        Blending previous = Draw.getBlend();
        // (the plain shader: with the maps' one, the empty colour came out as a map of its own - Cutaway does the same)
        arc.graphics.gl.Shader shader = Draw.getShader();
        Draw.shader();
        Draw.blend(Blending.disabled);
        Draw.color(0f, 0f, 0f, 0f);
        for(int i = 0; i < held.size; i++){
            Building b = heldBy.get(i);
            float size = b.block.size * Vars.tilesize;
            Fill.rect(b.x, b.y, size, size);
        }
        Draw.flush();
        Draw.color();
        if(shader == null) Draw.shader();
        else Draw.shader(shader);
        Draw.blend(previous);
    }

    private final Rect liftRect = new Rect();
    private float lookX, lookY, lookR = -1f;

    /** The layer the unit is drawn on: its own, or that of what carries it. */
    private float zOf(Unit unit){
        return carried.containsKey(unit) ? carried.get(unit, 0f) : layerOf(unit);
    }

    /** What drawUnits was given: how to switch the batch to cutting shapes out of the picture, and back to laying maps on it. */
    private Runnable cutState, layState;
    private boolean cutting;

    /**
     * Draws the maps of the units of that layer (one of those collectUnits gave), with whatever batch shader, blend
     * mode and target are set - those of "lay".
     * @param cut sets the batch up so that a sprite of the game drawn with it empties the picture where the sprite is
     * @param lay sets it back to drawing maps
     * @return how many units were drawn
     */
    public int drawUnits(float pass, Runnable cut, Runnable lay){
        cutState = cut;
        layState = lay;
        cutting = false;
        applyFilter();
        first = Core.settings.getBool(ShaderMod.normalsHeight, true) ? byHeight : byNormal;
        int drawn = 0;
        // in two rounds, as the game has it: the legs, hips and treads of all the units (a little below their layer), then
        // all the bodies and weapons - one unit's long legs must not cover another's body
        for(int round = 0; round < 2; round++){
            for(Unit unit : units){
                UnitLook look = looks.get(unit.type);
                if(look == null) continue;
                float z = zOf(unit);
                boolean own = passOf(z) == pass;
                // (on the pass of another layer: only its weapons that lie there)
                if(!own && (look.far.isEmpty() || round == 0 || !reaches(unit, look, z, pass))) continue;
                drawUnit(unit, look, round == 0, z, pass);
                if(round == 1) drawn++;
            }
        }
        if(passOf(podLayer) == pass){
            for(Object pod : pods){
                drawPod(pod);
                drawn++;
            }
        }
        drawn += layFloating(pass);
        Draw.color();
        return drawn;
    }

    /**
     * Blocks the game draws whole far above the building layers, where no building pass reaches: the core coming down
     * at the start of a map or going up in a launch (the renderer's landing at Layer.space - a large, turning copy over
     * the real core, flat until the last frame), and a building carried by a unit (BuildPayload.draw under the carrier).
     * Each entry: the Building the landing is drawn by (a core, or an accelerator launching its core), or the Unit
     * carrying a building.
     */
    private final Seq<Object> floating = new Seq<>();
    /** The layer each carrier draws the building it carries at (UnitType.drawPayload). */
    private final ObjectFloatMap<Object> floatZ = new ObjectFloatMap<>();
    /** What the game laid down for one of them, caught again in its pass. */
    private final Seq<Shot> floatShots = new Seq<>();
    /** Where caught() puts everything when not null, whatever its layer. */
    private Seq<Shot> catchAll;
    /** BuildPayload.draw: a carried building's sprites on a layer of their own below 91 all come out at this one. */
    private static final float carriedLow = 0.0011f + 89f;
    private java.lang.reflect.Method accLanding;

    private void collectFloating(Rect view){
        floating.clear();
        floatZ.clear();
        if(layers.isEmpty()) return;
        if(Vars.renderer.getLandTime() > 0f){
            Building lander = landing();
            Block shown = landingBlock(lander);
            if(shown != null && layers.containsKey(shown) && !broken.contains(shown)){
                floating.add(lander);
                addPass(Layer.space);
            }
        }
        for(Unit carrier : Groups.unit){
            if(!(carrier instanceof Payloadc pc) || !pc.hasPayload() || !carrier.isValid() || carrier.inFogTo(Vars.player.team())) continue;
            if(!(pc.payloads().first() instanceof mindustry.world.blocks.payloads.BuildPayload bp) || !layers.containsKey(bp.block()) || broken.contains(bp.block())) continue;
            // (only where the game draws the carrier, and its load with it: EntityGroup.draw, by the carrier's clipSize)
            float reach = carrier.clipSize() / 2f;
            if(carrier.x + reach < view.x || carrier.x - reach > view.x + view.width || carrier.y + reach < view.y || carrier.y - reach > view.y + view.height) continue;
            // UnitType.draw: the payload at min(z - 0.01, 99) - 0.02 of the carrier's own layer
            float z = Math.min(layerOf(carrier) - 0.01f, 99f) - 0.02f;
            floating.add(carrier);
            floatZ.put(carrier, z);
            // What it draws on a layer of its own lands at 89.0011 (BuildPayload.draw's remapping); the rest stays on the
            // carrier's layer, just under the carrier - shaded in a pass of its own right there, before the carrier is
            // drawn over it (a mega's or an oct's at 89.97, the next unit pass at 90.035 would be after the carrier).
            // A quad's load has its turret heads under its base, as the game draws it.
            addPass(carriedLow);
            float plain = carriedPass(z);
            if(!unitLayers.contains(plain)) unitLayers.add(plain);
        }
    }

    /** The pass for what a carrier's load draws on the carrier's own layer z: just after it (Scene adds unitPassOffset). */
    private static float carriedPass(float z){
        return z - Surfaces.unitPassOffset + 0.015f;
    }

    private void addPass(float z){
        float pass = passOf(z);
        if(!unitLayers.contains(pass)) unitLayers.add(pass);
    }

    /** What the renderer's landing (or launch) is drawn by: Renderer.launchAnimator, else the player's core. */
    private static Building landing(){
        Object animator;
        try{
            animator = arc.util.Reflect.get(mindustry.core.Renderer.class, Vars.renderer, "launchAnimator");
        }catch(Throwable t){
            animator = Vars.player == null ? null : Vars.player.bestCore();
        }
        return animator instanceof Building b && b.isValid() ? b : null;
    }

    /** The block whose picture that landing shows, or null while it shows none (an accelerator still charging). */
    private static Block landingBlock(Building lander){
        if(lander instanceof mindustry.world.blocks.storage.CoreBlock.CoreBuild) return lander.block;
        if(lander instanceof mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild acc){
            var a = (mindustry.world.blocks.campaign.Accelerator)acc.block;
            // (AcceleratorBuild.drawLaunch: the core flies off only once the charge is done)
            return acc.launchDuration() - Vars.renderer.getLandTime() >= a.chargeDuration ? a.launchBlock : null;
        }
        return null;
    }

    /** The maps of the floating blocks of that pass: each drawn by the game once more, its sprites caught and laid. */
    private int layFloating(float pass){
        int drawn = 0;
        for(Object o : floating){
            recycle(floatShots);
            float cover = 1f;
            float low = passOf(carriedLow), own = -1f;
            if(o instanceof Unit carrier){
                if(!(carrier instanceof Payloadc pc) || !pc.hasPayload() || !(pc.payloads().first() instanceof mindustry.world.blocks.payloads.BuildPayload bp)) continue;
                float z = floatZ.get(carrier, 0f);
                own = carriedPass(z);
                if(low != pass && own != pass) continue;
                catchDrawn(bp.block(), bp.block(), bp.build, () -> {
                    // (where the carrier holds it this frame: UnitType.drawPayload)
                    bp.set(carrier.x, carrier.y, carrier.rotation);
                    Draw.z(z);
                    bp.draw();
                });
            }else if(o instanceof Building lander){
                if(passOf(Layer.space) != pass) continue;
                Block shown = landingBlock(lander);
                if(shown == null) continue;
                catchDrawn(lander.block, shown, lander, () -> {
                    Draw.z(Layer.space);
                    drawLanding(lander);
                });
                // The clouds come down with the core in the same drawing, over it: the shading fades under them (there
                // are none unless the map's rules give them a colour - CoreBlock.CoreBuild.drawLaunch).
                if(Vars.state.rules.cloudColor.a > 1e-4f) cover = 1f - Mathf.sample(mindustry.world.blocks.storage.CoreBlock.cloudAlphas, landed(lander) + 0.25f) * 0.81f;
            }
            // only what lies on this pass's layer (a carried building's sprites are on two: remapped ones down at 89.0011)
            for(int i = floatShots.size - 1; i >= 0; i--){
                float z = floatShots.get(i).z;
                float of = own < 0f ? passOf(z) : z < 89.5f ? low : own;
                if(of != pass) spare.add(floatShots.remove(i));
            }
            if(floatShots.isEmpty()) continue;
            lay(floatShots, fadeBlue(cover));
            drawn++;
        }
        recycle(floatShots);
        return drawn;
    }

    /**
     * How far the landing is, as the game's drawing of it goes by (1 = on the ground): the renderer's own for a core;
     * for an accelerator, how far its core has flown out of the part after the charge (AcceleratorBuild.drawLaunch).
     */
    private static float landed(Building lander){
        float fin = Vars.renderer.getLandTimeIn();
        if(!(lander instanceof mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild acc)) return fin;
        var a = (mindustry.world.blocks.campaign.Accelerator)acc.block;
        float k = a.chargeDuration / (a.launchDuration + a.chargeDuration);
        return 1f - Mathf.clamp(1f - fin - k) / (1f - k);
    }

    /** The landing as the game draws it at Layer.space, without the particles and clouds round it. */
    private void drawLanding(Building lander){
        if(lander instanceof mindustry.world.blocks.storage.CoreBlock.CoreBuild core){
            core.drawLanding(core.x, core.y);
            return;
        }
        var acc = (mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild)lander;
        float flown = landed(acc);
        try{
            if(accLanding == null){
                accLanding = mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild.class.getDeclaredMethod("drawLanding", float.class, float.class, float.class);
                accLanding.setAccessible(true);
            }
            accLanding.invoke(acc, flown, acc.x, acc.y);
        }catch(ReflectiveOperationException e){
            throw new RuntimeException(e);
        }
    }

    /**
     * Has the game draw something once more with the catching brush in its hand (as capture does a building): every
     * sprite with a map of that block goes to floatShots, at the layer it was drawn on.
     */
    private void catchDrawn(Block owner, Block shown, Building build, Runnable draw){
        if(broken.contains(owner)) return;
        Batch outer = Core.batch;
        float delta = Time.delta, sclX = Draw.xscl, sclY = Draw.yscl, laser = mindustry.core.Renderer.laserOpacity;
        boolean muted = LightTap.muted;
        float zWas = Draw.z();
        catching = layers.get(shown);
        catchingBuild = build;
        catchHeads = false;
        catchAll = floatShots;
        catchAlso = null;
        shine = Gloss.of(shown);
        Core.batch = catcher;
        Time.delta = 0f;
        LightTap.muted = true;
        mindustry.core.Renderer.laserOpacity = 0f;
        try{
            Draw.reset();
            draw.run();
        }catch(Throwable t){
            broken.add(owner);
            Log.err("[mshaders] " + owner.name + " could not be drawn a second time for its normal maps; it is left out", t);
        }finally{
            Draw.zTransform();
            Draw.reset();
            Draw.blend();
            Draw.shader();
            Core.batch = outer;
            Draw.z(zWas);
            Draw.xscl = sclX;
            Draw.yscl = sclY;
            Time.delta = delta;
            LightTap.muted = muted;
            mindustry.core.Renderer.laserOpacity = laser;
            catching = null;
            catchingBuild = null;
            catchAll = null;
        }
    }

    private TextureRegion pick(TextureRegion[] of){
        return of == null ? null : of[first] != null ? of[first] : of[1 - first];
    }

    /** Whether a unit on the layer z has a weapon that is shaded in that pass, another than its own. */
    private boolean reaches(Unit unit, UnitLook look, float z, float pass){
        if(isHeld(unit)) return false;
        for(int i = 0; i < look.far.size; i++) if(passAt(z + look.far.items[i], z, false) == pass) return true;
        return false;
    }

    /**
     * One unit's sprites, each placed and turned the way the game draws it (UnitType.draw): what lies under the body
     * (under), or the body and its weapons. Of a unit on another layer (z) than that of the pass, only its weapons there.
     */
    private void drawUnit(Unit unit, UnitLook look, boolean under, float z, float pass){
        UnitType type = unit.type;
        shine = look.gloss;
        float x = unit.x, y = unit.y, turn = unit.rotation - 90f;
        if(unit instanceof Mechc mech){
            // UnitType.drawMech(): two legs - one sprite, flipped for the other side - that swing forward and back and
            // are drawn shorter while lifted; then the hip. In flight (a nova boosting) the legs fold back.
            float e = unit.elevation, base = mech.baseRotation();
            float sin = Mathf.lerp(Mathf.sin(mech.walkExtend(true), 2f / Mathf.PI, 1f), 0f, e);
            float extension = Mathf.lerp(mech.walkExtend(false), 0f, e), boost = e * 2f;
            TextureRegion leg = under ? pick(look.leg) : null;
            if(leg != null){
                for(int i : Mathf.signs){
                    layer(leg, unit.x + Angles.trnsx(base, extension * i - boost, -boost * i), unit.y + Angles.trnsy(base, extension * i - boost, -boost * i),
                        i, 1f - Math.max(-sin * i, 0f) * 0.5f, 0f, 0f, base - 90f + 35f * i * e);
                }
            }
            if(under){
                TextureRegion hipMap = pick(look.hip);
                // (no map of its own over legs that have one: the hip's sprite empties their picture where it lies -
                // the maker leaves the hips flat: "they'd all be painted flat anyway")
                if(hipMap == null && leg != null) cut(type.baseRegion, unit.x, unit.y, base - 90f);
                else layer(hipMap, unit.x, unit.y, false, false, base - 90f);
            }
            // the body sways on the legs (UnitType.draw moves the unit by this much while it draws the rest)
            float side = Mathf.lerp(Mathf.sin(mech.walkExtend(true), 2f / Mathf.PI, 1f) * type.mechSideSway, 0f, e);
            float front = Mathf.lerp(Mathf.sin(mech.walkExtend(true), 1f / Mathf.PI, 1f) * type.mechFrontSway, 0f, e);
            x += Angles.trnsx(base, 0f, side) + Angles.trnsx(base + 90f, 0f, front);
            y += Angles.trnsy(base, 0f, side) + Angles.trnsy(base + 90f, 0f, front);
        }
        if(under){
            // (a unit carried as payload is drawn without its legs: UnitType.draw)
            if(unit instanceof Legsc legged && !carried.containsKey(unit)) drawLegs(unit, legged, look);
            // UnitType.drawTank(): the treads lie under the body, turned with it
            if(unit instanceof Tankc) layer(pick(look.treads), unit.x, unit.y, false, false, turn);
            return;
        }
        boolean own = passOf(z) == pass, whole = !look.far.isEmpty() && isHeld(unit);
        if(look.parts != null){
            boolean tail = own && unit instanceof Crawlc crawl && drawCrawl(unit, crawl, look);
            drawParts(unit, look, x, y, z, pass, whole, tail);
            return;
        }
        // weapons the game draws below the body, the tail of a crawling unit, the body, then the weapons on it
        drawWeapons(unit, look, x, y, true, z, pass, whole);
        if(!own){
            drawWeapons(unit, look, x, y, false, z, pass, whole);
            return;
        }
        boolean tail = unit instanceof Crawlc crawl && drawCrawl(unit, crawl, look);
        if(type.drawBody){
            TextureRegion body = pick(look.body);
            // (no map of its own over a tail that has one: the body's sprite empties the tail's picture where it lies on it)
            if(body == null && tail) cut(type.region, x, y, turn);
            else layer(body, x, y, false, false, turn);
        }
        drawWeapons(unit, look, x, y, false, z, pass, whole);
    }

    /** What a unit with moving parts draws in this pass, in the game's order (drawParts). */
    private final Seq<Shot> partShots = new Seq<>();
    /** The unit whose parts are being drawn with the catching brush (null: a building is). */
    private UnitLook partsOf;
    /** The layer of that unit, the pass its parts are wanted for, whether that pass takes all of them (passAt). */
    private float partsZ, partsPass;
    private boolean partsWhole;
    /** Unit types whose parts could not be drawn a second time: their parts are left out from then on. */
    private final ObjectSet<UnitType> brokenParts = new ObjectSet<>();

    /**
     * The body and weapons of a unit with moving parts (RegionPart: the plates of conquer's cannon that slide apart, the
     * blades of obviate): how far each part is moved, turned and mirrored is worked out by the game itself - its own
     * drawing of the part, with the catching brush in its hand and the numbers UnitType.draw and Weapon.draw give it.
     * All of it is then laid by its layers, as the game sorts it: some parts lie under their weapon, some on it.
     */
    private void drawParts(Unit unit, UnitLook look, float x, float y, float z, float pass, boolean whole, boolean tail){
        UnitType type = unit.type;
        recycle(partShots);
        float turn = unit.rotation - 90f;
        TextureRegion body = type.drawBody ? pick(look.body) : null;
        if(body != null || tail && type.drawBody) addShot(body, type.region, x, y, false, turn, z, z, pass, whole);
        Batch outer = Core.batch;
        float sclX = Draw.xscl, sclY = Draw.yscl;
        boolean muted = LightTap.muted, parts = !brokenParts.contains(type);
        partsOf = look;
        partsZ = z;
        partsPass = pass;
        partsWhole = whole;
        Core.batch = catcher;
        LightTap.muted = true;
        try{
            Draw.reset();
            Draw.blend();
            WeaponMount[] mounts = unit.mounts;
            for(int i = 0; i < mounts.length && i < look.weapons.length; i++){
                WeaponMount mount = mounts[i];
                Weapon weapon = mount.weapon;
                float at = z + weapon.layerOffset;
                float recoil = Mathf.pow(mount.recoil, weapon.recoilPow) * weapon.recoil;
                float aim = turn + (weapon.rotate ? mount.rotation : weapon.baseRotation);
                float wx = x + Angles.trnsx(turn, weapon.x, weapon.y) + Angles.trnsx(aim, 0f, -recoil), wy = y + Angles.trnsy(turn, weapon.x, weapon.y) + Angles.trnsy(aim, 0f, -recoil);
                boolean moving = parts && weapon.parts.size > 0;
                if(moving) drawWeaponParts(mount, wx, wy, aim, at, true);
                TextureRegion map = pick(look.weapons[i]);
                if(map != null || weapon.region.found()) addShot(map, weapon.region, wx, wy, weapon.flipSprite, aim, at, z, pass, whole);
                if(moving) drawWeaponParts(mount, wx, wy, aim, at, false);
            }
            for(int i = 0; parts && i < type.parts.size; i++){
                DrawPart part = type.parts.get(i);
                if(!(part instanceof RegionPart)) continue;
                WeaponMount mount = mounts.length > part.weaponIndex ? mounts[part.weaponIndex] : null;
                if(mount != null) DrawPart.params.set(mount.warmup, mount.reload / mount.weapon.reload, mount.smoothReload, mount.heat, mount.recoil, mount.charge, x, y, unit.rotation);
                else DrawPart.params.set(0f, 0f, 0f, 0f, 0f, 0f, x, y, unit.rotation);
                if(unit instanceof arc.math.Scaled s) DrawPart.params.life = s.fin();
                Draw.z(z);
                Draw.color();
                part.draw(DrawPart.params);
            }
        }catch(Throwable t){
            brokenParts.add(type);
            Log.err("[mshaders] the parts of " + type.name + " could not be drawn a second time for their normal maps; they are left out", t);
        }finally{
            Draw.reset();
            Draw.blend();
            Core.batch = outer;
            Draw.xscl = sclX;
            Draw.yscl = sclY;
            LightTap.muted = muted;
            partsOf = null;
        }
        sortByLayer(partShots);
        for(int i = 0; i < partShots.size; i++){
            Shot s = partShots.get(i);
            if((s.map == null) != cutting){
                cutting = !cutting;
                (cutting ? cutState : layState).run();
            }
            if(cutting) Draw.color();
            else laying(s, 0f);
            Draw.rect(cutting ? s.sprite : s.map, s.x + s.width / 2f, s.y + s.height / 2f, s.width, s.height, s.originX, s.originY, s.degrees);
        }
        if(cutting){
            layState.run();
            cutting = false;
        }
        recycle(partShots);
    }

    /** Weapon.draw(): the parts of a weapon that lie under it, or those on it. */
    private static void drawWeaponParts(WeaponMount mount, float x, float y, float aim, float at, boolean under){
        Weapon weapon = mount.weapon;
        DrawPart.params.set(mount.warmup, mount.reload / weapon.reload, mount.smoothReload, mount.heat, mount.recoil, mount.charge, x, y, aim + 90f);
        DrawPart.params.sideMultiplier = weapon.flipSprite ? -1 : 1;
        for(int i = 0; i < weapon.parts.size; i++){
            DrawPart part = weapon.parts.get(i);
            if(part.under != under || !(part instanceof RegionPart)) continue;
            DrawPart.params.setRecoil(part.recoilIndex >= 0 && mount.recoils != null ? mount.recoils[part.recoilIndex] : mount.recoil);
            Draw.z(at);
            Draw.color();
            part.draw(DrawPart.params);
        }
    }

    /** Notes a sprite of a unit with moving parts, turned about its middle, if it is shaded in this pass (map null: it empties the picture). */
    private void addShot(TextureRegion map, TextureRegion sprite, float x, float y, boolean flip, float degrees, float at, float z, float pass, boolean whole){
        if(passAt(at, z, whole) != pass) return;
        TextureRegion of = map != null ? map : sprite;
        float w = (map != null ? map.width / 4f : sprite.width * sprite.scl()) * (flip ? -1f : 1f), h = map != null ? map.height / 4f : sprite.height * sprite.scl();
        partShot(map, map != null ? null : of, x - w / 2f, y - h / 2f, w / 2f, h / 2f, w, h, degrees, at);
    }

    private void partShot(TextureRegion map, TextureRegion sprite, float x, float y, float originX, float originY, float width, float height, float degrees, float z){
        Shot s = spare.isEmpty() ? new Shot() : spare.pop();
        s.map = map;
        s.sprite = sprite;
        s.x = x;
        s.y = y;
        s.originX = originX;
        s.originY = originY;
        s.width = width;
        s.height = height;
        s.degrees = degrees;
        s.z = z;
        s.shine = shine;
        partShots.add(s);
    }

    /** A sprite of a unit's moving part, as the game has just laid it down (Catcher). */
    private void caughtPart(TextureRegion region, float x, float y, float originX, float originY, float width, float height, float rotation, float z, float colour, Blending blend){
        // (its outline has a sprite of its own; glow and heat are light, not surface)
        if(!(region instanceof TextureAtlas.AtlasRegion named) || named.name == null || !partsOf.partNames.contains(named.name)) return;
        if(blend != null && blend != Blending.normal || (Float.floatToRawIntBits(colour) >>> 24 & 0xff) < 128) return;
        if(passAt(z, partsZ, partsWhole) != partsPass) return;
        TextureRegion map = pick(partsOf.parts.get(named.name));
        partShot(map, map != null ? null : region, x, y, originX, originY, width, height, rotation, z);
    }

    /**
     * UnitType.drawCrawl(), the tail of a crawling unit (latum, renale): its pieces one after the other, each swaying
     * sideways (a sine of the crawl time, each piece a little later) and turned part of the way from where the tail last
     * pointed (segmentRot) to where the unit looks - the first piece wholly the former, the last the latter. The game
     * draws them on the unit's own layer, before the body. A piece without a map of its own empties the picture where
     * its sprite lies (it covers the pieces before it, as in the game).
     * @return whether any piece has a map
     */
    private boolean drawCrawl(Unit unit, Crawlc crawl, UnitLook look){
        UnitType type = unit.type;
        int n = Math.min(type.segments, look.segments.length);
        boolean any = false;
        for(int i = 0; i < n; i++) any |= pick(look.segments[i]) != null;
        if(!any) return false;
        // (units made of segments are left out: collectUnits)
        float time = crawl.crawlTime();
        for(int i = 0; i < n; i++){
            float sway = Mathf.sin(time + i * type.segmentPhase, type.segmentScl, type.segmentMag);
            // (one piece alone: the game divides by nothing there; taken as the first)
            float rot = Mathf.slerp(crawl.segmentRot(), unit.rotation, type.segments > 1 ? i / (type.segments - 1f) : 0f);
            float px = unit.x + Angles.trnsx(rot, sway), py = unit.y + Angles.trnsy(rot, sway);
            TextureRegion map = pick(look.segments[i]);
            if(map != null) layer(map, px, py, false, false, rot - 90f);
            else if(type.segmentRegions != null && i < type.segmentRegions.length) cut(type.segmentRegions[i], px, py, rot - 90f);
        }
        return true;
    }

    /** A sprite of the game without a map, drawn exactly where the game draws it, emptying the picture there. */
    private void cut(TextureRegion sprite, float x, float y, float degrees){
        if(sprite == null || !sprite.found() || cutState == null) return;
        cutState.run();
        Draw.color();
        Draw.rect(sprite, x, y, sprite.width * sprite.scl(), sprite.height * sprite.scl(), degrees);
        layState.run();
    }

    private final arc.math.geom.Vec2 hip = new arc.math.geom.Vec2(), back = new arc.math.geom.Vec2();

    /**
     * UnitType.drawLegs(), the legs of a unit on many legs (the maker: "do the legged units too"), in the game's order:
     * leg by leg - from both ends of the list in turn - the foot, the upper part (hip to knee), the lower part (knee to
     * foot; under the upper one if the type says so), the knee; then where each leg meets the body, then the base. The
     * two parts of a leg are stretched along their length (Lines.line) and those of one side are mirrored across it.
     */
    private void drawLegs(Unit unit, Legsc legged, UnitLook look){
        UnitType type = unit.type;
        mindustry.entities.Leg[] legs = legged.legs();
        TextureRegion foot = pick(look.foot), upper = pick(look.leg), joint = pick(look.joint);
        // (the game's lower part is the upper one's sprite when the type has no "-leg-base" of its own)
        TextureRegion lower = type.legBaseRegion == type.legRegion || !Core.atlas.has(type.name + "-leg-base") ? upper : pick(look.legBase);
        float rotation = legged.baseRotation();
        for(int j = legs.length - 1; j >= 0; j--){
            int i = j % 2 == 0 ? j / 2 : legs.length - 1 - j / 2;
            mindustry.entities.Leg leg = legs[i];
            int flips = Mathf.sign(i >= legs.length / 2f);
            legged.legOffset(hip, i).add(unit.x, unit.y);
            back.set(leg.base).sub(leg.joint).inv().setLength(type.legExtension);
            if(foot != null && type.footRegion.found()) layer(foot, leg.base.x, leg.base.y, false, false, hip.angleTo(leg.base));
            float scl = type.legRegion.scl();
            float upperWidth = type.legRegion.height * scl * flips, lowerWidth = type.legBaseRegion.height * scl * flips;
            if(type.legBaseUnder) segment(lower, leg.joint.x + back.x, leg.joint.y + back.y, leg.base.x, leg.base.y, lowerWidth);
            segment(upper, hip.x, hip.y, leg.joint.x, leg.joint.y, upperWidth);
            if(!type.legBaseUnder) segment(lower, leg.joint.x + back.x, leg.joint.y + back.y, leg.base.x, leg.base.y, lowerWidth);
            if(joint != null && type.jointRegion.found()) layer(joint, leg.joint.x, leg.joint.y, false, false, 0f);
        }
        TextureRegion jointBase = pick(look.jointBase);
        if(jointBase != null && type.baseJointRegion.found()){
            for(int j = legs.length - 1; j >= 0; j--){
                int i = j % 2 == 0 ? j / 2 : legs.length - 1 - j / 2;
                legged.legOffset(hip, i).add(unit.x, unit.y);
                layer(jointBase, hip.x, hip.y, false, false, rotation);
            }
        }
        if(type.baseRegion.found()) layer(pick(look.hip), unit.x, unit.y, false, false, rotation - 90f);
    }

    /**
     * A part of a leg as Lines.line(region, x1, y1, x2, y2, false) draws it: the picture's width stretched from the one
     * point to the other, its height across (that wide; negative: mirrored across the length). The angle along it rides in
     * the colour as for any picture, the mirroring as an up-down one; the stretching is left out of the light.
     */
    private void segment(TextureRegion map, float x1, float y1, float x2, float y2, float width){
        if(map == null) return;
        float len = Mathf.dst(x1, y1, x2, y2);
        if(len < 0.001f) return;
        float degrees = Angles.angle(x1, y1, x2, y2);
        Draw.color(Mathf.cosDeg(degrees) * 0.5f + 0.5f, Mathf.sinDeg(degrees) * 0.5f + 0.5f, width < 0f ? 0.5f : 0f, shine);
        float hs = width / 2f, nx = (x2 - x1) / len * hs, ny = (y2 - y1) / len * hs;
        Fill.quad(map, x1 - ny, y1 + nx, x1 + ny, y1 - nx, x2 + ny, y2 - nx, x2 - ny, y2 + nx);
    }

    /** Weapon.draw(): each weapon at its place on the unit, turned to where it aims and pushed back by its recoil. */
    private void drawWeapons(Unit unit, UnitLook look, float x, float y, boolean under, float z, float pass, boolean whole){
        float turn = unit.rotation - 90f;
        WeaponMount[] mounts = unit.mounts;
        for(int i = 0; i < mounts.length && i < look.weapons.length; i++){
            TextureRegion map = pick(look.weapons[i]);
            Weapon weapon = mounts[i].weapon;
            // a weapon drawn far above or below its unit is shaded in the pass of the layer it is on (passAt)
            if((weapon.layerOffset < 0f) != under || passAt(z + weapon.layerOffset, z, whole) != pass) continue;
            // a weapon under the body needs no cutting out: the body's map covers it as the body covers the weapon
            if(map == null && (under || !weapon.region.found() || cutState == null)) continue;
            float recoil = Mathf.pow(mounts[i].recoil, weapon.recoilPow) * weapon.recoil;
            float aim = turn + (weapon.rotate ? mounts[i].rotation : weapon.baseRotation);
            float wx = x + Angles.trnsx(turn, weapon.x, weapon.y) + Angles.trnsx(aim, 0f, -recoil), wy = y + Angles.trnsy(turn, weapon.x, weapon.y) + Angles.trnsy(aim, 0f, -recoil);
            if(map == null){
                // No map of its own: the weapon's own sprite, exactly where the game draws it, empties the picture
                // there - so the weapon is not shaded as if it were part of the plates it lies on.
                if(!cutting){
                    cutState.run();
                    cutting = true;
                }
                Draw.color();
                Draw.rect(weapon.region, wx, wy, weapon.region.width * weapon.region.scl() * (weapon.flipSprite ? -1f : 1f), weapon.region.height * weapon.region.scl(), aim);
                continue;
            }
            if(cutting){
                layState.run();
                cutting = false;
            }
            // the weapon of the other side is the same sprite flipped left to right (Weapon.flipSprite)
            layer(map, wx, wy, weapon.flipSprite, false, aim);
        }
        if(cutting){
            layState.run();
            cutting = false;
        }
    }

    /**
     * A height map the way it is kept in the texture: red = height (the brightness of the picture), green and blue 0,
     * transparent where the picture is. Blue 0 is what tells it from a normal map, whose blue is never below half.
     *
     * The heights are NOT turned into directions here. They are drawn into the frame's picture as heights, and the
     * shading pass works out the lean of every pixel from the heights around it on the screen (mshaders-shape.frag) -
     * so a pixel at the edge of a tile sees the height of the tile next to it, whatever shape, frame and direction that
     * one has. (The first version worked the directions out here, per picture, taking "the same height" for everything
     * beyond the picture's edge: every outline was cut off where two conveyor tiles met.)
     */
    static Pixmap fromHeight(Pixmap heights){
        Pixmap out = new Pixmap(heights.width, heights.height);
        for(int x = 0; x < heights.width; x++){
            for(int y = 0; y < heights.height; y++){
                int c = heights.get(x, y);
                out.set(x, y, (c & 0xff) < 128 ? 0 : Color.rgba8888(level(c), 0f, 0f, 1f));
            }
        }
        return out;
    }

    private static float level(int rgba){
        return ((rgba >>> 24) + (rgba >>> 16 & 0xff) + (rgba >>> 8 & 0xff)) / (3f * 255f);
    }

    /**
     * Draws the maps of every building in view that has any, with whatever batch shader and target are set.
     * @return how many buildings were drawn
     */
    public int draw(){
        if(layers.isEmpty() || Vars.world == null) return 0;
        applyFilter();
        carrying.clear();
        recycle(headShots);
        first = Core.settings.getBool(ShaderMod.normalsHeight, true) ? byHeight : byNormal;
        float hw = Core.camera.width / 2f, hh = Core.camera.height / 2f;
        // a building is found on its own tile, which for a large block lies near its middle: look a few tiles beyond the view
        int margin = 8;
        int x0 = Math.max((int)((Core.camera.position.x - hw) / Vars.tilesize) - margin, 0);
        int y0 = Math.max((int)((Core.camera.position.y - hh) / Vars.tilesize) - margin, 0);
        int x1 = Math.min((int)((Core.camera.position.x + hw) / Vars.tilesize) + margin, Vars.world.width() - 1);
        int y1 = Math.min((int)((Core.camera.position.y + hh) / Vars.tilesize) + margin, Vars.world.height() - 1);
        // which blocks have maps, by id: looked up for every tile in view (in the map of blocks that was a good share of the pass)
        int ids = Vars.content.blocks().size;
        if(mapped.length < ids) mapped = new boolean[ids];
        java.util.Arrays.fill(mapped, false);
        for(Block b : layers.keys()) if(b.id < mapped.length) mapped[b.id] = true;
        int drawn = 0;
        noOther = Core.settings.getBool("mshaders-test-noalso", false);
        // (test: every building in the margin, as before)
        boolean clip = !Core.settings.getBool("mshaders-test-noclip", false);
        for(int x = x0; x <= x1; x++){
            for(int y = y0; y <= y1; y++){
                Tile tile = Vars.world.tile(x, y);
                Building build = tile == null ? null : tile.build;
                if(build == null || build.tile != tile || build.block.id >= mapped.length) continue;
                // (a payload conveyor or holder with no map of its own, the building it carries may: capture then catches that alone)
                if(!mapped[build.block.id] && otherDrawn(build) == null) continue;
                // the same rule the game draws buildings by (BlockRenderer.drawBlocks): nothing that the fog of war hides
                if(build.inFogTo(Vars.player.team()) && !build.wasVisible) continue;
                // and, as the game does, nothing whose drawing reaches nowhere into the view (Block.clipSize): the margin
                // above only finds the large ones, it is not a reason to draw every building in it once more
                if(clip && !(Math.abs(build.x - Core.camera.position.x) < hw + build.block.clipSize / 2f && Math.abs(build.y - Core.camera.position.y) < hh + build.block.clipSize / 2f)){
                    clipped++;
                    continue;
                }
                if(capture(build, true)) drawn++;
                if(build instanceof Conveyor.ConveyorBuild belt && belt.len > 0) carrying.add(belt);
            }
        }
        lay(shots);
        recycle(shots);
        Draw.color();
        return drawn;
    }

    /** (test) buildings near the view left out because their drawing does not reach into it (draw) */
    public static int clipped;

    /** The kind of map that wins where a sprite has both (the "prefer height maps" setting). */
    private int first;

    /**
     * Has the game draw that building once more, as BlockRenderer does (what it laid into its cache of still buildings,
     * then what it draws every frame), with the brush that catches its sprites (Catcher) in its hand. What it lays down
     * on the turret layer goes to headShots if heads is true, the rest to shots.
     * @return true if any of its sprites has a map
     */
    private boolean capture(Building build, boolean heads){
        Block block = build.block;
        ObjectMap<String, TextureRegion[]> of = layers.get(block);
        Block other = otherDrawn(build);
        // (a payload conveyor has no map of its own: only what rides on it)
        if(of == null && other != null) of = noMaps;
        if(of == null || broken.contains(block)) return false;
        catchAlso = other == null ? null : layers.get(other);
        alsoShine = other == null ? 0f : Gloss.of(other);
        int had = shots.size + headShots.size;
        Batch outer = Core.batch;
        float delta = Time.delta, sclX = Draw.xscl, sclY = Draw.yscl;
        boolean muted = LightTap.muted;
        catching = of;
        catchingBuild = build;
        catchHeads = heads;
        // test profile only: what each kind of block lays down, once ("*" = has a map), to the log
        if(Core.settings.getBool("mshaders-test-surflog", false) && told.add(block)) telling = new StringBuilder();
        shine = Gloss.of(block);
        Core.batch = catcher;
        // drawn a second time, nothing may move on (a water extractor turns its rotator in its draw()), and no light is
        // given twice
        Time.delta = 0f;
        LightTap.muted = true;
        // (nor a power node's lasers: never a shot, only time - drawn by the game itself and by PowerLines)
        float laser = mindustry.core.Renderer.laserOpacity;
        boolean noLasers = Vars.renderer.lights instanceof LightTap && !Core.settings.getBool("mshaders-test-capturelasers", false);
        try{
            Draw.reset();
            if(block.drawCached){
                // (the cache of still buildings lies under all the game draws every frame)
                Draw.z(Layer.blockUnder - 0.5f);
                build.drawCached();
                Draw.reset();
                Draw.scl(1f, 1f);
            }
            if(block.drawDynamic){
                Draw.z(Layer.block);
                if(noLasers) mindustry.core.Renderer.laserOpacity = 0f;
                block.drawBase(build.tile);
                mindustry.core.Renderer.laserOpacity = laser;
            }
        }catch(Throwable t){
            // (a payload conveyor has nothing of its own to fail: what it carries did)
            Block failed = of == noMaps && other != null ? other : block;
            broken.add(failed);
            Log.err("[mshaders] " + failed.name + " could not be drawn a second time for its normal maps; it is left out", t);
        }finally{
            if(telling != null){
                Log.info("[mshaders] caught from @ (maps: @):@", block.name, of.keys().toSeq().toString(","), telling);
                telling = null;
            }
            Draw.reset();
            Draw.blend();
            Draw.shader();
            Core.batch = outer;
            Draw.xscl = sclX;
            Draw.yscl = sclY;
            Time.delta = delta;
            LightTap.muted = muted;
            mindustry.core.Renderer.laserOpacity = laser;
            catching = null;
            catchingBuild = null;
            catchAlso = null;
            // (a payload's drawing that failed half way leaves the game's layer remapping on: BuildPayload.draw)
            Draw.zTransform();
        }
        return shots.size + headShots.size > had;
    }

    /** A map set with nothing in it: for a building that has none, drawn again for what it carries. */
    private static final ObjectMap<String, TextureRegion[]> noMaps = new ObjectMap<>();
    /**
     * The maps of another block that the one being drawn again draws whole (caught looks there second), and how glossy
     * that block is. (The accelerator's printed core is drawn in the accent colour as strong as the accelerator is warm:
     * unpowered it fades out, and its map with it - the usual rule for faint sprites.)
     */
    private ObjectMap<String, TextureRegion[]> catchAlso;
    private float alsoShine;
    /** (test: mshaders-test-noalso - as before otherDrawn, to compare) */
    private boolean noOther;

    /**
     * Another block with maps that this building draws whole as part of itself, or null. A building riding a payload
     * conveyor or router, or held by a payload block (loader, unloader, constructor, assembler, mass driver,
     * deconstructor...): the game has the holder draw it (BuildPayload.draw at blockOver), so its sprites were looked up
     * in the holder's maps and dropped - flat, or with the holder's arrows' relief under it. And the core an
     * interplanetary accelerator has built (printed over it, Accelerator.AcceleratorBuild.draw), or is launching.
     */
    private Block otherDrawn(Building build){
        if(noOther) return null;
        mindustry.world.blocks.payloads.Payload p = null;
        if(build instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild pcb) p = pcb.item;
        else if(build instanceof mindustry.world.blocks.payloads.PayloadBlock.PayloadBlockBuild<?> pb) p = pb.payload;
        // (half printed only with the mod's print, bottom up: the game's own prints a diamond from the edges in)
        else if(build instanceof mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild acc && (acc.progress >= 0.999f || acc.launching || acc.progress > 0.001f && ConstructFx.blocksActive())){
            Block core = ((mindustry.world.blocks.campaign.Accelerator)acc.block).launchBlock;
            return core != null && layers.containsKey(core) && !broken.contains(core) ? core : null;
        }
        return p instanceof mindustry.world.blocks.payloads.BuildPayload bp && layers.containsKey(bp.block()) && !broken.contains(bp.block()) ? bp.block() : null;
    }

    /** A sprite the game has just laid down (Catcher): if it has a map, noted to be laid down in its place. */
    private void caught(TextureRegion region, float x, float y, float originX, float originY, float width, float height, float rotation,
                        float z, float colour, Blending blend){
        if(catching == null || !(region instanceof TextureAtlas.AtlasRegion named) || named.name == null) return;
        if(telling != null) telling.append(' ').append(named.name).append(catching.containsKey(named.name) ? "*" : catchAlso != null && (catchAlso.containsKey(named.name) || named.name.endsWith("-full") && catchAlso.containsKey(named.name.substring(0, named.name.length() - 5))) ? "**" : "").append('@').append(Strings.autoFixed(z, 2))
            .append(blend != null && blend != Blending.normal ? "+blend" : "").append((Float.floatToRawIntBits(colour) >>> 24 & 0xff) < 128 ? "+faint" : "");
        TextureRegion[] pair = catching.get(named.name);
        float gloss = shine;
        boolean other = false;
        // another block drawn by this one (catchAlso): the building it carries as payload, the core an accelerator holds
        if(pair == null && catchAlso != null){
            pair = catchAlso.get(named.name);
            // (a block's whole icon, "<sprite>-full": the size of its sprite, the same relief)
            if(pair == null && named.name.endsWith("-full")) pair = catchAlso.get(named.name.substring(0, named.name.length() - 5));
            if(pair != null){
                gloss = alsoShine;
                other = true;
            }
        }
        if(pair == null){
            coverMade(named, x, y, originX, originY, width, height, rotation, z, blend);
            return;
        }
        // laid on as light (glow, heat: another blending) or see-through (a shadow, the fading second copy of a spinning
        // sprite): not the surface
        if(blend != null && blend != Blending.normal) return;
        // The core an accelerator prints over itself (AcceleratorBuild.draw at Layer.blockBuilding, the block-build
        // shader): drawn in the accent colour as strong as the accelerator is warm, but that only tints the blueprint -
        // what is printed is whole, powered or not. Printed from the bottom up (the mod's print, ConstructFx): the map
        // only that far.
        float printed = 1f;
        if(other && catchingBuild instanceof mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild acc && !acc.launching) printed = Mathf.clamp(acc.progress);
        else if((Float.floatToRawIntBits(colour) >>> 24 & 0xff) < 128) return;
        if(printed <= 0.001f) return;
        // (a factory's top gone see-through under the cursor: TopPeek - its shading would stay with no top under it)
        if(TopPeek.hidesMap(catchingBuild, region)) return;
        TextureRegion map = pair[first] != null ? pair[first] : pair[1 - first];
        if(map == null) return;
        // the buildings' picture is laid on just below the turret layer (Scene: shapePass), the heads' just above it
        // (something drawn far above the blocks - a core coming down, a building a unit carries: all into its own list)
        Seq<Shot> into = catchAll != null ? catchAll : z < Layer.turret - 1f ? below : catchHeads && z <= Layer.turret + headPassOffset ? headShots : null;
        if(into == null) return;
        Shot shot = spare.isEmpty() ? new Shot() : spare.pop();
        shot.map = map;
        shot.x = x;
        shot.y = y;
        shot.originX = originX;
        shot.originY = originY;
        shot.width = width;
        shot.height = height;
        shot.degrees = rotation;
        shot.z = z;
        shot.shine = gloss;
        if(printed < 0.999f){
            // the bottom of the map (v2 is the bottom edge of a region), over the bottom of the sprite
            shot.cut.set(map);
            shot.cut.set(map.u, map.v2 - (map.v2 - map.v) * printed, map.u2, map.v2);
            shot.map = shot.cut;
            shot.height *= printed;
            shot.originY = shot.height / 2f;
        }
        into.add(shot);
        if(into == below && z > Layer.blockOver + 0.06f && z < Layer.blockOver + 0.5f){
            Shot copy = spare.isEmpty() ? new Shot() : spare.pop();
            copy.map = map;
            copy.x = x;
            copy.y = y;
            copy.originX = originX;
            copy.originY = originY;
            copy.width = width;
            copy.height = height;
            copy.degrees = rotation;
            copy.z = z;
            copy.shine = gloss;
            overArms.add(copy);
        }
        // (test: mshaders-test-mapcheck - the sprite and its map side by side, drawn over the next frame)
        if(mapCheck && (!Core.settings.getBool("mshaders-test-mapcheckheads", false) || into == headShots)){
            checks.add(new Object[]{region, map});
            checkArgs.add(x, y, originX, originY);
            checkArgs.add(width, height, rotation);
        }
    }

    /** Test view (mshaders-test-mapcheck): every sprite that got a map, as the game drew it in red, its map in green. */
    private boolean mapCheck;
    private final Seq<Object[]> checks = new Seq<>();
    private final FloatSeq checkArgs = new FloatSeq();

    private void drawMapCheck(){
        boolean was = mapCheck;
        mapCheck = Core.settings.getBool("mshaders-test-mapcheck", false);
        if(was && checks.size > 0){
            float z = Draw.z();
            Draw.z(Layer.max - 2f);
            Draw.color(0f, 0f, 0f, 0.85f);
            Fill.rect(Core.camera.position.x, Core.camera.position.y, Core.camera.width, Core.camera.height);
            Draw.z(Layer.max - 1f);
            // red: the sprite; green over it, half see-through: its map. Red alone = sprite with no map there, dark
            // green = map with no sprite, olive = both
            for(int pass = 0; pass < 2; pass++){
                Draw.z(Layer.max - 1f + pass * 0.5f);
                Draw.color();
                Draw.mixcol(pass == 0 ? Color.red : Color.green, 1f);
                for(int i = 0; i < checks.size; i++){
                    float[] a = checkArgs.items;
                    int o = i * 7;
                    TextureRegion r = (TextureRegion)checks.get(i)[pass];
                    Draw.alpha(pass == 0 ? 1f : 0.5f);
                    Draw.rect(r, a[o] + a[o + 4] / 2f, a[o + 1] + a[o + 5] / 2f, a[o + 4], a[o + 5], a[o + 2], a[o + 3], a[o + 6]);
                }
            }
            Draw.mixcol();
            Draw.color();
            Draw.z(z);
        }
        checks.clear();
        checkArgs.clear();
    }

    /** The maps of those sprites, in the order of their layers as the game sorts them, each where its sprite was. */
    private void lay(Seq<Shot> list){
        lay(list, 0f);
    }

    /** The same, with this much added to blue: how much of each map to lay (fadeBlue), 0 for all of it. */
    private void lay(Seq<Shot> list, float fade){
        sortByLayer(list);
        for(int i = 0; i < list.size; i++){
            Shot s = list.get(i);
            laying(s, fade);
            Draw.rect(s.map, s.x + s.width / 2f, s.y + s.height / 2f, s.width, s.height, s.originX, s.originY, s.degrees);
        }
    }

    /**
     * The angle rides along as a colour: red = cosine, green = sine (0..1); blue says which way the sprite is mirrored
     * (0, 1/4 = left-right, 1/2 = up-down, 3/4 = both); alpha = how glossy the block is. Read back in mshaders-normals.frag.
     */
    private static void laying(Shot s, float fade){
        Draw.color(Mathf.cosDeg(s.degrees) * 0.5f + 0.5f, Mathf.sinDeg(s.degrees) * 0.5f + 0.5f, (s.width < 0f ? 0.25f : 0f) + (s.height < 0f ? 0.5f : 0f) + fade, s.shine);
    }

    /** Which blocks have maps, by block id (draw). */
    private boolean[] mapped = new boolean[0];
    private final arc.struct.FloatSeq layerKeys = new arc.struct.FloatSeq();
    private int[] layerStart = new int[0], layerOf = new int[0];
    private Shot[] sortedShots = new Shot[0];

    /**
     * The same order list.sort(shotsByLayer) gives - by z, and in the order laid down where z is the same (that sort
     * keeps it) - by sharing them out among their few layers instead of comparing them: thousands of shots in a dense
     * base lie on a handful of layers, and the sort was the largest part of the pass.
     */
    private void sortByLayer(Seq<Shot> list){
        int n = list.size;
        if(n < 2) return;
        layerKeys.clear();
        if(layerOf.length < n) layerOf = new int[n * 2];
        Object[] items = list.items;
        int last = -1;
        for(int i = 0; i < n; i++){
            float z = ((Shot)items[i]).z;
            int k = last >= 0 && Float.compare(layerKeys.items[last], z) == 0 ? last : -1;
            for(int j = 0; k < 0 && j < layerKeys.size; j++) if(Float.compare(layerKeys.items[j], z) == 0) k = j;
            if(k < 0){
                if(layerKeys.size >= 64 || Core.settings.getBool("mshaders-test-oldsort", false)){
                    list.sort(shotsByLayer);
                    return;
                }
                k = layerKeys.size;
                layerKeys.add(z);
            }
            layerOf[i] = k;
            last = k;
        }
        int m = layerKeys.size;
        if(layerStart.length < m + 1) layerStart = new int[m * 2 + 1];
        // the layers in order of z (a few: sorted by hand), then where each begins
        int[] rank = new int[m];
        for(int a = 0; a < m; a++){
            int below = 0;
            for(int b = 0; b < m; b++) if(Float.compare(layerKeys.items[b], layerKeys.items[a]) < 0) below++;
            rank[a] = below;
        }
        java.util.Arrays.fill(layerStart, 0, m + 1, 0);
        for(int i = 0; i < n; i++) layerStart[rank[layerOf[i]] + 1]++;
        for(int r = 0; r < m; r++) layerStart[r + 1] += layerStart[r];
        if(sortedShots.length < n) sortedShots = new Shot[n * 2];
        for(int i = 0; i < n; i++) sortedShots[layerStart[rank[layerOf[i]]]++] = (Shot)items[i];
        System.arraycopy(sortedShots, 0, items, 0, n);
        java.util.Arrays.fill(sortedShots, 0, n, null);
    }

    private void recycle(Seq<Shot> list){
        for(int i = 0; i < list.size; i++) list.get(i).map = list.get(i).sprite = null;
        spare.addAll(list);
        list.clear();
    }

    /**
     * The things that lie on top of the blocks just drawn: the items on those conveyors, each drawn where and as large
     * as the game draws it (Conveyor.ConveyorBuild.draw). To be called with the batch shader that writes them as lumps
     * of their own height (mshaders-items.frag), so the belt under an item does not show through it.
     * @return how many items were drawn
     */
    public int drawCovers(){
        over.clear();
        int drawn = 0;
        Draw.color();
        for(Conveyor.ConveyorBuild belt : carrying){
            Tmp.v1.trns(belt.rotation * 90, Vars.tilesize, 0);
            float alongX = Tmp.v1.x, alongY = Tmp.v1.y;
            for(int i = 0; i < belt.len; i++){
                if(belt.ids[i] == null) continue;
                Tmp.v2.trns(belt.rotation * 90, -Vars.tilesize / 2f, belt.xs[i] * Vars.tilesize / 2f);
                float ix = belt.x + alongX * belt.ys[i] + Tmp.v2.x, iy = belt.y + alongY * belt.ys[i] + Tmp.v2.y;
                Draw.rect(belt.ids[i].fullIcon, ix, iy, Vars.itemSize, Vars.itemSize);
                // An item that has just come out of a machine, or is about to go into one, lies half under it: the game
                // draws that building over the item. Remember the building, so the item is taken off it again.
                for(int corner = 0; corner < 4; corner++){
                    Building at = Vars.world.buildWorld(ix + (corner % 2 == 0 ? -1 : 1) * Vars.itemSize / 2f, iy + (corner < 2 ? -1 : 1) * Vars.itemSize / 2f);
                    // conveyors of every kind are drawn below the items; everything else is drawn above them
                    if(at != null && !(at.block instanceof Conveyor) && !(at.block instanceof StackConveyor) && !over.contains(at, true)) over.add(at);
                }
                drawn++;
            }
        }
        carrying.clear();
        return drawn;
    }

    /**
     * Wipes the picture where the buildings stand that an item reaches under: the place each of them covers, as a plain
     * square. To be called with a blend mode that writes nothing (the picture becomes empty there), after drawCovers.
     * @return how many buildings were wiped
     */
    public int eraseOver(){
        Draw.color();
        for(Building build : over){
            float side = build.block.size * Vars.tilesize;
            Fill.rect(build.x, build.y, side, side);
        }
        return over.size;
    }

    /** Draws the maps of those buildings again - the ones that have any - now on top of the items, as the game draws them. */
    public void redrawOver(){
        for(Building build : over) capture(build, false);
        lay(shots);
        recycle(shots);
        over.clear();
        Draw.color();
    }

    /** How many sprites with a map the buildings drawn by {@link #draw} in this frame laid down on the turret layer. */
    public int headCount(){
        return headShots.size;
    }

    /**
     * The maps of what the buildings drawn by {@link #draw} in this frame laid down on the turret layer - the heads of
     * turrets and mass drivers and their parts, each where the game drew it. The list is kept, so this can be called
     * more than once a frame.
     * @return how many sprites were drawn
     */
    public int drawHeads(){
        lay(headShots);
        Draw.color();
        return headShots.size;
    }

    /** Start of a frame's site pieces (Assembly.draw, queue time): what was noted and never laid (no shape pass ran) goes back. */
    void beginPieces(){
        // (Assembly, FactoryAssembly and ReconAssembly all note pieces in the same frame: only the first one clears)
        long frame = Core.graphics.getFrameId();
        if(frame == piecesFrame) return;
        piecesFrame = frame;
        recycle(pieces);
        armLines.clear();
    }

    private long piecesFrame = -1;
    private final ObjectSet<String> toldParts = new ObjectSet<>();

    /** The robot arms over construction sites (FactoryAssembly.arm): x1, y1, x2, y2, width per stroke. Wiped out of the
     * picture of the surfaces after the pieces' maps are laid, so the unit's map under an arm does not shade the arm
     * (the maker: "the normal map seems to be drawn over the robot arms"). */
    private final FloatSeq armLines = new FloatSeq();

    void armStroke(float x1, float y1, float x2, float y2, float width){
        // (no shading pass to use them up - normal maps off: never more than a frame's worth)
        if(armLines.size > 5 * 1024) armLines.clear();
        armLines.add(x1, y1, x2, y2);
        armLines.add(width);
    }

    /** Lays the maps of what is drawn over the arms again (after eraseArms), and lets them go; call every frame. */
    public void layOverArms(boolean wiped){
        // (test: mshaders-test-nooverarms - leave them wiped, as before)
        if(wiped && overArms.size > 0 && !Core.settings.getBool("mshaders-test-nooverarms", false)){
            lay(overArms);
            Draw.color();
        }
        recycle(overArms);
    }

    private Shot coverShot(){
        long frame = Core.graphics.getFrameId();
        if(coverFrame != frame){
            recycle(unitCovers);
            coverFrame = frame;
        }
        if(unitCovers.size > 4096) return null;
        Shot s = spare.isEmpty() ? new Shot() : spare.pop();
        unitCovers.add(s);
        return s;
    }

    /** The unit a factory or reconstructor is making now, or null. */
    static UnitType madeBy(Building b){
        if(b instanceof UnitFactory.UnitFactoryBuild fb){
            var plans = ((UnitFactory)fb.block).plans;
            return fb.currentPlan >= 0 && fb.currentPlan < plans.size ? plans.get(fb.currentPlan).unit : null;
        }
        if(b instanceof Reconstructor.ReconstructorBuild rb && rb.payload != null && rb.payload.unit != null) return rb.upgrade(rb.payload.unit.type);
        return null;
    }

    /** caught(): the game's blueprint of the unit a factory is making (Drawf.construct, at Layer.blockOver), noted as a cover. */
    private void coverMade(TextureAtlas.AtlasRegion region, float x, float y, float originX, float originY, float width, float height, float rotation, float z, Blending blend){
        if(catchingBuild == null || (blend != null && blend != Blending.normal) || Math.abs(z - Layer.blockOver) > 0.02f) return;
        UnitType made = madeBy(catchingBuild);
        if(made == null || !(region == made.fullIcon || (made.fullIcon instanceof TextureAtlas.AtlasRegion full && region.name.equals(full.name)))) return;
        Shot s = coverShot();
        if(s == null) return;
        s.map = region;
        s.x = x;
        s.y = y;
        s.originX = originX;
        s.originY = originY;
        s.width = width;
        s.height = height;
        s.degrees = rotation;
        s.z = z;
        s.shine = 0f;
    }

    /** The part [a0,a1] x [b0,b1] of a unit's sprite drawn as unitPiece() takes it (FactoryAssembly, ReconAssembly), noted as a cover. */
    void coverPart(TextureRegion sprite, float a0, float b0, float a1, float b1, float cx, float cy, float w, float h, float rot){
        if(sprite == null || sprite.texture == null) return;
        if((Float.floatToRawIntBits(Draw.getColorPacked()) >>> 24 & 0xff) < 128 || Draw.getBlend() != Blending.normal) return;
        Shot s = coverShot();
        if(s == null) return;
        float du = sprite.u2 - sprite.u, dv = sprite.v2 - sprite.v;
        s.cut.texture = sprite.texture;
        s.cut.u = sprite.u + du * a0;
        s.cut.u2 = sprite.u + du * a1;
        s.cut.v = sprite.v2 - dv * b1;
        s.cut.v2 = sprite.v2 - dv * b0;
        s.map = s.cut;
        s.x = cx - w / 2f;
        s.y = cy - h / 2f;
        s.originX = w / 2f;
        s.originY = h / 2f;
        s.width = w;
        s.height = h;
        s.degrees = rot;
        s.z = Draw.z();
        s.shine = 0f;
    }

    /** Wipes the building's map in the shape of the units being made (to be called with a blend that takes away as much
     * as the sprite covers, and the plain shader). */
    public int eraseUnits(){
        int n = coverFrame == Core.graphics.getFrameId() && !Core.settings.getBool("mshaders-test-nounitcover", false) ? unitCovers.size : 0;
        if(n > 0){
            Draw.color();
            for(int i = 0; i < n; i++){
                Shot s = unitCovers.get(i);
                Draw.rect(s.map, s.x + s.width / 2f, s.y + s.height / 2f, s.width, s.height, s.originX, s.originY, s.degrees);
            }
        }
        recycle(unitCovers);
        return n;
    }

    /** Wipes the arms' strokes (to be called with a blend that clears what it covers). */
    public int eraseArms(){
        int n = armLines.size / 5;
        if(n == 0) return 0;
        Draw.color();
        float[] a = armLines.items;
        for(int i = 0; i < n; i++){
            float x1 = a[i * 5], y1 = a[i * 5 + 1], x2 = a[i * 5 + 2], y2 = a[i * 5 + 3], w = a[i * 5 + 4];
            Lines.stroke(w);
            Lines.line(x1, y1, x2, y2);
            Fill.circle(x1, y1, w / 2f);
            Fill.circle(x2, y2, w / 2f);
        }
        armLines.clear();
        return n;
    }

    public int pieceCount(){
        return pieces.size;
    }

    private TextureRegion mapOf(Block owner, TextureRegion sprite){
        if(!(sprite instanceof TextureAtlas.AtlasRegion named) || named.name == null) return null;
        ObjectMap<String, TextureRegion[]> of = layers.get(owner);
        TextureRegion[] pair = of == null ? null : of.get(named.name);
        if(pair == null) return null;
        return pair[first] != null ? pair[first] : pair[1 - first];
    }

    /**
     * A piece of a construction site (Assembly.drawPart): the part [a0,a1] x [b0,b1] of sprite (fractions of it, a to the
     * right, b up) drawn centred at (cx, cy), w x h, turned rot - noted with the same part of its map. fallback: a sprite
     * of the same size whose map stands in when sprite has none (a turret's -preview: its body).
     */
    void piece(Block owner, TextureRegion sprite, TextureRegion fallback, float a0, float b0, float a1, float b1, float cx, float cy, float w, float h, float rot){
        // see-through (falling in, lifting off) or laid on as light: not the surface (as caught())
        if((Float.floatToRawIntBits(Draw.getColorPacked()) >>> 24 & 0xff) < 128 || Draw.getBlend() != Blending.normal) return;
        TextureRegion map = mapOf(owner, sprite);
        if(map == null && fallback != null && fallback.width == sprite.width && fallback.height == sprite.height) map = mapOf(owner, fallback);
        if(map == null) return;
        Shot s = spare.isEmpty() ? new Shot() : spare.pop();
        float du = map.u2 - map.u, dv = map.v2 - map.v;
        s.cut.texture = map.texture;
        s.cut.u = map.u + du * a0;
        s.cut.u2 = map.u + du * a1;
        // (v is the image's top, as in Assembly.drawPart)
        s.cut.v = map.v2 - dv * b1;
        s.cut.v2 = map.v2 - dv * b0;
        s.map = s.cut;
        s.x = cx - w / 2f;
        s.y = cy - h / 2f;
        s.originX = w / 2f;
        s.originY = h / 2f;
        s.width = w;
        s.height = h;
        s.degrees = rot;
        s.z = Draw.z();
        s.shine = Gloss.of(owner);
        pieces.add(s);
    }

    /**
     * A part of a unit being put together (FactoryAssembly, ReconAssembly): the part [a0,a1] x [b0,b1] of sprite (fractions,
     * a to the right, b up) drawn centred at (cx, cy), w x h (negative: mirrored), turned rot - noted with the same part
     * of its unit's map, if it has one, as a site's piece.
     */
    void unitPiece(TextureRegion sprite, float a0, float b0, float a1, float b1, float cx, float cy, float w, float h, float rot){
        coverPart(sprite, a0, b0, a1, b1, cx, cy, w, h, rot);
        if(!(sprite instanceof TextureAtlas.AtlasRegion named) || named.name == null) return;
        TextureRegion[] pair = unitNamed.get(named.name);
        // test profile only: which unit parts being put together have a map, once each, to the log
        if(Core.settings.getBool("mshaders-test-surflog", false) && toldParts.add(named.name)) Log.info("unit part @: map @ (unit maps @, art @, looks @)", named.name, pair != null, unitNamed.size, ArtSwitch.on, looks.size);
        if(pair == null) return;
        if((Float.floatToRawIntBits(Draw.getColorPacked()) >>> 24 & 0xff) < 128 || Draw.getBlend() != Blending.normal) return;
        TextureRegion map = pair[first] != null ? pair[first] : pair[1 - first];
        if(map == null) return;
        Shot s = spare.isEmpty() ? new Shot() : spare.pop();
        float du = map.u2 - map.u, dv = map.v2 - map.v;
        s.cut.texture = map.texture;
        s.cut.u = map.u + du * a0;
        s.cut.u2 = map.u + du * a1;
        s.cut.v = map.v2 - dv * b1;
        s.cut.v2 = map.v2 - dv * b0;
        s.map = s.cut;
        s.x = cx - w / 2f;
        s.y = cy - h / 2f;
        s.originX = w / 2f;
        s.originY = h / 2f;
        s.width = w;
        s.height = h;
        s.degrees = rot;
        s.z = Draw.z();
        s.shine = unitShine.get(named.name, 0.3f);
        pieces.add(s);
    }

    /** A turret part of a site (Assembly), drawn once more with the catching brush: its sprites' maps noted as pieces. */
    void catchPart(Block owner, DrawPart part, float x, float y, float rot){
        ObjectMap<String, TextureRegion[]> of = layers.get(owner);
        if(of == null || broken.contains(owner)) return;
        Batch outer = Core.batch;
        float z = Draw.z(), colour = Draw.getColorPacked(), sclX = Draw.xscl, sclY = Draw.yscl;
        Blending blend = Draw.getBlend();
        boolean muted = LightTap.muted;
        catching = of;
        catchHeads = false;
        below = pieces;
        shine = Gloss.of(owner);
        Core.batch = catcher;
        LightTap.muted = true;
        try{
            // (the catcher is a batch of its own: give it the layer, colour and blending the piece is drawn with)
            Draw.z(z);
            Draw.color(colour);
            Draw.blend(blend);
            part.draw(DrawPart.params.set(0f, 0f, 0f, 0f, 0f, 0f, x, y, rot));
        }finally{
            Core.batch = outer;
            below = shots;
            catching = null;
            LightTap.muted = muted;
            Draw.xscl = sclX;
            Draw.yscl = sclY;
        }
    }

    /** The maps of this frame's site pieces, over the rest (they are drawn above it: Layer.blockBuilding + 0.5). */
    public int layPieces(){
        int n = pieces.size;
        if(n > 0){
            lay(pieces);
            Draw.color();
        }
        recycle(pieces);
        return n;
    }


    /** A picture drawn stretched (a negative stretch mirrors it) and turned about a point other than its middle (a mech's legs). */
    private void layer(TextureRegion map, float x, float y, float sclX, float sclY, float originX, float originY, float degrees){
        if(map == null) return;
        Draw.color(Mathf.cosDeg(degrees) * 0.5f + 0.5f, Mathf.sinDeg(degrees) * 0.5f + 0.5f, (sclX < 0f ? 0.25f : 0f) + (sclY < 0f ? 0.5f : 0f), shine);
        float w = map.width / 4f * sclX, h = map.height / 4f * sclY;
        Draw.rect(map, x, y, w, h, w / 2f + originX, h / 2f + originY, degrees);
    }

    private void layer(TextureRegion map, float x, float y, boolean flipX, boolean flipY, float degrees){
        if(map == null) return;
        // The angle rides along as a colour: red = cosine, green = sine (0..1); blue says which way the sprite is
        // mirrored (0, 1/4 = left-right, 1/2 = up-down, 3/4 = both); alpha = how glossy the block is. Read back in
        // mshaders-normals.frag.
        Draw.color(Mathf.cosDeg(degrees) * 0.5f + 0.5f, Mathf.sinDeg(degrees) * 0.5f + 0.5f, (flipX ? 0.25f : 0f) + (flipY ? 0.5f : 0f), shine);
        // sprites have 4 pixels per world unit
        Draw.rect(map, x, y, map.width / 4f * (flipX ? -1f : 1f), map.height / 4f * (flipY ? -1f : 1f), degrees);
    }
}
