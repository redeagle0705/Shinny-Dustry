package mshaders;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.struct.FloatSeq;
import arc.struct.IntMap;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.graphics.*;

/**
 * Everything that needs the finished world image: colour pass, water reflections, lights blocked by blocks, metal glint.
 * Built like the game's Pixelator (graphics/Pixelator.java): the world is drawn into a frame buffer, opened on Trigger.preDraw
 * (first line of Renderer.draw) and closed on Trigger.postDraw (last line), then drawn to the screen through one shader.
 * The UI is drawn later and is not touched. If no effect that needs the buffer is on, the buffer is not opened at all.
 *
 * Buffers:
 *  scene    the world of this frame (screen size)
 *  (the picture of the ground alone, taken after the block shadows, is no longer needed: the mirror pass goes by tiles)
 *  before   copy of scene taken right before the bullet and effect layers
 *  after    copy of scene taken right after them
 *  glow     what those layers added: after - before, i.e. shots, beams, explosions and their bloom
 *  objects  the mirror picture: buildings (from before, on the tiles a solid building stands on) flipped at their lower edge and
 *           one tile long, plus the units as flipped sprites. The water and ice shaders of the NEXT frame lay objects
 *           over their surface and smear glow into streaks.
 *  light    light from the recorded light sources, cut off by the block mask (quarter size)
 *  aim      the direction most of that light comes from, for the glint (quarter size)
 */
public class Scene{
    /**
     * The most lights the shaders have room for (the size of their arrays, MAX_LIGHTS). How many are really used is the
     * player's "light limit" setting, see {@link #lightLimit}: if more lights are in view than that, the strongest stay.
     */
    public static final int maxLights = 256;
    /** How high the light of a unit in full flight hangs at 100% of the setting, in world units: three tiles. */
    public static final float airLevel = 24f;
    /** How high the shots of turrets and of units on the ground fly at 100% of that setting, in world units: two tiles - above every wall (the large ones count as a tile and a quarter). */
    public static final float shotLevel = 16f;
    /** What the shaders were compiled with: maxLights, or 64 if the graphics card refused arrays that long. */
    private int shaderLights = 64;

    /**
     * How large the pictures of light are, along one side of a screen that is "full" pixels there: a quarter of it at
     * 100% of the "light picture size" setting (as it always was), down to a sixteenth at 25%.
     * The light pass walks, for every pixel and every light in reach, the tiles between the two - by far the most work
     * per pixel of any step, and on a phone the slowest step of the frame although its picture is this small. Half the
     * size is a quarter of the pixels. The picture is smoothed and stretched over the screen afterwards, so a smaller
     * one shows as softer edges of light and shade, not as blocks.
     */
    private static int lightSize(int full){
        float share = Math.min(Math.max(ShaderMod.percent(ShaderMod.lightsDetail, 100), 0.25f), 1f);
        return Math.max((int)(full / 4 * share), 2);
    }

    /** The light limit: the most lights one square of a pass takes (blitByLights; on a phone also the most a frame takes, frameLights) - the setting, within what the shaders can take. */
    private int lightLimit(){
        // the scene behind the menu stands still: as many as the shaders take ("in the menu all is paused - more lights
        // than the most: with so many blocks they blink")
        if(MenuWorld.showing()) return shaderLights;
        return Math.max(8, Math.min(Core.settings.getInt(ShaderMod.lightsMax, 64), shaderLights));
    }

    private FrameBuffer scene, objects, light, aim, before, after, glow;
    private Shader composite, objectShader, lightShader, glowShader;
    /** The light shader built to write two pictures in one walk (mode 4, lightAndAim); null where that is not to be had. */
    private Shader lightMrtShader;
    /** Which output of lightMrtShader the GL put where: the light's and the aim's (0 or 1 each). */
    private int mrtLightAt, mrtAimAt;
    /** The raw picture of lightAndAim: two of them, the light's (first) and the aim's (second). */
    private FrameBuffer mrtRaw;
    private final java.nio.IntBuffer mrtBuffers = java.nio.ByteBuffer.allocateDirect(8).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
    private long beforeFrame = -10, glowFrame = -10, aimFrame = -10, lightFrame = -10;
    private boolean shapeAimed, shapeLit;
    private LightTap tap;
    private boolean capturing, wantObjects, wantLight, wantGlint, wantShape, lightReady, nightLampReady, aimReady, glintReady, shapeReady;
    /** Motion blur (MotionBlur): wanted this frame; and the world picture the last step draws (smeared, or the scene's). */
    private boolean wantMotion;
    private final MotionBlur motion = new MotionBlur();
    private Texture shownWorld;
    /** Normal maps for blocks and where on the map each applies. */
    private final Surfaces surfaces = new Surfaces();

    /** The game's block shadow mask (one texel per tile), picked up while the game draws it; null if not seen this frame. */
    private Texture mask;
    /** Camera rectangle (x, y of the lower left corner, width, height) the objects buffer was made with, and the frame it is from. */
    private final float[] objectsCam = new float[4];
    private long objectsFrame = -10;

    private float[] lightData = new float[maxLights * 4], lightColors = new float[maxLights * 4];
    /** Per light of the list: how far the group it stands for is spread, tiles (LightClusters; 0 for a light that is itself) - packed four to a vec4 for u_spread. */
    private float[] lightSpread = new float[maxLights];
    private final LightClusters clusters = new LightClusters();
    private boolean clustered;
    private int lightCount, lightMode;
    /**
     * The two passes that go through the list of lights (the light stopped by blocks, the shading of normal-mapped
     * surfaces) are drawn square by square: the picture cut into squaresX x squaresY, each drawn with only the lights
     * that can reach it (blitByLights). The lights of the square being drawn, and how many; "squared" while one is.
     */
    private static final int squaresX = 6, squaresY = 4;
    private final float[] squareData = new float[maxLights * 4], squareColors = new float[maxLights * 4], squareSpread = new float[maxLights];
    private int squareCount, squareIndex;
    private boolean squared;
    /** For the developer option "time of each step": the squares drawn this frame and the lights they were given, all told. */
    private int squaresDrawn, squareLights, squaresSplit, squaresFull, squareMost;
    /**
     * Squares still to draw in blitByLights: x0, y0, x1, y1, how often split, and the lights it looks at - where its
     * list begins in reachPool and how long it is (from -1: the whole list of the frame).
     */
    private static final int squareInts = 7;
    private int[] squareStack = new int[squareInts * 64];
    /** How often a square full of lights is cut into four, at most (24 squares x 4^4: a 6144th of the picture). */
    private static final int maxSplits = 4;
    /** The lights that reached a square that was then cut up (indices into the frame's list), for its quarters. */
    private int[] reachPool = new int[1024];
    private int reachUsed;
    /** Where the lights stand that got no place in a square still too full (blitByLights), this frame and the last. */
    private arc.struct.IntSet cutLast = new arc.struct.IntSet(), cutThis = new arc.struct.IntSet();
    /** Where each light of the frame's list stands (placeOf), by its place in the list. */
    private int[] slotPlace = new int[0];
    /** How many of the frame's list are the base's lights: they come first, the shots' after (pickLights). */
    private int baseInList;
    /** How many of the frame's recorded lights are plain glow (LightTap.addPlain), for the time-of-each-step table. */
    private int plainRecorded;

    private int pushSquare(int todo, int x0, int y0, int x1, int y1, int depth, int from, int many){
        if(squareStack.length < (todo + 1) * squareInts) squareStack = java.util.Arrays.copyOf(squareStack, squareStack.length * 2);
        int o = todo * squareInts;
        squareStack[o] = x0;
        squareStack[o + 1] = y0;
        squareStack[o + 2] = x1;
        squareStack[o + 3] = y1;
        squareStack[o + 4] = depth;
        squareStack[o + 5] = from;
        squareStack[o + 6] = many;
        return todo + 1;
    }
    private float[] scores = new float[0];
    private boolean[] chosen = new boolean[0];
    private FrameBuffer gameLight, raw, near;
    /**
     * Dark maps, for the units in the air (liftAir): their shapes (screen size), the lights with nothing in their way
     * (quarter size), and the light picture with those two worked in (screen size). "lit" is the picture the frame is
     * lit with: gameLight, or airLit while a unit is in the air.
     */
    private FrameBuffer air, open, airLit, lit;
    private Shader airShader;
    /** True while the light shader makes the picture of the lights with nothing in their way. */
    private boolean lightOpen;
    private int airCount;
    private final Cons<Unit> airUnit = this::airUnit, coverUnit = this::coverUnit;
    /** How many units unitCover would draw this frame: all of them, and those in the air. */
    private int unitsSeen, airSeen;
    private final Cons<Unit> seeUnit = unit -> {
        TextureRegion icon = unit.type.fullIcon;
        if(icon == null || !icon.found() || !unit.isValid() || unit.inFogTo(Vars.player.team())) return;
        unitsSeen++;
        if(unit.elevation > 0.5f) airSeen++;
    };
    private final Runnable unitCover = Clock.timed("cover", this::unitCover);
    /** The frame the picture of the units in the air is of, and the frame the units were last laid over the picture of the mapped surfaces. */
    private long airFrame = -10, coverFrame = -10;
    /** What airShader works on: the light picture it starts from, and whether that is the plain sum of lights of a bright map (else colour and amount, dark maps). */
    private FrameBuffer airBase;
    private boolean airPlain;
    /** Bright maps: the light picture the frame is lit with - "light", or airLit while a unit is in the air. */
    private FrameBuffer lightmapNow;
    private Shader blurShader, deepShader, tintShader, shapeShader, normalShader, itemShader;
    /** The normals of the normal-mapped buildings in view, as drawn this frame (screen size), and the frame it is from. */
    private FrameBuffer normals;
    /** The same for the heads of those buildings (mass drivers, turrets), which the game draws later than the buildings; and the picture the shading shader reads right now. */
    private FrameBuffer headNormals, shapeFrom;
    private long normalsFrame = -10;
    /** Multiplies what is on screen: result = screen * 2 * shader output (so 0.5 leaves it as it is). Alpha is kept. */
    private static final Blending tintBlend = new Blending(Gl.dstColor, Gl.srcColor, Gl.zero, Gl.one);
    private TextureRegion circleRegion;
    private boolean takeover, gameLit;
    /** The round glow a light of the ground is painted with on bright maps (paintGround). */
    private TextureRegion groundRegion, plainRegion, beamMiddle, beamEnd;
    /** How many lights paintPlain painted last (for the test log). */
    private int plainPainted;
    /** How much stronger than reported the glow of the ground is painted on bright maps. */
    private static final float groundGain = 2.2f;
    /**
     * What 100% of the "glowing ground" setting stands for on bright maps, as a number of times stronger than plain
     * groundGain. A glow k times stronger is painted with k times the opacity (up to 1, all the picture holds) and
     * sqrt(k) times the radius, like the lights of moving things (LightTap.moving); the normal-mapped blocks get k
     * times its weight.
     */
    private static final float groundBoost = 1.5f;

    /**
     * A channel of the colour of a ground light, made deeper: the weaker channels of the colour are pushed down (each
     * squared against the strongest one), the strongest stays. The orange of slag (1, 0.65, 0) becomes (1, 0.42, 0).
     * As reported, its glow on grey rock came out a yellowish olive rather than orange: where the picture brightens
     * the rock, red and green end up close together.
     * @param top the strongest channel of that colour
     */
    static float deep(float channel, float top){
        return top <= 0f ? 0f : channel * channel / top;
    }

    /** The "glowing ground" setting: 1 = 100%, 0 = off. */
    private static float groundLevel(){
        return Math.max(ShaderMod.percent(ShaderMod.lightsGround, 100), 0f);
    }
    /** Where the glow of the ground comes from, for the normal-mapped blocks. */
    private final GlowField glowField = new GlowField();
    /** What of the units stands in the way of light this frame (bodies, feet, legs, each with its height). */
    private final UnitShades unitShades = new UnitShades();
    private final Runnable unitPass = Clock.timed("units", this::unitPass);
    private boolean wantUnits;
    /** What stops light (solid blocks only), and the texture the light shader reads this frame. */
    private final Occluders occluders = new Occluders();
    private Texture lightMask;
    private boolean lightMaskOwn;
    /** The same picture of solid blocks, as the mirror pass of this frame uses it: only what stands up is mirrored. */
    private Texture mirrorSolid;
    /** Sprites onto a picture that holds colour already multiplied by its cover: colour blends as usual, cover adds up. */
    private static final Blending mirrorBlend = new Blending(Gl.srcAlpha, Gl.oneMinusSrcAlpha, Gl.one, Gl.oneMinusSrcAlpha);
    /** For pictures that hold colour already multiplied by its cover: what is drawn replaces what is there by its cover. */
    private static final Blending coverBlend = new Blending(Gl.one, Gl.oneMinusSrcAlpha);
    /** A sprite drawn with it empties the target where the sprite is, by as much as the sprite covers. */
    private static final Blending cutBlend = new Blending(Gl.zero, Gl.oneMinusSrcAlpha);
    /** For Surfaces.drawUnits: the batch set up to cut the shape of a game sprite out of the picture, and back to laying maps on it. */
    private final Runnable cutState = () -> {
        Draw.shader();
        Draw.blend(cutBlend);
    }, layState = () -> {
        Draw.shader(normalShader);
        Draw.blend(coverBlend);
    };
    /** Writes nothing at all: what is drawn with it leaves an empty place in the target. */
    private static final Blending eraseBlend = new Blending(Gl.zero, Gl.zero);
    /** Takes away as much of what is there as the sprite drawn covers (Surfaces.eraseUnits). */
    private static final Blending shapeEraseBlend = new Blending(Gl.zero, Gl.oneMinusSrcAlpha);
    /** Adds what is drawn, as it is (the colour already multiplied by its strength): the lights painted plain (paintPlain). */
    private static final Blending addBlend = new Blending(Gl.one, Gl.one, Gl.zero, Gl.one);
    private final Cons<Unit> unitMirror = this::mirrorUnit;

    private static final boolean report = System.getProperty("mstest.out") != null;

    private final Runnable shapePass = Clock.timed("shape", this::shapePass), headPass = Clock.timed("heads", this::headPass);
    /** The shading passes for the units, one per layer units with a map are on (keyed by that layer in tenths). */
    private final IntMap<Runnable> unitShapePasses = new IntMap<>();
    /** The frame the lights for the shading were last picked in (prepareShape). */
    private long shapePrepared = -10;
    private final Runnable grabMask = this::grabMask, buildObjects = Clock.timed("mirror", this::buildObjects),
        snapshotBefore = Clock.timed("copy", this::snapshotBefore), buildGlow = Clock.timed("copy", this::buildGlow);

    public boolean ready(){
        return composite != null;
    }

    public boolean lightsReady(){
        return tap != null;
    }

    /**
     * How much light the lamps and other light sources give at each point of the screen this frame (quarter size,
     * already cut off by blocks): the same picture the bright-map lighting adds at the end of the frame, made early
     * for whoever needs it while the frame is still being drawn. The sun shadows use it: where a lamp shines, the
     * sun is no longer the only light, so its shadow is fainter there.
     * Every light of the frame is already known here: lights are reported while the frame is queued, and this is
     * called when the queue is played back.
     * @return null when the lights are not being listened to this frame
     */
    public Texture lampLight(){
        if(!capturing || !wantLight || tap == null) return null;
        long frame = Core.graphics.getFrameId();
        if(lightFrame != frame){
            pickLightMask();
            if(lightMask == null) return null;
            pickLights();
            Draw.flush();
            Blending.disabled.apply();
            lightsInFrame = true;
            try{
                int lw = lightSize(scene.getWidth()), lh = lightSize(scene.getHeight());
                // the glint's light direction comes out of the same walk (made later in the frame otherwise: prepareShape, end)
                if((wantGlint || wantShape) && aimFrame != frame && lightAndAim(lw, lh)) aimFrame = frame;
                else lightPass(light, lw, lh, 0);
            }finally{
                lightsInFrame = false;
            }
            paintPlain(light, true);
            paintGround(light, true);
            // back to what the frame expects (see copyScene)
            Blending.normal.apply();
            lightFrame = frame;
        }
        return light.getTexture();
    }

    /** The picture of solid blocks, buildings and block heights (Occluders.java), one texel per tile; null without a loaded map. */
    public Texture heights(){
        return ready() ? occluders.texture() : null;
    }

    /** The floor of each tile, its map colour (Occluders.floors), one texel per tile; null without a loaded map. */
    public Texture floors(){
        return ready() ? occluders.floors() : null;
    }

    /** Which blocks are not drawn as full squares, and where their outline is kept (Occluders.java), one texel per tile; null without a loaded map. */
    public Texture shapes(){
        return ready() ? occluders.shapes() : null;
    }

    /** The outlines of those blocks (Silhouettes.java); null while there are none. */
    public Texture outlines(){
        return ready() ? occluders.outlines() : null;
    }

    /** @return the objects buffer of the previous frame for the water shader, or null if there is none */
    public Texture reflection(){
        return objects != null && Core.graphics.getFrameId() - objectsFrame <= 1 ? objects.getTexture() : null;
    }

    /** @return what the bullet and effect layers added in that same frame, or null */
    public Texture reflectionGlow(){
        return reflection() != null && glowFrame == objectsFrame ? glow.getTexture() : null;
    }

    /**
     * For the water and ice shaders: binds the previous frame's pictures to texture units 2 and 3 and sets the uniforms of
     * mshaders-reflect.glsl. Call before SurfaceShader.apply(), which leaves unit 0 active again.
     * @return false if there is nothing to reflect this frame
     */
    public boolean bindReflection(Shader shader){
        return bindReflection(shader, 2, 3);
    }

    /** The same, on the texture units given (the ground's shader has 2 and 3 in use); leaves the last of them active. */
    public boolean bindReflection(Shader shader, int mirrorUnit, int glowUnit){
        Texture mirror = reflection();
        if(mirror == null || !shader.hasUniform("u_objects")) return false;
        Texture glowing = reflectionGlow();
        if(glowing != null) glowing.bind(glowUnit);
        set(shader, "u_glow", glowUnit);
        set(shader, "u_glowing", glowing != null ? 1f : 0f);
        mirror.bind(mirrorUnit);
        set(shader, "u_objects", mirrorUnit);
        if(shader.hasUniform("u_objcam")) shader.setUniformf("u_objcam", objectsCam[0], objectsCam[1], objectsCam[2], objectsCam[3]);
        if(shader.hasUniform("u_mirrorDir")) shader.setUniformf("u_mirrorDir", ShaderMod.sunX(), ShaderMod.sunY());
        return true;
    }

    public float[] reflectionCamera(){
        return objectsCam;
    }

    public void init(){
        try{
            String vert = Vars.tree.get("shaders/screenspace.vert").readString();
            // The two shaders that go through the list of lights get arrays for maxLights of them - if the graphics card
            // compiles that (each light is two uniform vectors, and cards differ in how many they allow); else for 64.
            String lightSource = Vars.tree.get("shaders/mshaders-light.frag").readString(), shapeSource = Vars.tree.get("shaders/mshaders-shape.frag").readString();
            try{
                String room = "#define MAX_LIGHTS " + maxLights + "\n";
                new Shader(vert, room + lightSource).dispose();
                new Shader(vert, room + shapeSource).dispose();
                shaderLights = maxLights;
            }catch(Throwable t){
                shaderLights = 64;
                Log.warn("[mshaders] room for @ lights refused by the graphics card, staying at 64: @", maxLights, t.getMessage());
            }
            String lightsDefine = "#define MAX_LIGHTS " + shaderLights + "\n";
            composite = new Shader(vert, (ownGlowUsable() ? "#define ADDED\n" : "") + (wavesUsable() ? "#define WAVES\n" : "") + Vars.tree.get("shaders/mshaders-post.frag").readString()){
                @Override
                public void apply(){
                    applyComposite(this);
                }
            };
            try{
                motion.init(vert);
            }catch(Throwable t){
                Log.err("[mshaders] motion blur unavailable", t);
            }
            objectShader = new Shader(vert, Vars.tree.get("shaders/mshaders-objects.frag").readString()){
                @Override
                public void apply(){
                    mirrorSolid.bind(2);
                    scene.getTexture().bind(0);
                    set(this, "u_solid", 2);
                    if(hasUniform("u_sunDir")) setUniformf("u_sunDir", ShaderMod.sunX(), ShaderMod.sunY());
                    if(hasUniform("u_px")) setUniformf("u_px", Core.camera.width / Math.max(Core.graphics.getWidth(), 1));
                    setCamera(this);
                    if(hasUniform("u_tiles")) setUniformf("u_tiles", Vars.world.width(), Vars.world.height());
                }
            };
            glowShader = new Shader(vert, Vars.tree.get("shaders/mshaders-glow.frag").readString()){
                @Override
                public void apply(){
                    before.getTexture().bind(1);
                    // the game's bloom buffer: the shots and effects of this frame alone (mshaders-glow.frag, alpha)
                    var bloom = Vars.renderer.bloom;
                    boolean shots = bloom != null && bloom.buffer() != null && !Core.settings.getBool("mshaders-test-nocover", false);
                    if(shots) bloom.buffer().getTexture().bind(2);
                    after.getTexture().bind(0);
                    set(this, "u_before", 1);
                    set(this, "u_shots", 2);
                    set(this, "u_hasShots", shots ? 1f : 0f);
                }
            };
            deepShader = new Shader(vert, Vars.tree.get("shaders/mshaders-deep.frag").readString()){
                @Override
                public void apply(){
                    lit.getTexture().bind(1);
                    near.getTexture().bind(0);
                    set(this, "u_lit", 1);
                    set(this, "u_deep", ShaderMod.percent(ShaderMod.darkDepth, 50));
                }
            };
            shapeShader = new Shader(vert, lightsDefine + shapeSource){
                @Override
                public void apply(){
                    // one square after another (blitByLights): everything but the lights is set already
                    if(squared && squareIndex > 0){
                        sendLights(this, squareCount);
                        return;
                    }
                    // the glow of the ground: how strong, what colour and from where at every tile (GlowField)
                    glowField.bind(this, 3, 4);
                    set(this, "u_glowGain", groundLevel() * groundBoost);
                    aim.getTexture().bind(2);
                    shapeFrom.getTexture().bind(0);
                    set(this, "u_aim", 2);
                    set(this, "u_aimed", shapeAimed ? 1f : 0f);
                    set(this, "u_opened", shapeAimed && !Core.settings.getBool("mshaders-test-noopened", false) ? 1f : 0f);
                    set(this, "u_shape", ShaderMod.percent(ShaderMod.normalsStrength, 100));
                    set(this, "u_metal", Math.max(ShaderMod.percent(ShaderMod.normalsMetal, 100), 0f));
                    // units are not lit by the glow they carry themselves, unless the player wants that
                    set(this, "u_own", shapingUnits && !Core.settings.getBool(ShaderMod.normalsOwnLight, false) ? 1f : 0f);
                    // ... and neither is a core by the light in its middle (the same setting)
                    set(this, "u_coreOwn", !shapingUnits && !Core.settings.getBool(ShaderMod.normalsOwnLight, false) ? 1f : 0f);
                    // ... and, by a setting of its own, no other building by a light inside it
                    set(this, "u_blockOwn", !shapingUnits && !Core.settings.getBool(ShaderMod.normalsOwnBlock, false) ? 1f : 0f);
                    set(this, "u_glint", wantGlint ? ShaderMod.percent(ShaderMod.glintStrength, 100) * Skies.sunThrough() : 0f);
                    set(this, "u_band", ShaderMod.percent(ShaderMod.glintBand, 100));
                    set(this, "u_bandWave", (float)Core.settings.getInt("mshaders-band-style", 2));
                    set(this, "u_time", Time.globalTime / 60f);
                    // On a dark map the daylight counts for little: what the darkness leaves of it. Lamps then do the lighting.
                    set(this, "u_day", ShaderMod.daylight());
                    // for the height maps: the lean of a pixel is read off the heights one sprite pixel away on the screen
                    if(hasUniform("u_px")) setUniformf("u_px", Core.camera.width / Math.max(Core.graphics.getWidth(), 1));
                    if(hasUniform("u_sunDir")) setUniformf("u_sunDir", ShaderMod.sunX(), ShaderMod.sunY());
                    // every light source of the frame, each with its own place (picked in shapePass just before this)
                    sendLights(this, squared ? squareCount : shapeLit ? Math.min(lightCount, lightLimit()) : 0);
                    setCamera(this);
                    if(hasUniform("u_tiles")) setUniformf("u_tiles", Vars.world.width(), Vars.world.height());
                    // blocks wet with rain (Wetness: the green of the gloss picture); not the units, which only fly over them
                    Texture glossy = !shapingUnits && (Wetness.wet > 0.004f || Wetness.pool > 0.004f) ? occluders.gloss() : null;
                    if(glossy != null) glossy.bind(5);
                    set(this, "u_gloss", 5);
                    set(this, "u_wetOn", glossy != null ? 1f : 0f);
                    set(this, "u_rain", Wetness.raining);
                    // a turret head turns and recoils: puddles and runoff, laid out on the ground, would slide over it
                    set(this, "u_standing", shapeFrom == headNormals ? 0f : 1f);
                    // the sprite batch binds its own picture next, to the active unit
                    Gl.activeTexture(Gl.texture0);
                }
            };
            tintShader = new Shader(vert, Vars.tree.get("shaders/mshaders-tint.frag").readString()){
                @Override
                public void apply(){
                    set(this, "u_color", ShaderMod.percent(ShaderMod.lightsColor, 100));
                    // what the shots and effects of this frame added to the picture: those keep their own colour
                    boolean spared = glowFrame == Core.graphics.getFrameId();
                    if(spared){
                        glow.getTexture().bind(1);
                        lit.getTexture().bind(0);
                    }
                    set(this, "u_added", 1);
                    set(this, "u_spare", spared ? 1f : 0f);
                }
            };
            blurShader = new Shader(vert, Vars.tree.get("shaders/mshaders-blur.frag").readString()){
                @Override
                public void apply(){
                    if(hasUniform("u_texel")) setUniformf("u_texel", 1f / raw.getWidth(), 1f / raw.getHeight());
                    // the raw picture is on pixels that stay put on the ground: how far the screen is past the last whole one
                    if(hasUniform("u_shift")) setUniformf("u_shift", lightShiftX, lightShiftY);
                }
            };
            lightShader = new Shader(vert, lightsDefine + lightSource){
                @Override
                public void apply(){
                    applyLight(this);
                }
            };
            // modes 0 and 1 in one walk, into two pictures at once (lightAndAim) - desktop GL3 only; else they stay two passes
            lightMrtShader = null;
            if(Core.gl30 != null && !Vars.mobile && !Core.settings.getBool("mshaders-test-nomrt", false)){
                try{
                    Shader m = new Shader(vert, lightsDefine + "#define MSH_MRT\n" + lightSource){
                        @Override
                        public void apply(){
                            applyLight(this);
                        }
                    };
                    int program = arc.util.Reflect.get(Shader.class, m, "program");
                    mrtLightAt = Core.gl30.glGetFragDataLocation(program, "fragColor");
                    mrtAimAt = Core.gl30.glGetFragDataLocation(program, "aimColor");
                    if(mrtLightAt < 0 || mrtAimAt < 0 || mrtLightAt > 1 || mrtAimAt > 1 || mrtLightAt == mrtAimAt){
                        Log.warn("[mshaders] light and aim in one pass: outputs at @ and @, staying with two passes", mrtLightAt, mrtAimAt);
                        m.dispose();
                    }else{
                        lightMrtShader = m;
                    }
                }catch(Throwable t){
                    Log.warn("[mshaders] light and aim in one pass refused, staying with two passes: @", t.getMessage());
                }
            }
            scene = keep(new Kept());
            objects = keep(new Kept());
            light = keep(new Kept());
            aim = keep(new Kept());
            before = keep(new Kept());
            glow = keep(new Kept());
            after = keep(new Kept());
            gameLight = keep(new Kept());
            near = keep(new Kept());
            air = keep(new Kept());
            open = keep(new Kept());
            airLit = keep(new Kept());
            lit = gameLight;
            airShader = new Shader(vert, Vars.tree.get("shaders/mshaders-air.frag").readString()){
                @Override
                public void apply(){
                    open.getTexture().bind(2);
                    air.getTexture().bind(1);
                    airBase.getTexture().bind(0);
                    set(this, "u_open", 2);
                    set(this, "u_air", 1);
                    set(this, "u_plain", airPlain ? 1f : 0f);
                }
            };
            normals = keep(new Kept());
            headNormals = keep(new Kept());
            shapeFrom = normals;
            // drawn with the sprite batch, so with the vertex shader the batch uses
            normalShader = new Shader(Vars.tree.get("shaders/default.vert").readString(), Vars.tree.get("shaders/mshaders-normals.frag").readString()){
                @Override
                public void apply(){
                    // one pixel of the maps' texture: the gloss is read from the middle of a pixel (mshaders-normals.frag)
                    // ("mshaders-test-gloss-blend": the old way, read between pixels - for comparing in tests only)
                    boolean blend = Core.settings.getBool("mshaders-test-gloss-blend", false);
                    set(this, "u_texel", blend ? 0f : surfaces.texelX(), blend ? 0f : surfaces.texelY());
                }
            };
            itemShader = new Shader(Vars.tree.get("shaders/default.vert").readString(), Vars.tree.get("shaders/mshaders-items.frag").readString());
            raw = keep(new Kept());
            for(FrameBuffer b : new FrameBuffer[]{objects, light, aim, before, after, glow, gameLight, raw, near, air, open, airLit}){
                b.getTexture().setFilter(TextureFilter.linear, TextureFilter.linear);
            }
            // The round glow for the lights of the ground: full in the middle, fading to nothing at the rim the way the
            // game's own light sprite "circle-shadow" does (the fall-off mshaders-light.frag uses in mode 2). Colour and
            // cover hold the same value, so the largest of several glows can be taken channel by channel (paintGround).
            int size = 128;
            Pixmap round = new Pixmap(size, size);
            for(int x = 0; x < size; x++){
                for(int y = 0; y < size; y++){
                    float far = arc.math.Mathf.clamp((arc.math.Mathf.dst(x + 0.5f, y + 0.5f, size / 2f, size / 2f) / (size / 2f) - 0.2f) / 0.8f);
                    float v = 1f - far * far * (3f - 2f * far);
                    round.set(x, y, Tmp.c1.set(v, v, v, v).rgba());
                }
            }
            Texture glowing = new Texture(round);
            round.dispose();
            glowing.setFilter(TextureFilter.linear, TextureFilter.linear);
            groundRegion = new TextureRegion(glowing);
            // The glow of a light painted plain (paintPlain): (1 - distance / radius)^2, the fall-off mshaders-light.frag
            // gives a light in mode 0, so a light without a place looks like one with a place and nothing in its way.
            Pixmap fade = new Pixmap(size, size);
            for(int x = 0; x < size; x++){
                for(int y = 0; y < size; y++){
                    float v = Math.max(1f - arc.math.Mathf.dst(x + 0.5f, y + 0.5f, size / 2f, size / 2f) / (size / 2f), 0f);
                    v *= v;
                    fade.set(x, y, Tmp.c1.set(v, v, v, 1f).rgba());
                }
            }
            Texture fading = new Texture(fade);
            fade.dispose();
            fading.setFilter(TextureFilter.linear, TextureFilter.linear);
            plainRegion = new TextureRegion(fading);
            // a power line's glow: the middle column of it stretched along the line, and its left half for the ends
            beamMiddle = new TextureRegion(fading, size / 2, 0, 1, size);
            beamEnd = new TextureRegion(fading, 0, 0, size / 2, size);
            unitShades.init();
        }catch(Throwable t){
            composite = null;
            Log.err("[mshaders] screen effects unavailable", t);
            return;
        }
        tap = LightTap.install(this);
        occluders.init();
        surfaces.init();

        // The block pictures (Occluders) are brought up to date - the blocks placed, built or broken since the last
        // frame uploaded - here, before anything is drawn. An upload binds the picture to the active texture unit;
        // done by whichever effect first asked for it in the middle of the frame, it could land on unit 0 in place of
        // the picture that effect was drawing, and for that frame the map of blocks was stretched over the whole
        // screen: red bars and a red wash flashing while building ("the whole screen sparkles when I place").
        Events.run(Trigger.preDraw, () -> {
            if(ShaderMod.inWorld()){
                Gl.activeTexture(Gl.texture0);
                // how wet the blocks are: written into the gloss picture, sent just below
                Wetness.update(occluders);
                // and how far spores settled on them have dulled them (the red of the same picture)
                SnowCover.dull(occluders);
                occluders.texture();
                // The outlines too (Silhouettes): they are worked out again and uploaded whenever the sun moves a step.
                // Done by the first effect to ask in the middle of the frame - the sun shadows, just after binding the
                // lamps' light to unit 2 - the outlines took the lamps' place: for that frame the whole screen read as
                // lit, and the sun shadows were gone. Each step of the turning sun one frame blinked ("it sparkles only
                // while the shadows turn"; it stopped with "light stopped by blocks" off, which brings in the lamps' light).
                // (worked out on the GPU every frame the sun has moved: Silhouettes.update)
                occluders.updateOutlines();
                Gl.activeTexture(Gl.texture0);
            }
        });
        active = this;
        Events.run(Trigger.preDraw, this::begin);
        Events.run(Trigger.draw, this::queue);
        Events.run(Trigger.postDraw, Clock.timed("end", this::end));
    }

    private final Runnable shotShadows = Clock.timed("shots", () -> ShotShadows.draw(tap, this));

    private static boolean on(String key){
        return Core.settings.getBool(key, true);
    }

    /**
     * The "read pictures again" button: normal maps, height maps, gloss maps and replaced sprites, all from their files.
     * @return how many normal maps, height maps, gloss maps and sprites were read (sprites -1 if that failed)
     */
    public int[] reloadPictures(){
        surfaces.reloadNow();
        int[] maps = surfaces.counts();
        return new int[]{maps[0], maps[1], maps[2], Outlines.reloadNow()};
    }

    private void begin(){
        // "gloss by colour only" switched: the maps are read again
        surfaces.sync();
        // pictures drawn while the game is open: read again when they are saved
        if(Core.settings.getBool(ShaderMod.devWatch, false)){
            surfaces.watch();
            Outlines.watch();
        }
        capturing = false;
        mask = null;
        takeover = gameLit = false;
        if(tap != null){
            tap.capture = false;
            tap.takeover = false;
            tap.moving = 1f;
            // how high the units and the shots are: for the lights below, and for the shadows of shots (ShotShadows),
            // which are drawn whatever else is on
            // the glow of a flying unit hangs above the ground: 100% = airLevel world units up in full flight (LightTap.airHeight)
            tap.airHeight = Math.max(ShaderMod.percent(ShaderMod.lightsAir, 100), 0f) * airLevel;
            // the shots of turrets and of units on the ground fly above the walls (LightTap.shotLevel)
            tap.shotLevel = Math.max(ShaderMod.percent(ShaderMod.lightsShots, 100), 0f) * shotLevel;
            tap.data.clear();
            tap.beams.clear();
            tap.ground.clear();
        }
        glowField.clear();
        unitsShaded = 0;
        boolean post = on(ShaderMod.postOn);
        // the mirror pictures are needed by the water and by the ice (both are drawn through shader layers, which the game
        // only uses while "animated surfaces" is on)
        wantObjects = on(ShaderMod.reflectOn) && (on(ShaderMod.waterOn) || on(ShaderMod.iceOn)) && Vars.renderer.animateWater && mirrorsNear();
        wantLight = on(ShaderMod.lightsOn) && tap != null;
        wantUnits = wantLight && on(ShaderMod.lightsUnits);
        wantGlint = on(ShaderMod.glintOn);
        wantShape = on(ShaderMod.normalsOn) && surfaces.count() > 0;
        wantMotion = MotionBlur.on() && motion.ready();
        if(!post && !wantObjects && !wantLight && !wantGlint && !wantShape && !wantMotion) return;
        // someone else is already drawing the world into a buffer (pixelation, map screenshot): stay out of the way
        if(Vars.renderer.pixelate || GLFrameBuffer.getBufferNesting() > 0) return;
        int w = Core.graphics.getWidth(), h = Core.graphics.getHeight();
        if(w < 8 || h < 8) return; // minimized window

        // lights are reported while the frame is put together, so listening has to start here
        if(tap != null){
            tap.capture = wantLight || wantGlint || wantShape;
            tap.plainBeams = wantLight;
            // shots, beams and effects made stronger (LightTap.moving); only while one of the effects that use lights is on
            tap.moving = tap.capture ? Math.max(ShaderMod.percent(ShaderMod.lightsMoving, 100), 1f) : 1f;
            // on a map with the lighting rule the game's light picture is drawn here instead, so blocks can stop the light
            takeover = tap.takeover = wantLight && tap.gameLighting();
        }
        scene.resize(w, h);
        scene.begin(Color.clear);
        capturing = true;
    }

    /**
     * Is there a floor that shows mirror images - water, ice - in view or within a few tiles of it?
     * Only the water and ice shaders read the mirror pictures (and the sun shadow, on those same tiles). With none of
     * that floor anywhere near, the pictures were made all the same: two copies of the frame, what the shots added, the
     * mirror picture itself - four times in the middle of a frame the drawing left the frame and came back to it,
     * which a phone's chip pays for with the whole screen each time. (A few tiles to spare: the pictures of one frame
     * are read in the next, and the view may have moved by then.)
     */
    private boolean mirrorsNear(){
        if(Vars.world == null || Vars.world.width() <= 0) return false;
        float t = Vars.tilesize;
        int spare = 8;
        int x0 = Math.max((int)Math.floor((Core.camera.position.x - Core.camera.width / 2f) / t) - spare, 0), x1 = Math.min((int)Math.ceil((Core.camera.position.x + Core.camera.width / 2f) / t) + spare, Vars.world.width() - 1);
        int y0 = Math.max((int)Math.floor((Core.camera.position.y - Core.camera.height / 2f) / t) - spare, 0), y1 = Math.min((int)Math.ceil((Core.camera.position.y + Core.camera.height / 2f) / t) + spare, Vars.world.height() - 1);
        for(int y = y0; y <= y1; y++){
            for(int x = x0; x <= x1; x++){
                mindustry.world.blocks.environment.Floor floor = Vars.world.rawTile(x, y).floor();
                if(floor.cacheLayer == CacheLayer.water || floor == mindustry.content.Blocks.ice || floor == mindustry.content.Blocks.redIce) return true;
            }
        }
        return false;
    }

    /** Early in the frame: the units in view drawn into the picture the light passes read (UnitShades), half the size of the screen. */
    private void unitPass(){
        if(!capturing || tap == null) return;
        // a flying unit hangs where its glow hangs (LightTap.airHeight); three tiles up if that setting is off
        unitShades.draw(scene.getWidth() / 2, scene.getHeight() / 2, tap.airHeight > 0f ? tap.airHeight : airLevel);
        // back to what the frame expects (see copyScene)
        Blending.normal.apply();
    }

    /** Trigger.draw fires inside Renderer.draw() while the frame's layers are being queued. */
    private void queue(){
        // the engines of a core that is coming down (drawn into the frame as the game draws its own, whatever else is on)
        Boosters.queueLanding();
        // the shadows of shots: above the blocks and the units on the ground, below the shots themselves and outside
        // the layers the game's bloom wraps (drawn into the frame like the game's own unit shadows, whatever else is on)
        if(tap != null && on(ShaderMod.shotShadows) && !Vars.renderer.pixelate) Draw.draw(Layer.bullet - 1f, shotShadows);
        // units on payload conveyors once more, over what the mod lays on the blocks (Surfaces.redrawCarried) - whenever
        // any of that is laid this frame: the normal-map shading, the shade and ambient occlusion on the blocks' tops (their
        // own setting, whatever else is on), the snow and spores on them
        boolean covered = (capturing && wantShape) || Core.settings.getBool(ShaderMod.shadowOn, true) || SnowCover.covering();
        surfaces.redrawCarried(covered);
        if(!capturing) return;
        // BlockRenderer.drawShadows() runs at Layer.block - 1; right after it its texture is still in Tmp.tr1
        if(wantLight || wantGlint) Draw.draw(Layer.block - 1f + 0.0005f, grabMask);
        // once every unit is drawn: where the units are, for the effects that are meant for the blocks and the ground under them
        if(wantLight || wantGlint) Draw.draw(Layer.flyingUnit + 1.2f, unitCover);
        // the picture of the units for the light passes: before the first of them (the sun shadows ask for the lamps' light at Layer.block - 1)
        if(wantUnits) Draw.draw(Layer.block - 2f, unitPass);
        // What the shots and effects add to the picture is wanted by the mirror pictures - and on a dark map by the
        // colouring of what the lights light, which must leave the things that glow by themselves alone (tintShader).
        // (and at night: the moonlight leaves them alone too - mshaders-post.frag; the maker: "the bullets' light turning
        // to night light at night is odd")
        // (for the night alone, only where the post shader can read them: else two full-screen copies for nothing)
        if(wantObjects || (takeover && Core.settings.getInt(ShaderMod.lightsColor, 100) > 0) || (Daytime.night() > 0.001f && ownGlowUsable())){
            // just outside the bullet and effect layers (the game's bloom wraps Layer.bullet - 0.02 .. Layer.effect + 0.02)
            Draw.draw(Layer.bullet - 0.03f, snapshotBefore);
            Draw.draw(Layer.effect + 0.03f, buildGlow);
        }
        if(wantObjects){
            // after bullets, effects and flying units, before overlays, weather and the game's lighting
            Draw.draw(Layer.flyingUnit + 1f, buildObjects);
        }
        // after the buildings (Layer.block .. blockBuilding), before turret heads, units, shots and effects
        if(wantShape){
            Draw.draw(Layer.turret - 1f, shapePass);
            // the heads of mass drivers and turrets are drawn at Layer.turret: their shading follows right after them (and before their heat glow, Layer.turretHeat)
            Draw.draw(Layer.turret + 0.05f, headPass);
            // units with a map: their shading follows right after each layer the game draws such units on
            FloatSeq unitLayers = surfaces.collectUnits();
            for(int i = 0; i < unitLayers.size; i++){
                float layer = unitLayers.get(i);
                // (by thousandths: a carrier's load has a pass of its own between the tenths the units are shaded at)
                int key = Math.round(layer * 1000f);
                Runnable pass = unitShapePasses.get(key);
                if(pass == null) unitShapePasses.put(key, pass = Clock.timed("unitshape", () -> unitShapePass(layer)));
                Draw.draw(layer + Surfaces.unitPassOffset, pass);
            }
        }
    }

    /**
     * What the shading needs besides the picture of the surfaces, once a frame: the light sources, each with its own
     * place, the glow of the ground and (for the glint) the direction most light comes from. Every light of the frame
     * is known by the time a pass runs: lights are reported while the frame is queued, the passes run when it is
     * played back.
     */
    private void prepareShape(){
        if(shapePrepared == Core.graphics.getFrameId()) return;
        shapePrepared = Core.graphics.getFrameId();
        pickLightMask();
        shapeAimed = false;
        // the light sources, each with its own place, for the shading
        shapeLit = tap != null;
        if(shapeLit) pickLights();
        // the glow of the ground is not among them: where it comes from at each tile is worked out apart (GlowField)
        if(tap != null && groundLevel() > 0f) glowField.build(tap.ground);
        // "the direction most light comes from" for the glint, and (blue) how much of the lamps' light gets past the
        // blocks, for the normal maps: their lamps are taken one by one with nothing in the way
        if((wantGlint || shapeLit) && lightMask != null && tap != null){
            Blending.disabled.apply();
            // (already made with the lamps' light early in this frame: lampLight)
            if(aimFrame != Core.graphics.getFrameId()) aimPass();
            aimFrame = Core.graphics.getFrameId();
            shapeAimed = true;
            Blending.normal.apply();
        }
    }

    /**
     * The same shading for the units that have a map, once per layer the game draws such units on, right after that
     * layer: the units of the layer are on screen then, and nothing that the game draws over them is yet. Their maps go
     * into a picture of their own (whatever is in it gets shaded), sprite for sprite as the game draws the unit - body,
     * weapons, legs, each turned as it is turned (Surfaces.drawUnits).
     */
    private void unitShapePass(float layer){
        if(!capturing || normalShader == null) return;
        Draw.flush();
        prepareShape();
        Blending previous = Draw.getBlend();
        Draw.sort(false);
        Draw.blend(coverBlend);
        Draw.shader(normalShader);
        headNormals.resize(scene.getWidth(), scene.getHeight());
        headNormals.begin(Color.clear);
        int drawn = surfaces.drawUnits(layer, cutState, layState);
        Draw.flush();
        // the part of a unit held in a factory that lies under the factory's frame keeps the factory's shading
        if(drawn > 0) surfaces.clearHeld(layer);
        // Where the units are cut away around the cursor (Cutaway), no shading of theirs either: it was laid on the
        // ground showing through the hole, a ghost of the unit.
        boolean cut = Cutaway.covers(layer);
        if(cut && drawn > 0){
            Draw.shader();
            Draw.blend(Blending.disabled);
            Draw.color(0f, 0f, 0f, 0f);
            Fill.circle(Cutaway.clearX(), Cutaway.clearY(), Cutaway.clearR());
            Draw.flush();
            Draw.color();
        }
        headNormals.end();
        // the cut-away band this pass sits in goes on after it: its shader back, not the plain one
        if(cut) Draw.shader(Cutaway.shader());
        else Draw.shader();
        Draw.blend(previous);
        Draw.sort(true);
        if(drawn > 0){
            unitsShaded += drawn;
            shapeFrom = headNormals;
            shapingUnits = true;
            tintBlend.apply();
            blitByLights(headNormals.getTexture(), shapeShader, scene.getWidth(), scene.getHeight(), shapeLit ? lightCount : 0, 1f);
            shapingUnits = false;
            shapeFrom = normals;
        }
        // back to what the frame expects (see copyScene)
        Blending.normal.apply();
    }

    /** How many units got their shading in this frame (for the test report). */
    private int unitsShaded;
    /** How many unit shapes the building maps were wiped in, the last frame (for the test report). */
    private int unitCovers;
    /** True while the shading is laid on units (unitShapePass), not on buildings. */
    private boolean shapingUnits;

    /**
     * Shading for the blocks that have a normal map, multiplied onto the frame as it stands at this moment - buildings
     * are drawn, units and everything above are not yet, so those are left alone.
     * The direction of the light is needed for it. Every light of the frame is already known here: lights are reported
     * while the frame is being queued, and this runs when the queue is played back.
     */
    private void shapePass(){
        if(!capturing || normalShader == null) return;
        Draw.flush();
        // which way the surface points at every pixel: the normal maps of the buildings in view, drawn sprite by sprite
        // into their own picture (the way drawUnitMirrors draws sprites from inside the frame)
        normals.resize(scene.getWidth(), scene.getHeight());
        normals.begin(Color.clear);
        Blending previous = Draw.getBlend();
        Draw.sort(false);
        Draw.blend(coverBlend);
        Draw.shader(normalShader);
        Clock.begin("shape-catch");
        int drawn = surfaces.draw();
        Draw.flush();
        Clock.end();
        drawn += surfaces.pieceCount();   // (a screen with only construction sites on it is shaded too)
        Draw.flush();
        // what lies on those blocks (items on conveyors) is laid over them as small lumps of their own height, so they are lit as things on the belt instead of showing the belt's relief
        Draw.shader(itemShader);
        surfaces.drawCovers();
        Draw.flush();
        // ... except where the game draws a building over the item (an item half under the drill it came out of): there the
        // item is wiped out again and the building's own map, if it has one, drawn back
        Draw.shader();
        Draw.blend(eraseBlend);
        int wiped = surfaces.eraseOver();
        Draw.flush();
        Draw.blend(coverBlend);
        Draw.shader(normalShader);
        if(wiped > 0) surfaces.redrawOver();
        Draw.flush();
        // the units being made in factories: the building's map wiped in their shape (their own maps go on with the pieces)
        Draw.shader();
        Draw.blend(shapeEraseBlend);
        unitCovers = surfaces.eraseUnits();
        boolean unitsWiped = unitCovers > 0;
        Draw.flush();
        Draw.blend(coverBlend);
        Draw.shader(normalShader);
        surfaces.layPieces();
        Draw.flush();
        // the robot arms over construction sites: their pixels hold no map (FactoryAssembly.arm)
        Draw.shader();
        Draw.blend(eraseBlend);
        boolean armsWiped = surfaces.eraseArms() > 0;
        if(armsWiped) Draw.flush();
        Draw.blend(coverBlend);
        // ... and the factory tops over them laid back (the wipe took their maps as well)
        Draw.shader(normalShader);
        surfaces.layOverArms(armsWiped || unitsWiped);
        Draw.flush();
        Draw.shader();
        Draw.blend(previous);
        Draw.sort(true);
        normals.end();
        Blending.normal.apply();
        if(drawn == 0) return;
        normalsFrame = Core.graphics.getFrameId();
        prepareShape();
        shapeFrom = normals;
        tintBlend.apply();
        Clock.begin("shape-light");
        blitByLights(normals.getTexture(), shapeShader, scene.getWidth(), scene.getHeight(), shapeLit ? lightCount : 0, 1f);
        Clock.end();
        // back to what the frame expects (see copyScene)
        Blending.normal.apply();
    }

    /**
     * The same shading once more, for the heads of mass drivers and turrets. The game draws those at Layer.turret, after shapePass
     * has run - so by then they are on screen unshaded, over a base that is shaded already. Their maps go into a picture
     * of their own (only the heads: whatever is in it gets shaded, and the buildings must not be shaded twice), and the
     * shading is multiplied onto the frame as it stands now. Lights and light direction are those shapePass picked.
     */
    private void headPass(){
        if(!capturing || normalShader == null || normalsFrame != Core.graphics.getFrameId() || surfaces.headCount() == 0) return;
        Draw.flush();
        Blending previous = Draw.getBlend();
        Draw.sort(false);
        Draw.blend(coverBlend);
        Draw.shader(normalShader);
        headNormals.resize(scene.getWidth(), scene.getHeight());
        headNormals.begin(Color.clear);
        surfaces.drawHeads();
        Draw.flush();
        headNormals.end();
        // and on top of the buildings' picture, which the glint at the end of the frame reads (mshaders-post.frag): the
        // head hides the base under it there too
        normals.begin();
        surfaces.drawHeads();
        Draw.flush();
        normals.end();
        Draw.shader();
        Draw.blend(previous);
        Draw.sort(true);
        shapeFrom = headNormals;
        tintBlend.apply();
        blitByLights(headNormals.getTexture(), shapeShader, scene.getWidth(), scene.getHeight(), shapeLit ? lightCount : 0, 1f);
        shapeFrom = normals;
        // back to what the frame expects (see copyScene)
        Blending.normal.apply();
    }

    private void grabMask(){
        Texture t = Tmp.tr1.texture;
        // the shadow mask is exactly one texel per tile (BlockRenderer.java:257); anything else is not it
        mask = t != null && !t.isDisposed() && t.width == Vars.world.width() && t.height == Vars.world.height() ? t : null;
    }

    /** Half-size copy of the scene as it is right now, in the middle of the frame. */
    private void copyScene(FrameBuffer target){
        Draw.flush();
        target.resize(Math.max(scene.getWidth() / 2, 2), Math.max(scene.getHeight() / 2, 2));
        target.begin();
        Blending.disabled.apply();
        Draw.blit(scene.getTexture(), Shaders.screenspace);
        target.end(); // the scene buffer is the target again
        // Blending must be back on: the game blits its shield and build-beam buffers without setting it (Renderer.java:403-413)
        Blending.normal.apply();
    }

    /** The world as it stands right before the shields are drawn (half size), for their refraction (Shields). */
    private FrameBuffer backdrop;
    private long backdropFrame = -1;

    /**
     * Copies the world as it stands now into the backdrop and returns it; null while the world is not drawn into the
     * scene buffer this frame (no effect wants it), or the copy cannot be made.
     */
    public Texture shieldBackdrop(){
        if(!capturing || scene == null) return null;
        long frame = Core.graphics.getFrameId();
        if(backdropFrame != frame){
            if(backdrop == null) backdrop = new FrameBuffer();
            copyScene(backdrop);
            backdropFrame = frame;
        }
        return backdrop.getTexture();
    }

    /** The backdrop of this frame, if it was made; null otherwise. */
    public Texture backdropNow(){
        return backdrop != null && backdropFrame == Core.graphics.getFrameId() ? backdrop.getTexture() : null;
    }

    private void snapshotBefore(){
        if(!capturing) return;
        copyScene(before);
        beforeFrame = Core.graphics.getFrameId();
    }

    /** Copies the scene right after the effect layers and works out what those layers added: shots, beams, explosions, bloom. */
    private void buildGlow(){
        if(!capturing || beforeFrame != Core.graphics.getFrameId()) return;
        copyScene(after);
        glow.resize(after.getWidth(), after.getHeight());
        glow.begin(Color.clear);
        Blending.disabled.apply();
        Draw.blit(after.getTexture(), glowShader);
        glow.end();
        Blending.normal.apply();
        glowFrame = Core.graphics.getFrameId();
    }

    /**
     * The mirror picture for the water and ice of the next frame: solid blocks flipped at their lower edge
     * (mshaders-objects.frag), then the units as flipped sprites.
     */
    private void buildObjects(){
        long frame = Core.graphics.getFrameId();
        if(!capturing || beforeFrame != frame) return;
        Draw.flush();
        objects.resize(Math.max(scene.getWidth() / 2, 2), Math.max(scene.getHeight() / 2, 2));
        objects.begin(Color.clear);
        mirrorSolid = occluders.texture();
        if(mirrorSolid != null){
            Blending.disabled.apply();
            // read from the full-size scene as it stands: the single pixel along a building's edge is what gets mirrored
            Draw.blit(scene.getTexture(), objectShader);
        }
        drawUnitMirrors();
        objects.end();
        Blending.normal.apply();
        objectsCam[0] = Core.camera.position.x - Core.camera.width / 2f;
        objectsCam[1] = Core.camera.position.y - Core.camera.height / 2f;
        objectsCam[2] = Core.camera.width;
        objectsCam[3] = Core.camera.height;
        objectsFrame = Core.graphics.getFrameId();
    }

    /**
     * Units into the mirror picture: the unit's own sprite, see-through, facing the SAME way as the unit, moved south.
     * Not flipped: the water is a level mirror, so it swaps up and down in height only - a unit seen from above keeps
     * its heading in the water, the way an aircraft over a lake does. (A flipped image pointed the other way and read
     * as a second unit flying backwards.) How far south stands for how high the unit is: half under a unit on the
     * ground, clear of a flying one. Sprites instead of the picture of the frame, because in the picture a unit cannot
     * be told from a conveyor or a laser. Drawn the way LightRenderer.draw() draws its sprites from inside the frame.
     */
    private void drawUnitMirrors(){
        Blending previous = Draw.getBlend();
        Draw.sort(false);
        Draw.blend(mirrorBlend);
        Draw.color();
        float w = Core.camera.width, h = Core.camera.height, margin = 64f;
        Groups.unit.intersect(Core.camera.position.x - w / 2f - margin, Core.camera.position.y - h / 2f - margin, w + margin * 2f, h + margin * 2f, unitMirror);
        Draw.reset();
        Draw.flush();
        Draw.blend(previous);
        Draw.sort(true);
    }

    private void mirrorUnit(Unit unit){
        TextureRegion icon = unit.type.fullIcon;
        // a unit hidden by the fog of war must not give itself away by its reflection
        if(icon == null || !icon.found() || !unit.isValid() || unit.inFogTo(Vars.player.team())) return;
        float size = Math.min(icon.width, icon.height) * icon.scl(), up = Math.min(Math.max(unit.elevation, 0f), 1f);
        // Away from the sun, the way shadows fall. How far stands for how high the unit is: half under a unit on the
        // ground; for a flying one as far as the game puts its shadow (UnitType.shadowTX/TY, about 17.7 units), so on
        // water the image sits where the shadow would be.
        float drop = size * 0.45f * (1f - up) + 17.7f * up;
        Draw.alpha(0.65f);
        Draw.rect(icon, unit.x - ShaderMod.sunX() * drop, unit.y - ShaderMod.sunY() * drop, unit.rotation - 90f);
    }

    /**
     * A picture of the frame that remembers when it was last drawn into. One not drawn into for some ten seconds (its
     * effect switched off, or nothing of it in view) is shrunk to nothing, and grows again the next time it is used:
     * kept at full size, every picture an effect had once used stayed in memory with that effect off (friends of the
     * maker: "the mod takes memory as it loads - make it lighter").
     */
    /** Two pictures drawn at once (lightAndAim). The builder is only to be reached from a frame buffer of its own. */
    static class MrtBuffer extends FrameBuffer{
        MrtBuffer(int w, int h){
            super(new FrameBufferBuilder(w, h).addBasicColorTextureAttachment(Pixmap.Format.rgba8888).addBasicColorTextureAttachment(Pixmap.Format.rgba8888));
        }
    }

    static class Kept extends FrameBuffer{
        long used;

        @Override
        public void begin(){
            used = Core.graphics.getFrameId();
            super.begin();
        }

        @Override
        public void beginBind(){
            used = Core.graphics.getFrameId();
            super.beginBind();
        }

        // Read counts as use too: some pictures are drawn once and then read frame after frame (the lamps' light the
        // shadows read, the mirror image of the last frame). Counting only drawing, they were shrunk away under the
        // effects still reading them, and every ten seconds the shadows blinked ("as if the shadow were wiped and
        // drawn again").
        @Override
        public Texture getTexture(){
            used = Core.graphics.getFrameId();
            return super.getTexture();
        }
    }

    private final arc.struct.Seq<Kept> kept = new arc.struct.Seq<>();

    private Kept keep(Kept b){
        kept.add(b);
        return b;
    }

    private void shrinkUnused(){
        long frame = Core.graphics.getFrameId();
        if(frame % 60 != 0) return;
        for(Kept b : kept){
            if(frame - b.used > 600 && (b.getWidth() > 2 || b.getHeight() > 2)) b.resize(2, 2);
        }
    }

    /** The scene that draws the world (for MenuWorld: a drawing of its world that failed half way). */
    static Scene active;

    /**
     * A drawing of the world that threw half way (MenuWorld catches it): the buffer opened on preDraw is closed
     * without being shown, so what is drawn after it reaches the screen again.
     */
    void abort(){
        if(!capturing) return;
        capturing = false;
        try{
            scene.end();
        }catch(Throwable ignored){
        }
        if(tap != null) tap.capture = tap.takeover = false;
    }

    private void end(){
        shrinkUnused();
        motion.shrink();
        if(!capturing) return;
        capturing = false;
        scene.end();
        if(tap != null) tap.capture = tap.takeover = false;
        Blending.disabled.apply();

        // the light passes need the block mask and the recorded lights; the glint needs only the mask (it then has no moving lights)
        pickLightMask();
        boolean lit = (wantLight || wantGlint || wantShape) && lightMask != null && tap != null;
        lightReady = aimReady = nightLampReady = false;
        lightmapNow = light;
        glintReady = wantGlint && mask != null;
        shapeReady = wantShape && normalsFrame == Core.graphics.getFrameId();
        if(lit){
            pickLights();
            int w = lightSize(scene.getWidth()), h = lightSize(scene.getHeight());
            // on a dark map the lights are already in the game's light picture (drawGameLighting), nothing is added on top
            if(wantLight && !takeover){
                // already made early in this frame if the shadows asked for it (lampLight)
                if(lightFrame != Core.graphics.getFrameId()){
                    if(wantGlint && aimFrame != Core.graphics.getFrameId() && lightAndAim(w, h)) aimFrame = Core.graphics.getFrameId();
                    else lightPass(light, w, h, 0);
                    paintPlain(light, false);
                    paintGround(light, false);
                }
                lightReady = true;
                // what is in the air is above the blocks: no wall stands between it and a lamp (as on dark maps)
                lightmapNow = liftAir(light, w, h, 0);
                Blending.disabled.apply();
            }else if(wantLight && takeover && Daytime.night() > 0.001f){
                // a dark map at the mod's night (the campaign): the game has lit the picture itself, but the night
                // grading still needs to know where lamps fall to take the moon's blue away there - without it the
                // blue stayed under every lamp on the campaign (the maker: "the lamp taking the night colour away
                // doesn't work in the campaign"). Only read for that: nothing is added on top (u_light stays 0).
                // Lamps (LightBlock: illuminators) clear the blue fully; every other light a building gives - power
                // nodes and lines, cores, smelters - only a little here (the maker: "every building makes orange light,
                // so the whole map turns orange - lower the buildings' own glow, not the lamps"). Only for this map:
                // the game's light picture (drawGameLighting) keeps them as they are. Always made anew, as the one the
                // shadows may have made earlier in the frame has every light at full strength.
                dimForNight(true);
                lightPass(light, w, h, 0);
                paintPlain(light, false);
                paintGround(light, false);
                nightLampReady = true;
                lightmapNow = liftAir(light, w, h, 0);
                dimForNight(false);
                Blending.disabled.apply();
            }
            // only the glint reads it (mshaders-post.frag, mshaders-shape.frag). (It used to be made for the normal maps
            // as well, which stopped needing it when they got the lights one by one: with the glint off, a whole light
            // pass was worked out every frame and never looked at.)
            if(wantGlint){
                // already made in the middle of this frame if a normal-mapped block needed it (shapePass)
                if(aimFrame != Core.graphics.getFrameId()) aimPass();
                aimReady = true;
            }
        }

        if(report && tap != null && Core.settings.getBool("mshaders-test-lightwho", false)){
            // (test: what the recorded lights sit on - block name, "unit", or "-" - with radius and opacity, most first)
            var who = new arc.struct.ObjectIntMap<String>();
            float[] d = tap.data.items;
            for(int i = 0, n = tap.data.size / LightTap.stride; i < n; i++){
                int o = i * LightTap.stride;
                var b = Vars.world.buildWorld(d[o], d[o + 1]);
                String at = b != null && Math.abs(b.x - d[o]) < 0.01f && Math.abs(b.y - d[o + 1]) < 0.01f ? b.block.name : b != null ? "off-centre " + b.block.name : "-";
                String kind = at.startsWith("off-centre") ? "off-centre" : at.equals("-") ? "no building" : "on centre";
                String key = Core.settings.getBool("mshaders-test-lightwho-coarse", false) ? kind + " g" + Math.round(d[o + 8]) + " r" + (Math.round(d[o + 2] / 20f) * 20) : at + " r" + Math.round(d[o + 2]) + " a" + Math.round(d[o + 6] * 100f) / 100f + " g" + Math.round(d[o + 8]);
                who.put(key, who.get(key, 0) + 1);
            }
            var keys = new arc.struct.Seq<String>();
            for(var e : who) keys.add(e.key);
            keys.sort((x, y) -> who.get(y, 0) - who.get(x, 0));
            StringBuilder sb = new StringBuilder();
            for(int i = 0; i < Math.min(keys.size, 14); i++) sb.append("\n    ").append(who.get(keys.get(i), 0)).append("  ").append(keys.get(i));
            Log.info("[mshaders] recorded lights by what they sit on (@ in all):@", tap.data.size / LightTap.stride, sb);
        }
        if(report){
            // only while the test kit is running: lets it write into its report what really happened this frame
            System.setProperty("mshaders.status", "mask " + (mask != null) + ", lights recorded " + (tap == null ? -1 : tap.data.size / LightTap.stride) + (tap == null ? "" : ", unit lights grouped " + tap.mergedFrom + " into " + tap.mergedInto + " (base lights in view " + tap.mergeSeen + ", of units " + tap.mergeUnitsSeen + ", room " + tap.mergeRoom + ")")
                + ", unit shapes " + unitShades.drawn() + ", shot lights as glow " + (tap == null ? 0 : tap.shotsPlain) + ", swarm " + swarm + ", clusters " + (clustered ? clusters.lightsIn + " into " + clusters.lightsOut + " (fading " + clusters.fading + ")" : "off") + ", bouncing waves " + WaveField.status() + ", big shots seen " + ShotFx.seenShots + " (charging frames " + ShotFx.seenCharges + ", by " + ShotFx.seenBy + ")" + ", units shaded by map " + unitsShaded + ", unit covers " + unitCovers + ", maps clipped " + Surfaces.clipped + ", ground glows left out " + groundSkipped + ", ground lights " + (tap == null ? -1 : tap.ground.size / LightTap.groundStride) + ", glow field " + glowField.ready() + " (last made in " + glowField.lastMillis + " ms)"
                + ", lights drawn " + (lit ? lightCount : 0) + " (squares " + squaresDrawn + ", most " + squareMost + ", split " + squaresSplit + ", full " + squaresFull + ")" + ", light pass " + lightReady + ", game lighting drawn here " + gameLit + ", glint " + glintReady + ", reflection image " + (reflection() != null) + ", motion " + (wantMotion ? motion.drawn() + " stroke(s) last frame" : "off"));
        }
        // motion blur: the world picture smeared along the way things move on the screen, before the last step (the
        // vignette and the colours of the screen do not move with the world)
        shownWorld = scene.getTexture();
        if(wantMotion){
            Clock.begin("motion");
            try{
                shownWorld = motion.apply(shownWorld);
            }catch(Throwable t){
                Log.err("[mshaders] motion blur failed, switched off for now", t);
                wantMotion = false;
                Core.settings.put(ShaderMod.motionOn, false);
                shownWorld = scene.getTexture();
            }finally{
                Clock.end();
            }
        }
        Draw.blit(shownWorld, composite);
        shownWorld = null;
        Blending.normal.apply();
        // for the developer option "time of each step" (Clock)
        if(Clock.on){
            float radii = 0f;
            for(int i = 0; i < lightCount; i++) radii += lightData[i * 4 + 2];
            // short lines: one long line made the table wider than a phone's screen, and its numbers ran off the left edge
            Clock.note = "light picture " + lightSize(scene.getWidth()) + "x" + lightSize(scene.getHeight())
                + "\nlights " + (lit ? lightCount : 0) + "/" + lightLimit() + " of " + (tap == null ? 0 : tap.data.size / LightTap.stride - plainRecorded) + (plainRecorded > 0 ? " + " + plainRecorded + " plain" : "")
                + ", radius " + (lightCount > 0 ? Math.round(radii / lightCount / 8f * 10f) / 10f : 0f) + " tiles"
                + (squaresDrawn > 0 ? ", " + Math.round(squareLights / (float)squaresDrawn * 10f) / 10f + " a square, most " + squareMost + (squaresSplit > 0 ? ", split " + squaresSplit : "") + (squaresFull > 0 ? ", full " + squaresFull : "") : "")
                + "\nground lights " + (tap == null ? 0 : tap.ground.size / LightTap.groundStride) + ", units " + unitsShaded + " + " + unitShades.drawn();
        }
        squaresDrawn = squareLights = squaresSplit = squaresFull = squareMost = 0;
    }

    /** Runs the light shader into the raw buffer; the caller then blurs raw into its own target. */
    /** Solid blocks only if that picture exists; otherwise the game's shadow mask (every block that casts a shadow). */
    private void pickLightMask(){
        Texture own = occluders.texture();
        lightMask = own != null ? own : mask;
        lightMaskOwn = own != null;
    }

    /** How far the screen is past the last whole pixel of the raw light picture, in texture coordinates (set when that picture is made). */
    private float lightShiftX, lightShiftY;

    /** That place moved back to a whole number of steps: where the light picture begins, so its pixels stay put on the ground. */
    private static float snapped(float at, float step){
        return Core.settings.getBool("mshaders-light-snap", true) && step > 0f ? (float)Math.floor(at / step) * step : at;
    }

    /** Hands a shader its list of lights: the whole list of the frame, or while a pass is drawn square by square, that square's. */
    private void sendLights(Shader shader, int count){
        set(shader, "u_count", count);
        if(count <= 0) return;
        float[] data = squared ? squareData : lightData, colors = squared ? squareColors : lightColors;
        // GL lists array uniforms as "name[0]"
        if(shader.hasUniform("u_lights[0]") || shader.hasUniform("u_lights")) shader.setUniform4fv("u_lights", data, 0, count * 4);
        if(shader.hasUniform("u_colors[0]") || shader.hasUniform("u_colors")) shader.setUniform4fv("u_colors", colors, 0, count * 4);
        // (four to a vec4: the light shader only)
        if(shader.hasUniform("u_spread[0]") || shader.hasUniform("u_spread")){
            float[] spread = squared ? squareSpread : lightSpread;
            int packed = (count + 3) / 4 * 4;
            for(int i = count; i < packed && i < spread.length; i++) spread[i] = 0f;
            shader.setUniform4fv("u_spread", spread, 0, Math.min(packed, spread.length / 4 * 4));
        }
    }

    /**
     * Draws a pass that goes through the list of lights - over the whole target, like Draw.blit - square by square,
     * each square with only the lights that can reach it.
     *
     * Both shaders look at every light for every pixel and drop the ones out of reach; with a base full of lights that
     * is the whole list, sixty and more, for every pixel, although only a few are ever near. (Measured on a phone: this
     * pass, a quarter of the screen in size, was the slowest step of the frame.) The picture is the same to the last
     * bit: a light left out of a square is one the shader would have dropped for each of its pixels (the same test,
     * with a margin), and the ones kept stay in their order.
     * @param w, h  the size of the target being drawn into
     * @param count how many of the frame's lights the pass uses
     * @param wide  how many radii a light reaches in this pass (1; mode 3 of the light pass: 2.8)
     */
    /** Are units in the way of light in the light pass being drawn? */
    private boolean unitsShading(){
        return wantUnits && unitShades.ready() && !lightOpen;
    }

    /**
     * Can something of a unit - a disc of radius r around (cx, cy) - lie between a point of that rectangle and the
     * point (lx, ly)? That is: does the disc touch the smallest shape with no dents that holds both.
     */
    private static boolean between(float left, float low, float right, float top, float lx, float ly, float cx, float cy, float r){
        float dx = Math.max(Math.max(left - cx, cx - right), 0f), dy = Math.max(Math.max(low - cy, cy - top), 0f);
        if(dx * dx + dy * dy <= r * r) return true;
        // the light inside the rectangle: the rectangle is all of it
        if(lx >= left && lx <= right && ly >= low && ly <= top) return false;
        // corners in order round the rectangle
        for(int i = 0; i < 4; i++){
            float ax = i == 0 || i == 3 ? left : right, ay = i < 2 ? low : top;
            float bx = i == 0 || i == 1 ? right : left, by = i == 0 || i == 3 ? low : top;
            // near the line from the light to a corner
            float ex = ax - lx, ey = ay - ly, len2 = ex * ex + ey * ey;
            float f = len2 <= 0f ? 0f : arc.math.Mathf.clamp(((cx - lx) * ex + (cy - ly) * ey) / len2);
            float px = lx + ex * f - cx, py = ly + ey * f - cy;
            if(px * px + py * py <= r * r) return true;
            // inside the triangle of the light and one side of the rectangle
            float d1 = (cx - ax) * (ly - ay) - (lx - ax) * (cy - ay), d2 = (cx - bx) * (ay - by) - (ax - bx) * (cy - by), d3 = (cx - lx) * (by - ly) - (bx - lx) * (cy - ly);
            if(!((d1 < 0f || d2 < 0f || d3 < 0f) && (d1 > 0f || d2 > 0f || d3 > 0f))) return true;
        }
        return false;
    }

    private void blitByLights(Texture source, Shader shader, int w, int h, int count, float wide){
        blitByLights(source, shader, w, h, count, wide, false);
    }

    /**
     * @param units the pass also walks towards every light looking for units in the way (mshaders-light.frag,
     *              unitsOpen: up to 32 steps a light for every pixel - more work than the walk past the blocks, and
     *              done whether three units are in view or three hundred). Here each light of a square is looked at
     *              first: if nothing of any unit lies between the square and the light, the light is handed over with
     *              its strength below zero, which tells the shader to leave those steps out. They would have found
     *              nothing: the picture stays the same. With more than a few dozen units in view this is not tried.
     */
    private void blitByLights(Texture source, Shader shader, int w, int h, int count, float wide, boolean units){
        int cap = lightLimit();
        // what one draw really has room for (the light limit is a setting, for speed): see "crowded" below
        // (test: mshaders-test-squarecap - no more than the limit, as before)
        int most = Core.settings.getBool("mshaders-test-squarecap", false) ? cap : Math.max(cap, shaderLights);
        boolean tiny = w < squaresX * 4 || h < squaresY * 4;
        // all at once: few lights, or all of them fit in one draw and the squares are switched off
        if(count <= 4 || (count <= cap && (tiny || !Core.settings.getBool(ShaderMod.devSquares, true)))){
            Draw.blit(source, shader);
            return;
        }
        float cx = Core.camera.position.x - Core.camera.width / 2f, cy = Core.camera.position.y - Core.camera.height / 2f;
        float cw = Core.camera.width, ch = Core.camera.height;
        // the light picture begins where its pixels do (see the light shader's u_campos)
        if(shader == lightShader || (shader != null && shader == lightMrtShader)){
            cx = snapped(cx, cw / w);
            cy = snapped(cy, ch / h);
        }
        boolean cut = Gl.isEnabled(Gl.scissorTest);
        Gl.enable(Gl.scissorTest);
        squared = true;
        squareIndex = 0;
        float[] spots = unitShades.spots.items;
        int spotCount = unitShades.spots.size / 3;
        units &= spotCount <= 48 && Core.settings.getBool("mshaders-unit-skip", true);
        // what is drawn of a unit, to spare: the picture of the units is read between its pixels (it is half the size of the screen)
        float pad = units ? 4f + 3f * cw / Math.max(unitShades.texture().width, 1) : 0f;
        // The squares to draw (squareStack). A square more lights reach than one draw takes (the light limit) is cut
        // into four, up to maxSplits times, down to squares of 4 pixels; it then looks only at the lights that reached
        // the square it was cut from (kept in reachPool). One that is still too full is given all of them after all, as
        // many as the shader has room for: with the weakest left out, the ground they alone lit was black in the shape
        // of squares on a dark map, and on a bright one their light went through walls there (paintDropped). Past that
        // room it keeps the strongest - the frame's list goes strongest first (pickLights) - and the ones left out of
        // it are remembered (cutThis): next frame they rank a little lower, so that two lights of about the same strength do not take turns at that place.
        // A picture too small to cut up is drawn as one square with the strongest that reach it.
        int todo = 0;
        // (at most this many squares are cut up a pass: every cut adds three draws)
        int splitsLeft = squaresX * squaresY * 3, topsLeft = tiny ? 1 : squaresX * squaresY;
        reachUsed = 0;
        if(tiny){
            todo = pushSquare(todo, 0, 0, w, h, maxSplits, -1, 0);
        }else{
            for(int sy = squaresY - 1; sy >= 0; sy--){
                for(int sx = squaresX - 1; sx >= 0; sx--){
                    todo = pushSquare(todo, w * sx / squaresX, h * sy / squaresY, w * (sx + 1) / squaresX, h * (sy + 1) / squaresY, 0, -1, 0);
                }
            }
        }
        try{
            while(todo > 0){
                todo--;
                int e = todo * squareInts;
                int x0 = squareStack[e], y0 = squareStack[e + 1], x1 = squareStack[e + 2], y1 = squareStack[e + 3], depth = squareStack[e + 4];
                int from = squareStack[e + 5], many = squareStack[e + 6];
                // what came after the list this square looks at belongs to squares already drawn
                reachUsed = from < 0 ? 0 : from + many;
                int listed = from < 0 ? count : many;
                {
                    // (half a tile to spare: on a phone the shader's own arithmetic is coarser than this one)
                    float low = cy + ch * y0 / h - 4f, top = cy + ch * y1 / h + 4f;
                    float left = cx + cw * x0 / w - 4f, right = cx + cw * x1 / w + 4f;
                    if(from < 0) topsLeft--;
                    squareCount = 0;
                    int reached = 0, start = reachUsed, shotsReached = 0;
                    for(int j = 0; j < listed; j++){
                        int i = from < 0 ? j : reachPool[from + j];
                        int o = i * 4;
                        float r = lightData[o + 2] * wide, code = lightColors[o + 3];
                        // a light that hangs "high" up reaches further along the ground: as far as  sqrt(r * r + 2 * r * high)
                        // (the shaders: distance = sqrt(along * along + high * high) - high, dropped at r and beyond)
                        float high = code >= 1000f ? (code - 1000f) % 100f : 0f;
                        float dx = Math.max(Math.max(left - lightData[o], lightData[o] - right), 0f), dy = Math.max(Math.max(low - lightData[o + 1], lightData[o + 1] - top), 0f);
                        if(dx * dx + dy * dy > r * r + 2f * r * high) continue;
                        if(reachPool.length <= start + reached) reachPool = java.util.Arrays.copyOf(reachPool, Math.max(reachPool.length * 2, 256));
                        reachPool[start + reached++] = i;
                        if(i >= baseInList) shotsReached++;
                    }
                    boolean crowded = reached > cap, full = reached > most;
                    // (every top square not drawn yet keeps three cuts of the pass's for itself: the squares go one
                    // after another, and the first crowded one took them all, its neighbours left with none)
                    if(crowded && depth < maxSplits && splitsLeft > topsLeft * 3 && x1 - x0 >= 8 && y1 - y0 >= 8){
                        splitsLeft--;
                        // the four quarters look only at the lights that reached this square
                        reachUsed = start + reached;
                        int mx = (x0 + x1) / 2, my = (y0 + y1) / 2;
                        todo = pushSquare(todo, x0, y0, mx, my, depth + 1, start, reached);
                        todo = pushSquare(todo, mx, y0, x1, my, depth + 1, start, reached);
                        todo = pushSquare(todo, x0, my, mx, y1, depth + 1, start, reached);
                        todo = pushSquare(todo, mx, my, x1, y1, depth + 1, start, reached);
                        squaresSplit++;
                        continue;
                    }
                    // Too full and not to be cut further: the strongest, but the shots keep an eighth of the places as
                    // they do in the frame's list (the list goes the base's lights first, so the shots were the ones left
                    // out - all of them), and what the base leaves free. The ones left out are remembered (cutThis).
                    int shotRoom = full ? Math.min(shotsReached, Math.max(most / 8, most - (reached - shotsReached))) : shotsReached, baseRoom = full ? most - shotRoom : reached;
                    if(crowded) squaresFull++;
                    for(int j = 0; j < reached; j++){
                        int i = reachPool[start + j];
                        boolean shot = i >= baseInList;
                        if(shot ? shotRoom-- <= 0 : baseRoom-- <= 0){
                            cutThis.add(slotPlace[i]);
                            droppedHere.add(i);
                            continue;
                        }
                        int o = i * 4;
                        int k = squareCount * 4;
                        System.arraycopy(lightData, o, squareData, k, 4);
                        System.arraycopy(lightColors, o, squareColors, k, 4);
                        squareSpread[squareCount] = lightSpread[i];
                        squareCount++;
                        if(units){
                            boolean inWay = false;
                            float lx = lightData[o], ly = lightData[o + 1];
                            for(int s = 0; s < spotCount && !inWay; s++){
                                float ux = spots[s * 3], uy = spots[s * 3 + 1], ur = spots[s * 3 + 2] + pad;
                                // roughly first: outside the box around square and light, it is not between them
                                if(ux < Math.min(left, lx) - ur || ux > Math.max(right, lx) + ur || uy < Math.min(low, ly) - ur || uy > Math.max(top, ly) + ur) continue;
                                inWay = between(left, low, right, top, lx, ly, ux, uy, ur);
                            }
                            if(!inWay) squareData[k + 3] = -squareData[k + 3];
                        }
                    }
                    Gl.scissor(x0, y0, x1 - x0, y1 - y0);
                    Draw.blit(source, shader);
                    // the lights left out of this full square: painted plain within it (as paintPlain paints the ones
                    // left out of the frame's list) - else they stopped at its edge, in a hard square
                    // (Only into the light's own picture. The shading of blocks and units goes through here too, with lightMode
                    // still as the light pass left it: the glows were painted onto the world itself and the blending was left
                    // off, so every square after a full one was overwritten with grey instead of shaded.)
                    if(droppedHere.size > 0){
                        boolean lights = shader == lightShader || shader == lightMrtShader;
                        if(lights && lightMode == 0) paintDropped();
                        else if(lights && lightMode == 4){
                            // plain glows belong to the light only, not to the picture of its direction
                            mrtOutputs(true);
                            paintDropped();
                            mrtOutputs(false);
                        }
                        droppedHere.clear();
                    }
                    squareIndex++;
                    squaresDrawn++;
                    squareLights += squareCount;
                    squareMost = Math.max(squareMost, squareCount);
                }
            }
        }finally{
            squared = false;
            if(!cut) Gl.disable(Gl.scissorTest);
        }
    }

    private void rawLight(int w, int h, int mode){
        lightMode = mode;
        raw.resize(w, h);
        raw.begin(Color.clear);
        blitByLights(lightMask != null ? lightMask : scene.getTexture(), lightShader, w, h, lightCount, mode == 3 ? 2.8f : 1f, unitsShading());
        raw.end();
    }

    /**
     * The lamps' light (mode 0) and the direction most light comes from (mode 1) in one walk past the blocks, into light
     * and aim: the walk is the same for both and was done twice a frame. Desktop GL3 only (two outputs of one shader);
     * not while the lights go through blocks unstopped (lightOpen), where the aim is made apart.
     * @return false when not done: then make them the two-pass way
     */
    private boolean lightAndAim(int w, int h){
        if(lightMrtShader == null || !wantLight || lightOpen || Core.settings.getBool("mshaders-test-nomrt", false)) return false;
        w = Math.max(w, 2);
        h = Math.max(h, 2);
        if(mrtRaw == null || mrtRaw.getWidth() != w || mrtRaw.getHeight() != h){
            if(mrtRaw != null) mrtRaw.dispose();
            mrtRaw = new MrtBuffer(w, h);
            for(Texture t : mrtRaw.getTextureAttachments()) t.setFilter(TextureFilter.linear, TextureFilter.linear);
        }
        Clock.begin("light+aim");
        lightMode = 4;
        // the shaders read the raw picture's size (applyLight, blurShader)
        raw.resize(w, h);
        mrtRaw.begin(Color.clear);
        mrtOutputs(false);
        blitByLights(lightMask != null ? lightMask : scene.getTexture(), lightMrtShader, w, h, lightCount, 1f, unitsShading());
        mrtRaw.end();
        Clock.begin("blur");
        light.resize(w, h);
        light.begin(Color.clear);
        Draw.blit(mrtRaw.getTextureAttachments().get(0), blurShader);
        light.end();
        aim.resize(w, h);
        aim.begin(Color.clear);
        Draw.blit(mrtRaw.getTextureAttachments().get(1), blurShader);
        aim.end();
        Clock.end();
        Clock.end();
        return true;
    }

    /** Where the outputs of what is drawn into mrtRaw go: the light shader's two into their pictures, or (only) one output into the light's alone. */
    private void mrtOutputs(boolean lightOnly){
        int first = 0x8CE0, none = 0;
        mrtBuffers.clear();
        if(lightOnly){
            mrtBuffers.put(first).put(none);
        }else{
            int[] at = new int[2];
            at[mrtLightAt] = first;
            at[mrtAimAt] = first + 1;
            mrtBuffers.put(at[0]).put(at[1]);
        }
        mrtBuffers.flip();
        Core.gl30.glDrawBuffers(2, mrtBuffers);
    }

    /**
     * The direction most light comes from, for the glint (the light shader's mode 1).
     * With "light stopped by blocks" switched off it is worked out with nothing in the way of the lights, as that
     * setting says. (It was not: the pass walked from every pixel to every light in reach all the same - the slowest
     * step of the frame, measured on a phone - so switching the setting off took the light away and left its cost.
     * The maker: "I switched it off - why is it still working?")
     */
    private void aimPass(){
        boolean was = lightOpen;
        if(!wantLight) lightOpen = true;
        lightPass(aim, lightSize(scene.getWidth()), lightSize(scene.getHeight()), 1);
        lightOpen = was;
    }

    /** What the light shader is given before each draw (both its builds: lightShader, lightMrtShader). */
    private void applyLight(Shader s){
        // one square after another (blitByLights): everything but the lights is set already
        if(squared && squareIndex > 0){
            sendLights(s, squareCount);
            return;
        }
        setCamera(s);
        // the picture's pixels stay put on the ground while the view moves (mshaders-light.frag, u_campos)
        float left = Core.camera.position.x - Core.camera.width / 2f, low = Core.camera.position.y - Core.camera.height / 2f;
        float grainX = Core.camera.width / Math.max(raw.getWidth(), 1), grainY = Core.camera.height / Math.max(raw.getHeight(), 1);
        float fromX = snapped(left, grainX), fromY = snapped(low, grainY);
        lightShiftX = (left - fromX) / Core.camera.width;
        lightShiftY = (low - fromY) / Core.camera.height;
        if(s.hasUniform("u_campos")) s.setUniformf("u_campos", fromX, fromY);
        if(s.hasUniform("u_view")) s.setUniformf("u_view", left, low);
        if(s.hasUniform("u_grain")) s.setUniformf("u_grain", grainX, grainY);
        // units in the way of the light (UnitShades)
        boolean shaded = unitsShading();
        set(s, "u_unitsOn", shaded ? 1f : 0f);
        if(shaded){
            unitShades.texture().bind(1);
            (lightMask != null ? lightMask : scene.getTexture()).bind(0);
            set(s, "u_unitMask", 1);
            set(s, "u_unitTop", unitShades.top());
            // how much of the light a unit takes away where it is in the way: 1 = all of it
            set(s, "u_unitDepth", Math.min(Math.max(ShaderMod.percent(ShaderMod.lightsUnitsDepth, 65), 0f), 1f));
        }
        set(s, "u_masked", lightMask != null && !lightOpen ? 1f : 0f);
        // how far behind a point on a block its light is looked up (mshaders-light.frag): a little over two
        // pixels of this picture - one for its smoothing, one for its stretching - and no more than a third of a tile
        set(s, "u_back", Math.min(2.25f * Core.camera.width / Math.max(raw.getWidth(), 1), 2.4f));
        set(s, "u_own", lightMaskOwn ? 1f : 0f);
        set(s, "u_mode", lightMode);
        set(s, "u_nearBound", Core.settings.getBool("mshaders-test-nonearbound", false) ? 0f : 1f);
        sendLights(s, squared ? squareCount : Math.min(lightCount, lightLimit()));
    }

    /** The lights of the list left out of the square being drawn (blitByLights). */
    private final arc.struct.IntSeq droppedHere = new arc.struct.IntSeq();
    /** The light pass is run while the frame's queue is played back (lampLight): the sprite batch is sorting. */
    private boolean lightsInFrame;

    /**
     * The lights left out of a full square, as plain glows (no blocks in their way) into what is being drawn, within the
     * square's scissor - the same glow paintPlain gives a light left out of the frame's list.
     */
    private void paintDropped(){
        if(plainRegion == null || Core.settings.getBool("mshaders-test-noplain", false)) return;
        Draw.flush();
        if(lightsInFrame) Draw.sort(false);
        Blending previous = Draw.getBlend();
        Draw.blend(addBlend);
        for(int j = 0; j < droppedHere.size; j++){
            int k = droppedHere.get(j) * 4;
            float r = lightData[k + 2], code = lightColors[k + 3];
            float high = code >= 1000f ? (code - 1000f) % 100f : 0f;
            float a = Math.min(lightData[k + 3], 1f) * (high > 0f ? r / (r + high) : 1f), reach = high > 0f ? (float)Math.sqrt(r * r + 2f * r * high) : r;
            Draw.color(lightColors[k] * a, lightColors[k + 1] * a, lightColors[k + 2] * a, 0f);
            Draw.rect(plainRegion, lightData[k], lightData[k + 1], reach * 2f, reach * 2f);
        }
        Draw.color();
        Draw.flush();
        Draw.blend(previous);
        if(lightsInFrame) Draw.sort(true);
        // (the squares are drawn without blending)
        Blending.disabled.apply();
    }

    /** How strong a light that is not a lamp is in the night's lamp map (dimForNight). */
    static float nightGlow(){
        // (hidden, for trying strengths: mshaders-test-nightglow, percent)
        return Core.settings.getInt("mshaders-test-nightglow", 10) / 100f;
    }
    private final FloatSeq dimmed = new FloatSeq(), dimmedPicked = new FloatSeq();

    /** on: every recorded light but a lamp's own made weaker (nightGlow), its strength kept to put back; off: put back. */
    private void dimForNight(boolean on){
        if(tap == null) return;
        float[] d = tap.data.items;
        if(!on){
            for(int k = 0; k + 1 < dimmed.size; k += 2) d[(int)dimmed.items[k] * LightTap.stride + 6] = dimmed.items[k + 1];
            dimmed.clear();
            for(int k = 0; k + 1 < dimmedPicked.size; k += 2) lightData[(int)dimmedPicked.items[k] + 3] = dimmedPicked.items[k + 1];
            dimmedPicked.clear();
            return;
        }
        dimmed.clear();
        float nightGlow = nightGlow();
        int n = tap.data.size / LightTap.stride;
        for(int i = 0; i < n; i++){
            int o = i * LightTap.stride;
            if(isLamp(d[o], d[o + 1])) continue;
            dimmed.add(i, d[o + 6]);
            d[o + 6] *= nightGlow;
        }
        if(Core.settings.getBool("mshaders-test-nightlog", false) && Core.graphics.getFrameId() % 120 == 0){
            int lamps = 0;
            for(int i = 0; i < n; i++) if(isLamp(d[i * LightTap.stride], d[i * LightTap.stride + 1])) lamps++;
            Log.info("[mshaders] night lamp map: lights @, lamps @, ground @, picked @, air @", n, lamps, tap.ground.size / LightTap.groundStride, lightCount, airCount);
        }
        // (and the lights already picked for the light shader: their strength was copied when they were picked)
        dimmedPicked.clear();
        for(int i = 0; i < lightCount; i++){
            int k = i * 4;
            if(isLamp(lightData[k], lightData[k + 1])) continue;
            dimmedPicked.add(k, lightData[k + 3]);
            lightData[k + 3] *= nightGlow;
        }
    }

    private static boolean isLamp(float x, float y){
        mindustry.gen.Building b = Vars.world.buildWorld(x, y);
        return b instanceof mindustry.world.blocks.power.LightBlock.LightBuild && Math.abs(b.x - x) < 0.01f && Math.abs(b.y - y) < 0.01f;
    }

    private void lightPass(FrameBuffer target, int w, int h, int mode){
        Clock.begin(mode == 1 ? "aim" : lightOpen ? "light-air" : mode == 3 ? "light-near" : "light");
        lightMode = mode;
        rawLight(w, h, mode);
        Clock.begin("blur");
        target.resize(w, h);
        target.begin(Color.clear);
        Draw.blit(raw.getTexture(), blurShader);
        target.end();
        Clock.end();
        Clock.end();
    }

    /**
     * Bright maps: the lights in view that got no place under the light limit (pickLights), painted into the light
     * picture as plain glows - with the same colour, strength and fall-off as the light shader gives them, only not
     * stopped by blocks. Before, they were left out and simply went dark: in a base with more lights than places the
     * weakest lamps had no light at all ("other big maps will not look right"). Dark maps do the same in
     * drawGameLighting.
     * @param inFrame called while the frame's queue is being played back (the sprite batch is sorting)
     */
    private void paintPlain(FrameBuffer target, boolean inFrame){
        plainPainted = 0;
        // (test: mshaders-test-noplain - left out, as before)
        if(tap == null || plainRegion == null || Core.settings.getBool("mshaders-test-noplain", false)) return;
        float[] d = tap.data.items;
        int n = Math.min(tap.data.size / LightTap.stride, scores.length);
        Draw.flush();
        if(inFrame) Draw.sort(false);
        Blending previous = Draw.getBlend();
        target.begin();
        Draw.blend(addBlend);
        for(int i = 0; i < n; i++){
            if(scores[i] < 0f || chosen[i]) continue;
            int o = i * LightTap.stride;
            // a light that hangs in the air (a shield's dome, the glow of a flying unit) as the light shader has it:
            // weaker by r / (r + height), and reaching as far as the slanted distance allows (sqrt(r^2 + 2 r height))
            float r = d[o + 2], high = d[o + 7] > 0f ? Math.min(d[o + 7], 99f) : 0f;
            float a = Math.min(d[o + 6], 1f) * (high > 0f ? r / (r + high) : 1f), reach = high > 0f ? (float)Math.sqrt(r * r + 2f * r * high) : r;
            Draw.color(d[o + 3] * a, d[o + 4] * a, d[o + 5] * a, 0f);
            Draw.rect(plainRegion, d[o], d[o + 1], reach * 2f, reach * 2f);
            plainPainted++;
        }
        // the power lines (LightTap.beams): a band of glow along each line - across it the same fall-off as a round light
        // (the middle column of the round glow), each end rounded off with half of it
        float[] b = tap.beams.items;
        int beams = tap.beams.size / LightTap.beamStride;
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f, hh = Core.camera.height / 2f;
        for(int i = 0; i < beams; i++){
            int o = i * LightTap.beamStride;
            float x = b[o], y = b[o + 1], x2 = b[o + 2], y2 = b[o + 3], half = b[o + 4], a = Math.min(b[o + 8], 1f);
            if(Math.max(x, x2) < cx - hw - half || Math.min(x, x2) > cx + hw + half || Math.max(y, y2) < cy - hh - half || Math.min(y, y2) > cy + hh + half) continue;
            float len = arc.math.Mathf.dst(x, y, x2, y2);
            if(len < 0.01f || !(half > 0f) || !(a > 0f)) continue;
            float angle = arc.math.Angles.angle(x, y, x2, y2), ex = (x2 - x) / len * half / 2f, ey = (y2 - y) / len * half / 2f;
            Draw.color(b[o + 5] * a, b[o + 6] * a, b[o + 7] * a, 0f);
            Draw.rect(beamMiddle, (x + x2) / 2f, (y + y2) / 2f, len, half * 2f, angle);
            Draw.rect(beamEnd, x - ex, y - ey, half, half * 2f, angle);
            Draw.rect(beamEnd, x2 + ex, y2 + ey, half, half * 2f, angle + 180f);
        }
        Draw.color();
        Draw.flush();
        Draw.blend(previous);
        target.end();
        if(inFrame) Draw.sort(true);
        // the passes around this one are drawn without blending
        Blending.disabled.apply();
    }

    /**
     * Bright maps: the glow of the ground (LightTap.ground - slag, magma rock and the like, one light per tile) painted
     * into that light picture, each as a plain round glow, however many there are. Nothing stops this light and it is
     * not counted against the light limit. Where glows overlap the strongest counts, as in the game's own light picture
     * (LightRenderer.draw) - added up, a lake of slag was far brighter than the picture can hold and turned from orange
     * to yellow.
     * @param inFrame called while the frame's queue is being played back (the sprite batch is sorting)
     */
    private void paintGround(FrameBuffer target, boolean inFrame){
        if(tap == null || groundRegion == null) return;
        int n = tap.ground.size / LightTap.groundStride;
        float boost = groundLevel() * groundBoost;
        if(n == 0 || boost <= 0f) return;
        float wide = Math.min((float)Math.sqrt(boost), 2f) * 2f;
        float[] g = tap.ground.items;
        Draw.flush();
        if(inFrame) Draw.sort(false);
        Draw.color();
        target.begin();
        Gl.blendEquationSeparate(Gl.max, Gl.max);
        for(int i = 0; i < n; i++){
            int o = i * LightTap.groundStride;
            float strength = Math.min(g[o + 6] * groundGain * boost, 1f);
            float top = Math.max(g[o + 3], Math.max(g[o + 4], g[o + 5]));
            Draw.color(deep(g[o + 3], top) * strength, deep(g[o + 4], top) * strength, deep(g[o + 5], top) * strength, strength);
            Draw.rect(groundRegion, g[o], g[o + 1], g[o + 2] * wide, g[o + 2] * wide);
        }
        Draw.color();
        target.end();
        Gl.blendEquationSeparate(Gl.funcAdd, Gl.funcAdd);
        if(inFrame) Draw.sort(true);
        // the sprite batch has switched blending on; the passes around this one are drawn without
        Blending.disabled.apply();
    }

    /** The frame's glowing ground by tile (groundIntoNear); and (test) how many of its glows were left out as changing nothing. */
    private final arc.struct.IntIntMap groundAt = new arc.struct.IntIntMap();
    int groundSkipped;

    private static int groundKey(float x, float y){
        return Math.round(x / Vars.tilesize) * 65536 + Math.round(y / Vars.tilesize);
    }

    /** Has the ground glow at o a glow on all eight tiles around it, each at least as wide and as strong? */
    private boolean inGroundField(float[] g, int o){
        float x = g[o], y = g[o + 1];
        for(int dx = -1; dx <= 1; dx++){
            for(int dy = -1; dy <= 1; dy++){
                if(dx == 0 && dy == 0) continue;
                float nx = x + dx * Vars.tilesize, ny = y + dy * Vars.tilesize;
                int j = groundAt.get(groundKey(nx, ny), -1);
                if(j < 0) return false;
                int p = j * LightTap.groundStride;
                if(Math.abs(g[p] - nx) > 0.01f || Math.abs(g[p + 1] - ny) > 0.01f || g[p + 2] < g[o + 2] || g[p + 6] < g[o + 6]) return false;
            }
        }
        return true;
    }

    /**
     * Dark maps: the glow of the ground counts as light for the deepening of the dark too. "How near a light is" (near,
     * the light shader's mode 3) is worked out from the lights with a place only, so a field of slag or a pipe of it far
     * from every lamp was taken as far from light and darkened by half again. Painted in as wide as that pass reaches
     * (2.8 times a light's radius), the strongest counting.
     */
    private void groundIntoNear(){
        if(tap == null || groundRegion == null) return;
        int n = tap.ground.size / LightTap.groundStride;
        float level = groundLevel();
        if(n == 0 || level <= 0f) return;
        float wide = Math.min((float)Math.sqrt(level), 2f) * 2f * 2.8f;
        float[] g = tap.ground.items;
        Draw.flush();
        Draw.sort(false);
        Draw.color();
        boolean skip = !Core.settings.getBool("mshaders-test-allground", false);
        if(skip){
            groundAt.clear();
            for(int i = 0; i < n; i++){
                int o = i * LightTap.groundStride;
                groundAt.put(groundKey(g[o], g[o + 1]), i);
            }
        }
        near.begin();
        Gl.blendEquationSeparate(Gl.max, Gl.max);
        for(int i = 0; i < n; i++){
            int o = i * LightTap.groundStride;
            // A glow inside a field of glowing ground changes nothing here: the glows are put together by the largest,
            // and each of its eight neighbours glows at least as strongly and as wide. Every point further than about
            // 5.7 units from its middle is nearer the middle of one of them (they are 8 units away, one every 45
            // degrees); every point nearer than that lies within 14 units of a neighbour, inside the full middle of
            // that one's glow (0.2 of the radius, here kept to 0.18) once the glow is wide enough. A lake of slag
            // was hundreds of these, each 2.8 times as wide as the glow itself - painted over each other for nothing.
            // Only every other tile both ways may be left out, so the neighbours this leans on are always drawn (left
            // out side by side, a whole lake leaned on glows that were not there either, and its middle went dark).
            if(skip && (Math.round(g[o] / Vars.tilesize) & 1) == 0 && (Math.round(g[o + 1] / Vars.tilesize) & 1) == 0 && g[o + 2] * wide * 0.5f * 0.18f >= 14f && inGroundField(g, o)){
                groundSkipped++;
                continue;
            }
            float v = Math.min(g[o + 6] * level * 2.5f, 1f);
            Draw.color(v, v, v, v);
            Draw.rect(groundRegion, g[o], g[o + 1], g[o + 2] * wide, g[o + 2] * wide);
        }
        Draw.flush();
        Draw.color();
        near.end();
        Gl.blendEquationSeparate(Gl.funcAdd, Gl.funcAdd);
        Draw.sort(true);
        Blending.disabled.apply();
    }

    /**
     * Dark maps: stands in for LightRenderer.draw() (graphics/LightRenderer.java:190-223) and makes the same kind of
     * picture - rgb = light colour, alpha = amount of light - which Shaders.light then lays over the world with the map's
     * ambient darkness. The difference: the round lights go through mshaders-light.frag, where blocks stop them.
     * Beams, sprite-shaped and custom lights (extras), and round lights beyond the light limit, are drawn the game's
     * way on top, so no light is lost; those are not stopped by blocks.
     * Called at Layer.light from inside the frame, like the original.
     */
    void drawGameLighting(arc.struct.Seq<Runnable> extras){
        if(!Vars.enableLight || tap == null) return;
        if(circleRegion == null) circleRegion = Core.atlas.find("circle-shadow");
        pickLightMask();
        pickLights();

        int w = lightSize(Core.graphics.getWidth()), h = lightSize(Core.graphics.getHeight());
        Draw.flush();
        Blending.disabled.apply();
        // deepening the dark: how near the lights are, with a much wider reach than the light itself
        boolean deepen = Core.settings.getInt(ShaderMod.darkDepth, 50) > 0;
        if(deepen){
            lightPass(near, w, h, 3);
            groundIntoNear();
            ShieldField.drawNear(near);
        }
        rawLight(w, h, 2);
        gameLight.resize(w, h);
        Draw.color();
        gameLight.begin(Color.clear);
        Draw.sort(false);

        Blending.disabled.apply();
        Draw.blit(raw.getTexture(), blurShader);

        // as in the original: colours blend normally, the amount of light is the largest of all lights
        Gl.blendEquationSeparate(Gl.funcAdd, Gl.max);
        Blending.normal.apply();
        // the glow of the ground (slag, magma rock, ...), one light per tile: all of them, the way the game draws them -
        // at 100% of the "glowing ground" setting as strong and wide as the game has them, else more or less; the colour deeper (deep).
        // Before the beams and the other lights below: where one of those shines, the colour of the light is its own,
        // not that of the ground under it (drawn last, a field of hot rock gave every beam above it its orange).
        float level = groundLevel(), wide = Math.min((float)Math.sqrt(level), 2f) * 2f;
        float[] g = tap.ground.items;
        int grounds = level > 0f ? tap.ground.size / LightTap.groundStride : 0;
        for(int i = 0; i < grounds; i++){
            int o = i * LightTap.groundStride;
            // the colour as the game reports it: not made deeper here (deep) - on a dark map the colour of the light is
            // laid on what it lights by mshaders-tint.frag, which since it reads the ground's glow right gives it its full
            // hue; deepened as well, slag's glow came out red instead of orange ("isn't it far too red?")
            Draw.color(Color.toFloatBits(g[o + 3], g[o + 4], g[o + 5], Math.min(g[o + 6] * level, 1f)));
            Draw.rect(circleRegion, g[o], g[o + 1], g[o + 2] * wide, g[o + 2] * wide);
        }
        Draw.color();
        ShieldField.lightTarget = gameLight;
        for(Runnable run : extras){
            run.run();
        }
        ShieldField.lightTarget = null;
        float[] d = tap.data.items;
        int n = tap.data.size / LightTap.stride;
        for(int i = 0; i < n; i++){
            if(scores[i] < 0f || chosen[i]) continue;
            int o = i * LightTap.stride;
            Draw.color(Color.toFloatBits(d[o + 3], d[o + 4], d[o + 5], d[o + 6]));
            Draw.rect(circleRegion, d[o], d[o + 1], d[o + 2] * 2f, d[o + 2] * 2f);
        }
        Draw.reset();
        Draw.sort(true);
        gameLight.end();
        Gl.blendEquationSeparate(Gl.funcAdd, Gl.funcAdd);

        // what is in the air is above the blocks: the shade a wall throws on the ground does not lie on it
        lit = liftAir(gameLight, w, h, 2);
        // what the lighting below expects (the state the light picture was left in)
        Blending.normal.apply();
        Draw.color();
        // the colour of the light onto what it lights (the game's lighting below only takes darkness away)
        if(Core.settings.getInt(ShaderMod.lightsColor, 100) > 0){
            tintBlend.apply();
            Draw.blit(lit.getTexture(), tintShader);
            Blending.normal.apply();
        }
        Shaders.light.ambient.set(Vars.state.rules.ambientLight);
        lit.blit(Shaders.light);
        // the less light, the darker: black over what is far from every light (same blending as the line above)
        if(deepen) Draw.blit(near.getTexture(), deepShader);
        gameLit = true;
    }

    /**
     * Dark maps: the light picture (gameLight) is a picture of the ground - behind a wall that stops a light the ground
     * is dark. The game lays that picture over everything, the units in the air too, so the shade of a wall lay ON a
     * unit flying over it: black bars across the unit, most of all from its own glow, which every wall under it shades.
     * A unit in the air is above the blocks. So: the shapes of the units in the air are in a picture of their own
     * (unitCover), the same lights are worked out once more with nothing in their way, and inside those shapes the
     * light picture takes that light instead (mshaders-air.frag). The same on bright maps, where the light picture is
     * what the lamps add (mode 0): there a wall between lamp and unit left the unit without the lamp's light.
     * @param base the light picture, mode: what kind it is (the light shader's mode: 0 bright maps, 2 dark maps)
     * @return the picture to light this frame with: base itself while nothing is in the air
     */
    private FrameBuffer liftAir(FrameBuffer base, int w, int h, int mode){
        if(airFrame != Core.graphics.getFrameId() || airCount == 0) return base;
        Blending.disabled.apply();
        lightOpen = true;
        lightPass(open, w, h, mode);
        if(mode == 0) paintPlain(open, false);
        lightOpen = false;
        airBase = base;
        airPlain = mode == 0;
        airLit.resize(scene.getWidth(), scene.getHeight());
        airLit.begin(Color.clear);
        Draw.blit(base.getTexture(), airShader);
        airLit.end();
        return airLit;
    }

    /**
     * Where the units are, once all of them are drawn (right after the flying units' layer):
     *   - the shapes of the units in the air, in a picture of their own (air), for liftAir;
     *   - every unit laid over the picture of the mapped surfaces (normals), whose cover tells the glint at the end of
     *     the frame "nothing to guess here". That glint is meant for blocks without a map: it goes by the tiles blocks
     *     stand on, natural walls among them, and reads light and dark tones as faces. A unit flying over those tiles
     *     got it too - its plates glittered whenever it crossed a wall - and where the walls' shadows took the glint
     *     away, the shape of those shadows showed on the unit.
     */
    private void unitCover(){
        if(!capturing) return;
        long frame = Core.graphics.getFrameId();
        float cw = Core.camera.width, ch = Core.camera.height, margin = 64f;
        float x = Core.camera.position.x - cw / 2f - margin, y = Core.camera.position.y - ch / 2f - margin;
        // Looked first: with no unit there, neither picture is made. (Empty, they said the same as not being there at
        // all - but making them took the drawing out of the frame and back twice, with a whole screen cleared each time.)
        unitsSeen = airSeen = 0;
        Groups.unit.intersect(x, y, cw + margin * 2f, ch + margin * 2f, seeUnit);
        airCount = 0;
        airFrame = frame;
        boolean covering = wantGlint && unitsSeen > 0;
        if(airSeen == 0 && !covering) return;
        Draw.flush();
        Blending previous = Draw.getBlend();
        Draw.sort(false);
        Draw.color();
        // the shape alone: every pixel of the sprite white
        Draw.mixcol(Color.white, 1f);
        if(airSeen > 0){
            Draw.blend(mirrorBlend);
            air.resize(scene.getWidth(), scene.getHeight());
            air.begin(Color.clear);
            Groups.unit.intersect(x, y, cw + margin * 2f, ch + margin * 2f, airUnit);
            Draw.flush();
            air.end();
        }
        if(covering){
            Draw.blend(coverBlend);
            normals.resize(scene.getWidth(), scene.getHeight());
            // over this frame's surfaces if there are any, else on an empty picture
            if(normalsFrame == frame) normals.begin();
            else normals.begin(Color.clear);
            Groups.unit.intersect(x, y, cw + margin * 2f, ch + margin * 2f, coverUnit);
            Draw.flush();
            normals.end();
            coverFrame = frame;
        }
        Draw.mixcol();
        Draw.color();
        Draw.blend(previous);
        Draw.sort(true);
        // back to what the frame expects (see copyScene)
        Blending.normal.apply();
    }

    /** A unit in the air, as its shape: the layer rule of the game (UnitType.draw) - off the ground by more than half. */
    private void airUnit(Unit unit){
        if(unit.elevation <= 0.5f) return;
        TextureRegion icon = unit.type.fullIcon;
        if(icon == null || !icon.found() || !unit.isValid() || unit.inFogTo(Vars.player.team())) return;
        Draw.rect(icon, unit.x, unit.y, unit.rotation - 90f);
        airCount++;
    }

    /** Any unit, as its shape. */
    private void coverUnit(Unit unit){
        TextureRegion icon = unit.type.fullIcon;
        if(icon == null || !icon.found() || !unit.isValid() || unit.inFogTo(Vars.player.team())) return;
        // red 1; green = 0.86 + 0.14 * how large the unit is (a block of three tiles and up = 1): the drops running down
        // it are drawn that much smaller ("make the drops as small as the unit"); blue = 0.5 + half of how still it is
        // (Wetness.unitStill): rain runs down a unit that has kept still a while. (mshaders-post.frag: red near 1
        // together with green above 0.85 is no normal, so a unit is told apart.)
        Draw.mixcol(Tmp.c3.set(1f, 0.86f + 0.14f * arc.math.Mathf.clamp(unit.hitSize / 24f, 0.25f, 1f), 0.5f + 0.5f * Wetness.unitStill(unit), 1f), 1f);
        Draw.rect(icon, unit.x, unit.y, unit.rotation - 90f);
    }

    /** How many lights of each group (LightTap.shot, base: 0, 1) pickLights has taken, how many were in view, how many places each had. */
    private final int[] placed = new int[2];
    private final int[] seen = new int[2], room = new int[2];
    private final long[] cut = new long[2];
    /**
     * The order of the lights in view: the score (its float bits, which sort as the float for numbers of one sign) in
     * the upper half, a hash of where the light is in the lower - no two lights in different places tie, and the order
     * does not depend on the order the lights were reported in.
     */
    private long[] order = new long[0], cutOrder = new long[0];
    private boolean onePool, oldPick;
    /**
     * A swarm in view: more lights of units than SWARM_ON (until fewer than SWARM_OFF). The frame then takes only the
     * setting's worth of lights, as on a phone (frameLights); the rest are painted as plain glows. A swarm's lights
     * all sit in one bunch, so nearly every square they reach is full and cut up - measured with 300 zeniths fighting
     * at 1920x1080: about 90 frames a second at twice the setting, 330 at the setting. Among a few hundred units the
     * shadow of each one's own glow is not something anyone picks out. (test key mshaders-test-noswarm: never)
     */
    static final int SWARM_ON = 96, SWARM_OFF = 64;
    private boolean swarm;
    /** The lights a frame takes when they are put into groups: moves to frameLights a few at a time (pickLights). */
    private float groupPlaces;
    private long limitFrame = -1;
    private int frameLimit, placesFor;
    /** Where the lights stood that had a place in the frame before (pickLights runs more than once a frame: the last). */
    private arc.struct.IntSet shownLast = new arc.struct.IntSet(), shownThis = new arc.struct.IntSet();
    private long shownFrame = -1;
    /** How much stronger a light counts for keeping the place it had in the frame before. */
    private static final float keepPlace = 1.15f;

    /** The group of a recorded light: 0 = shots and effects, 1 = the base (LightTap.shot, base). */
    private int groupOf(float[] d, int i){
        return onePool ? 1 : Math.round(d[i * LightTap.stride + 8]);
    }

    /**
     * A number for where a light is. Mixed, not x * 31 + y: that is linear, and two lights a fixed step apart on the
     * tile grid ((600, 600) and (592, 848)) got the same number - and, as strong as each other, tied again.
     */
    private int placeOf(float[] d, int o){
        // (a unit's light, or a group of them, by what gives it: LightTap.stableId)
        if(tap != null){
            int s = tap.stableId(d[o], d[o + 1]);
            if(s != 0) return s;
        }
        int h = mix(Float.floatToIntBits(d[o]));
        return mix(h + Float.floatToIntBits(d[o + 1]));
    }

    /** murmur3's finalizer: every bit of the input moves every bit of the output. */
    private static int mix(int h){
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return h;
    }

    // test (mshaders-test-lightlog): how often a light of the base that had a place loses it the very next frame
    private arc.struct.IntSet shownBefore = new arc.struct.IntSet(), shownNow = new arc.struct.IntSet();
    private long blinkFrame = -1;
    private int blinks, back, blinkFrames;
    private final arc.struct.IntIntMap lostAt = new arc.struct.IntIntMap();

    private void countBlinks(float[] d, int n){
        long frame = Core.graphics.getFrameId();
        if(frame == blinkFrame || !Core.settings.getBool("mshaders-test-lightlog", false)) return;
        blinkFrame = frame;
        shownNow.clear();
        for(int i = 0; i < n; i++){
            int o = i * LightTap.stride;
            if(scores[i] >= 0f && d[o + 8] > 0.5f && chosen[i]){
                int key = placeOf(d, o);
                shownNow.add(key);
                // back within half a second of losing its place: a blink
                if(lostAt.containsKey(key)){
                    if(frame - lostAt.get(key, 0) <= 30) back++;
                    lostAt.remove(key, 0);
                }
            }
        }
        // a spot with a light in view of which none has a place now, though one had in the frame before
        for(int i = 0; i < n; i++){
            int o = i * LightTap.stride;
            if(scores[i] < 0f || d[o + 8] < 0.5f || chosen[i]) continue;
            int key = placeOf(d, o);
            if(shownBefore.contains(key) && !shownNow.contains(key) && !lostAt.containsKey(key)){
                blinks++;
                lostAt.put(key, (int)frame);
            }
        }
        var t = shownBefore;
        shownBefore = shownNow;
        shownNow = t;
        if(++blinkFrames >= 60){
            Log.info("[mshaders] lights: base @ of @ in view, shots @ of @, painted plain @ + power lines @, base lights that lost their place: @, that came back within 30 frames: @ (in @ frames)",
                placed[1], seen[1], placed[0], seen[0], plainPainted, tap.beams.size / LightTap.beamStride, blinks, back, blinkFrames);
            blinks = back = blinkFrames = 0;
            if(lostAt.size > 4000) lostAt.clear();
        }
    }

    /**
     * The threshold for one group of lights (1 = the base, 0 = shots): the order of the room-th strongest of the lights
     * of that group in view; -1 (below every light) if they all fit.
     */
    private long cutOf(float[] d, int n, int group, int count, int room){
        if(count <= room) return -1L;
        if(room <= 0) return Long.MAX_VALUE;
        if(cutOrder.length < count) cutOrder = new long[count * 2];
        int m = 0;
        for(int i = 0; i < n; i++){
            if(scores[i] >= 0f && groupOf(d, i) == group) cutOrder[m++] = order[i];
        }
        java.util.Arrays.sort(cutOrder, 0, m);
        return m <= room ? -1L : cutOrder[m - room];
    }

    /** Lights picked this time (indices into tap.data), their rank keys, and the order to write them in. */
    private int[] picked = new int[64], slotOf = new int[64], sortTemp = new int[64];
    private long[] rankOrder = new long[64];

    /**
     * How many lights a frame takes at most. The shaders take a list of at most shaderLights a draw - but every pass
     * that goes through the list is drawn square by square, each square with only the lights that reach it
     * (blitByLights). So the limit is one of a square, not of the frame: the light limit setting is now the most a
     * square takes. On a PC a frame takes twice the setting; on a phone, as before, the setting (a frame's worth of
     * lights, each walked to through the blocks, is the slowest step there). Lights beyond are painted plain
     * (paintPlain, drawGameLighting).
     * Twice, not more: every pixel of a square goes through every light of the square. At eight times the setting
     * (2048 with 256), a big lit base zoomed out on a dark map had two hundred lights a square and ran at 8 fps ("now the
     * graphics card can't take it - Mindustry at 100% GPU"); measured on such a base (the engage save, 1900 lit
     * buildings, 2560x1009, dark): twice costs what the old frame limit did (25.8 against 24-25 ms a frame), four times
     * 10 ms more.
     * A setting below 64 stays what it was, the most a frame takes: it is there to make the lights cheaper, and with 16
     * a square the squares were cut up hundreds of times a frame - half the frames per second of before.
     * (test: mshaders-test-framecap - the frame takes only the setting's worth, as before; mshaders-test-framemul - how
     * many times the setting)
     */
    private int frameLights(){
        int limit = lightLimit();
        if(onePool || Vars.mobile || limit < 64 || swarm || Core.settings.getBool("mshaders-test-framecap", false)) return limit;
        return Math.min(limit * Math.max(Core.settings.getInt("mshaders-test-framemul", 2), 1), 2048);
    }

    private void ensureLights(int count){
        if(lightData.length >= count * 4) return;
        lightData = new float[count * 8];
        lightColors = new float[count * 8];
        lightSpread = new float[count * 2];
    }

    /** slotOf[0 .. count) sorted so that rankOrder[slotOf[s]] goes from the largest down (a merge sort: no boxing, stable). */
    private void sortByRank(int count){
        if(sortTemp.length < count) sortTemp = new int[count * 2];
        int[] a = slotOf, b = sortTemp;
        for(int width = 1; width < count; width *= 2){
            for(int lo = 0; lo < count; lo += width * 2){
                int mid = Math.min(lo + width, count), hi = Math.min(lo + width * 2, count), i = lo, j = mid, k = lo;
                while(i < mid && j < hi) b[k++] = rankOrder[a[i]] >= rankOrder[a[j]] ? a[i++] : a[j++];
                while(i < mid) b[k++] = a[i++];
                while(j < hi) b[k++] = a[j++];
            }
            int[] t = a;
            a = b;
            b = t;
        }
        if(a != slotOf) System.arraycopy(a, 0, slotOf, 0, count);
    }

    /**
     * Copies the recorded lights that reach the screen into the shader arrays; if there are too many, the strongest
     * stay - the lights of the base and those of shots each in places of their own.
     */
    /**
     * The strongest lights of the frame's list (strongest first, as pickLights leaves it - the last frame's when this
     * frame's is not made yet), for the glints they throw on the glass of pipes and tanks (Glass.java): per light
     * x, y, radius, opacity into pos and r, g, b, 0 into col.
     * @return how many were copied
     */
    int strongLights(float[] pos, float[] col, int max){
        int n = Math.min(Math.min(lightCount, max), Math.min(pos.length, col.length) / 4);
        if(lightData == null || lightColors == null) return 0;
        for(int i = 0; i < n; i++){
            int k = i * 4;
            pos[k] = lightData[k];
            pos[k + 1] = lightData[k + 1];
            pos[k + 2] = lightData[k + 2];
            pos[k + 3] = lightData[k + 3];
            col[k] = lightColors[k];
            col[k + 1] = lightColors[k + 1];
            col[k + 2] = lightColors[k + 2];
            col[k + 3] = 0f;
        }
        return n;
    }

    private void pickLights(){
        // (test: the lights chosen the way they were before: one pool, the old order)
        oldPick = Core.settings.getBool("mshaders-test-oldpick", false);
        onePool = oldPick;
        long frame = Core.graphics.getFrameId();
        if(frame != shownFrame){
            shownFrame = frame;
            var t = shownLast;
            shownLast = shownThis;
            shownThis = t;
            var c = cutLast;
            cutLast = cutThis;
            cutThis = c;
            cutThis.clear();
        }
        float cx = Core.camera.position.x, cy = Core.camera.position.y, hw = Core.camera.width / 2f, hh = Core.camera.height / 2f;
        // lights of shots and effects that went out this frame fade instead (LightTap.afterglow)
        if(!Core.settings.getBool("mshaders-test-noafterglow", false)) tap.afterglow();
        // a crowd of shot lights (a swarm's missiles): glow only (LightTap.plainShots)
        tap.plainShots(cx, cy, hw, hh);
        // more lights of the base and units in view than places for them: the units packed together as one light each
        {
            // (by the units' lights in view the frame before: mergeUnits counts them)
            int unitsSeen = tap.mergeUnitsSeen;
            if(frame != limitFrame) swarm = !Core.settings.getBool("mshaders-test-noswarm", false) && (swarm ? unitsSeen >= SWARM_OFF : unitsSeen > SWARM_ON);
            clustered = LightClusters.on();
            int limit = frameLights();
            if(!clustered) groupPlaces = 0f;
            else{
                // (in groups: not all at once when a swarm comes or goes - half of the base would be regrouped in one frame)
                // (at once when the setting changes, or the menu's scene gives way to the game)
                int setting = lightLimit();
                if(groupPlaces <= 0f || placesFor != setting) groupPlaces = limit;
                else if(frame != limitFrame) groupPlaces = arc.math.Mathf.approach(groupPlaces, limit, 0.75f * setting * Math.min(Core.graphics.getDeltaTime(), 0.1f));
                placesFor = setting;
                limit = Math.round(groupPlaces);
            }
            limitFrame = frame;
            frameLimit = limit;
            if(clustered){
                // all the lights in view as groups, no more than a frame takes (LightClusters): none painted plain
                // (as many as without groups - on a PC twice the light limit, which is that of a square; measured on a
                // big base at 1920x1080 it costs next to nothing, and the more groups the less there is to regroup)
                clusters.run(tap, limit, onePool ? limit : limit - limit / 8, cx, cy, hw, hh);
            }else tap.mergeUnits(onePool ? limit : limit - limit / 8, cx, cy, hw, hh);
        }
        float[] d = tap.data.items;
        int n = tap.data.size / LightTap.stride;
        if(scores.length < n || order.length < n){
            scores = new float[n * 2];
            chosen = new boolean[n * 2];
            order = new long[n * 2];
        }
        for(int g = 0; g < 2; g++) placed[g] = seen[g] = 0;
        plainRecorded = 0;
        for(int i = 0; i < n; i++) if(d[i * LightTap.stride + 8] > 1.5f) plainRecorded++;
        for(int i = 0; i < n; i++){
            int o = i * LightTap.stride;
            float r = d[o + 2];
            // lights just outside the view still count: their light, and for the deepening their wider surroundings
            float reach = r * 2.8f;
            boolean inView = Math.abs(d[o] - cx) < hw + reach && Math.abs(d[o + 1] - cy) < hh + reach;
            if(!inView){
                scores[i] = -1f;
                continue;
            }
            // Lights of the same strength - a base full of the same block, the glow along every power line - are told
            // apart by where they are (taken in the order they were reported, which changes from frame to frame, the
            // ones at the limit got in and out by turns, and blinked). That was once a hair added to the score, too
            // small for a float to hold: in a big base hundreds of lights along the power lines still tied, and a few
            // of them blinked every frame. Now the place decides whenever the scores are equal.
            // A light that had a place in the frame before keeps it against one only a little stronger: the light of
            // a working block grows and falls a little, and one at the limit went off and on with it.
            int place = placeOf(d, o);
            if(oldPick){
                // (test: the choice as it was - a hair of the place added to the score, ties in the order reported)
                int h = ((int)d[o] * 73856093) ^ ((int)d[o + 1] * 19349663);
                h ^= h >>> 13;
                h *= 0x5bd1e995;
                scores[i] = r * d[o + 6] * (1f + 0.0002f * (((h >>> 8) & 0xffff) / 65535f));
                order[i] = (long)Float.floatToIntBits(scores[i]) << 32;
            }else{
                float score = r * d[o + 6] * (shownLast.contains(place) ? keepPlace : 1f);
                scores[i] = score;
                order[i] = ((long)Float.floatToIntBits(score) << 32) | (place & 0xffffffffL);
            }
            // (a light the game reported with no number for its strength (NaN) takes no place and is not counted)
            if(!(scores[i] >= 0f)) scores[i] = -1f;
            // (plain glow - LightTap.addPlain - takes no place: left unchosen, it is painted plain)
            else if(groupOf(d, i) < 2) seen[groupOf(d, i)]++;
        }
        // The places are shared out between the groups, and the base gets the same number of places whether anything
        // is firing or not: at most all but an eighth of the limit. In one pool, by strength, a shot's light is often
        // stronger than a lamp's - in a base with more lights than places every volley pushed the weakest lamps out and
        // they came back after it, so the lights of the base blinked with the shooting ("every time a gun fires the
        // lights of the buildings go off and on again"). The share is kept even with nothing firing; else the first shot
        // would take it back. (Lights left without a place are not lost: they are painted as plain round glows, not
        // stopped by blocks - paintPlain, and drawGameLighting on dark maps. Power lines are not among them at all:
        // LightTap.beams.)
        // (in groups they are shared out already, the ones fading out included: LightClusters)
        int limit = frameLimit, share = onePool || clustered ? limit : limit - limit / 8;
        room[1] = Math.min(seen[1], share);
        room[0] = Math.min(seen[0], limit - room[1]);
        for(int g = 0; g < 2; g++) cut[g] = cutOf(d, n, g, seen[g], room[g]);
        // Two rounds a group: every light above the threshold, then the ones exactly at it (the same place and
        // strength twice: two lights reported on one spot) until the places are used up.
        shownThis.clear();
        for(int i = 0; i < n; i++) chosen[i] = false;
        int taken = 0;
        for(int pass = 0; pass < 4; pass++){
            int group = pass < 2 ? 1 : 0, round = pass % 2;
            for(int i = 0; i < n && placed[group] < room[group]; i++){
                if(chosen[i] || scores[i] < 0f || groupOf(d, i) != group) continue;
                if(round == 0 ? order[i] <= cut[group] : order[i] != cut[group]) continue;
                chosen[i] = true;
                placed[group]++;
                shownThis.add(placeOf(d, i * LightTap.stride));
                if(picked.length <= taken) picked = java.util.Arrays.copyOf(picked, Math.max(taken * 2, 64));
                picked[taken++] = i;
            }
        }
        // The list goes strongest first - the base's lights, then the shots', each from strongest to weakest - so that
        // where a square of a pass has room for fewer than reach it (blitByLights), the weakest are the ones left out.
        // (The order of the frame's lights was the order they were reported in.)
        if(rankOrder.length < taken) rankOrder = new long[taken * 2];
        if(slotOf.length < taken) slotOf = new int[taken * 2];
        for(int t = 0; t < taken; t++){
            int i = picked[t];
            // the base's above every shot's: the group in a bit above the order (orders are below 2^63; shifted, below 2^61)
            // a light that got no place in a square still too full last frame ranks a little lower (blitByLights, cutThis):
            // one of about the same strength that had the place keeps it
            float s = scores[i] / (cutLast.contains(placeOf(d, i * LightTap.stride)) ? keepPlace : 1f);
            rankOrder[t] = ((((long)Float.floatToIntBits(s) << 32) | (order[i] & 0xffffffffL)) >>> 2) | (groupOf(d, i) == 1 ? 1L << 62 : 0L);
        }
        for(int t = 0; t < taken; t++) slotOf[t] = t;
        sortByRank(taken);
        ensureLights(taken);
        if(slotPlace.length < taken) slotPlace = new int[taken * 2];
        lightCount = 0;
        for(int s = 0; s < taken; s++){
            int i = picked[slotOf[s]];
            {
                int o = i * LightTap.stride, k = lightCount * 4;
                slotPlace[lightCount] = placeOf(d, o);
                lightData[k] = d[o];
                lightData[k + 1] = d[o + 1];
                lightData[k + 2] = d[o + 2];
                lightData[k + 3] = d[o + 6];
                lightColors[k] = d[o + 3];
                lightColors[k + 1] = d[o + 4];
                lightColors[k + 2] = d[o + 5];
                // what the light sits in; for the glow of a flying unit, how high it hangs instead (1000 + world units)
                // a light in the air: 1000 + its height (below 100) + 100 * the radius of the unit it hangs on (whole units)
                int cl = clustered ? i - clusters.first : -1;
                lightSpread[lightCount] = cl >= 0 && cl < clusters.spreads.size ? clusters.spreads.get(cl) : 0f;
                float code = cl >= 0 && cl < clusters.codes.size && !Float.isNaN(clusters.codes.get(cl)) ? clusters.codes.get(cl) : d[o + 7] > 0f ? 1000f + Math.min(d[o + 7], 99f) + 100f * Math.min((float)Math.floor(tap.unitRadiusAt(d[o], d[o + 1])), 80f) : lampCode(d[o], d[o + 1]);
                // a light that sits on a unit: minus the radius of that unit, which then is not in the way of its own light (mshaders-light.frag, unitsOpen)
                if(code == 0f) code = -tap.unitRadiusAt(d[o], d[o + 1]);
                lightColors[k + 3] = code;
                lightCount++;
            }
        }
        // the list goes the base's lights first: where the shots' begin (blitByLights)
        baseInList = placed[1];
        countBlinks(d, n);
    }

    /**
     * What a light sits in, for the light shader (mshaders-light.frag, reach): the distance from the light inside which
     * blocks belong to its own building - half the building's diagonal, so the whole of it lets its own light out -
     * plus 100 if that building is a core, whose light also passes through the blocks that touch it.
     * 0 when the light is not in a building (a unit, a shot).
     */
    static float lampCode(float x, float y){
        mindustry.gen.Building build = Vars.world.buildWorld(x, y);
        if(build == null) return 0f;
        // half the side of the building, in tiles: the light shader lets its own light out of that square only (as a
        // circle of at least 2.2 tiles it also took in half the blocks beside it - a turret set by a smelter cast only a
        // thin stick of a shadow from the smelter's light: "the shadow comes out like a chopstick")
        float own = Math.min(build.block.size * 0.5f, 99f);
        return own + (build.block instanceof mindustry.world.blocks.storage.CoreBlock ? 100f : 0f);
    }

    private void setCamera(Shader s){
        if(s.hasUniform("u_campos")) s.setUniformf("u_campos", Core.camera.position.x - Core.camera.width / 2f, Core.camera.position.y - Core.camera.height / 2f);
        if(s.hasUniform("u_resolution")) s.setUniformf("u_resolution", Core.camera.width, Core.camera.height);
        if(s.hasUniform("u_world")) s.setUniformf("u_world", Vars.world.width() * (float)Vars.tilesize, Vars.world.height() * (float)Vars.tilesize);
    }

    private void applyComposite(Shader s){
        boolean post = on(ShaderMod.postOn);
        set(s, "u_vignette", post ? ShaderMod.percent(ShaderMod.vignette, 35) : 0f);
        set(s, "u_saturation", post ? ShaderMod.percent(ShaderMod.saturation, 115) : 1f);
        set(s, "u_contrast", post ? ShaderMod.percent(ShaderMod.contrast, 108) : 1f);
        set(s, "u_warmth", post ? ShaderMod.percent(ShaderMod.warmth, 15) : 0f);
        // only where the game lays its red haze over the whole picture (EnvRenderers draws it while this bit is set:
        // Erekir, and maps made with its surroundings) - everywhere else the picture is left exactly as it was
        boolean haze = (Vars.state.rules.env & mindustry.world.meta.Env.scorching) != 0;
        set(s, "u_spare", post && haze ? Math.min(Math.max(ShaderMod.percent(ShaderMod.spare, 100), 0f), 1f) : 0f);

        set(s, "u_light", lightReady ? ShaderMod.percent(ShaderMod.lightsStrength, 100) : 0f);
        // the game has drawn its own lights (and darkness) into the picture: a dark map (the spore halo reads lamps off the picture then)
        set(s, "u_gameLit", (tap != null ? tap.gameLighting() : Vars.renderer.lights.enabled()) ? 1f : 0f);
        // (dimmed while sand blows: the sun comes through the dust weaker - Skies.sunThrough)
        set(s, "u_glint", glintReady ? ShaderMod.percent(ShaderMod.glintStrength, 100) * Skies.sunThrough() : 0f);
        set(s, "u_aimed", aimReady ? 1f : 0f);
        // (hidden: the guessed metal shine on sprites with no normal map, off unless asked for)
        set(s, "u_guessShine", Core.settings.getBool("mshaders-guess-shine", false) ? 1f : 0f);
        set(s, "u_band", ShaderMod.percent(ShaderMod.glintBand, 100));
        set(s, "u_bandWave", (float)Core.settings.getInt("mshaders-band-style", 2));
        set(s, "u_time", Time.globalTime / 60f);
        set(s, "u_day", ShaderMod.daylight());
        if(s.hasUniform("u_sunDir")) s.setUniformf("u_sunDir", ShaderMod.sunX(), ShaderMod.sunY());
        setCamera(s);
        Blasts.apply(s);
        WaveField.apply(s);
        ShotFx.apply(s);
        Pulses.apply(s);
        HeatHaze.apply(s);
        Daytime.apply(s);
        Clouds.apply(s);
        Skies.applyComposite(s);
        set(s, "u_nightLamp", nightLampReady ? 1f : 0f);
        if(lightReady || nightLampReady){
            (lightmapNow != null ? lightmapNow : light).getTexture().bind(1);
            set(s, "u_lightmap", 1);
        }
        if(glintReady || shapeReady){
            (aimReady ? aim : scene).getTexture().bind(2);
            set(s, "u_aim", 2);
        }
        if(glintReady){
            mask.bind(3);
            set(s, "u_mask", 3);
        }
        // blocks that are not drawn as full squares: no glint on the ground in the corners they leave empty
        Texture shapes = glintReady ? occluders.shapes() : null, outlines = shapes == null ? null : occluders.outlines();
        if(outlines != null){
            shapes.bind(5);
            outlines.bind(6);
        }
        set(s, "u_shapes", 5);
        set(s, "u_outlines", 6);
        set(s, "u_shaped", outlines != null ? 1f : 0f);
        // how glossy each block is as a whole: the glint of the blocks that have no map of their own goes by it
        Texture glossy = glintReady ? occluders.gloss() : null;
        if(glossy != null) glossy.bind(7);
        set(s, "u_gloss", 7);
        set(s, "u_glossy", glossy != null ? 1f : 0f);
        // what the shots and effects added this frame: at night they keep their own colour (they shine by themselves)
        // (texture unit 8: there are at least 16 on a computer; a phone may have only 8, 0..7 - there, not)
        boolean added = glowFrame == Core.graphics.getFrameId() && ownGlowUsable() && !Core.settings.getBool("mshaders-test-noown", false);
        if(added) glow.getTexture().bind(8);
        // (unit 0 when it is not there: a sampler pointed at a unit the card has not got is an error every frame)
        set(s, "u_added", added ? 8 : 0);
        set(s, "u_addedNow", added ? 1f : 0f);
        set(s, "u_rain", Wetness.raining);
        set(s, "u_unitWet", Wetness.on() ? Wetness.wet : 0f);
        // blocks with a normal map: their shading was laid on in the middle of the frame (shapePass); here the map only
        // tells the glint which way a face points
        // ... and where a unit is: the glint guessed for the blocks is not for what flies over them (unitCover)
        boolean shapedGlint = glintReady && (shapeReady || coverFrame == Core.graphics.getFrameId());
        set(s, "u_shape", shapedGlint ? 1f : 0f);
        if(shapedGlint){
            normals.getTexture().bind(4);
            set(s, "u_surface", 4);
        }
        // leave texture unit 0 active, the sprite batch relies on it (and with the world picture on it: the smeared one
        // when there is motion blur)
        (shownWorld != null ? shownWorld : scene.getTexture()).bind(0);
    }

    private static int textureUnits = -1;

    /** Can the post shader read a ninth texture (what the shots and effects added): more than 8 texture units. */
    static boolean ownGlowUsable(){
        if(textureUnits < 0) textureUnits = Math.min(Gl.getInt(Gl.maxTextureImageUnits), Gl.getInt(Gl.maxCombinedTextureImageUnits));
        return textureUnits > 8;
    }

    /** Room for the grid of the bouncing waves too (WaveField, on unit 9): a tenth picture in the last step (#define WAVES). */
    static boolean wavesUsable(){
        return ownGlowUsable() && textureUnits > 9;
    }

    // Shader.setUniform* throws for a uniform the GLSL compiler removed, so check first
    static void set(Shader s, String name, float value){
        if(s.hasUniform(name)) s.setUniformf(name, value);
    }

    static void set(Shader s, String name, int value){
        if(s.hasUniform(name)) s.setUniformi(name, value);
    }

    static void set(Shader s, String name, float x, float y){
        if(s.hasUniform(name)) s.setUniformf(name, x, y);
    }
}
