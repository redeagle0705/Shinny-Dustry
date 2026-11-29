package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.math.*;
import arc.math.geom.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.type.*;

/**
 * Motion blur, two ways (the maker: "motion blur, with 'fast motion only' under it - both to be switched on and off"):
 *
 *   whole screen  everything that moves on the screen is smeared along the way it moves: the world when the view is
 *                 moved or zoomed (the whole picture, worked out from the camera), and every unit and shot by how it
 *                 moves against the view - a unit the view follows stays sharp while the ground under it runs past
 *   fast only     the view never smears; only what is fast in the world - flying units, shots - is smeared by its own
 *                 speed, the faster the more (a unit the view follows is smeared too: it is the unit that is fast)
 *
 * How: the units and shots in view that move are drawn into a small picture of their own (half the screen's size),
 * each as a stroke along its way from where it was half the shutter ago to where it will be half the shutter on, as
 * wide as the unit; its colour says which way and how far that part of the screen moves. The last step of the frame
 * then reads the world picture several times along that way for each pixel and averages it (mshaders-motion.frag);
 * where no unit is, the way is the view's. The shutter is a fixed time, not a frame: at 240 frames a second the smear
 * is as long as at 60 (else a fast machine would have next to none).
 */
class MotionBlur{
    /** The longest smear, in pixels of a screen 1080 lines high (more is a smudge, with too few samples to fill it). */
    static final float longest = 48f;
    /** The shutter at 100 %, in ticks (1/60 s). */
    static final float shutter = 1f;
    /** Fast only: what moves slower than this, in world units a tick, is not smeared; it comes in fully at the second. */
    static final float fastFrom = 1.1f, fastFull = 2.2f;

    private Shader shader;
    private FrameBuffer moves, out;
    private long movesUsed = -1, outUsed = -1;

    // the view of the last frame, and how it moves (smoothed a little: the camera eases, and frames are not all as long)
    private float lastX = Float.NaN, lastY, lastScale;
    private int lastSw, lastSh;
    private long lastFrame = -1;
    private float panX, panY, zoom;
    private int drawn;
    // for the shader, this frame
    private boolean hasMoves;
    private float viewX, viewY, viewZ, screenW, screenH, mostPx;
    private final Vec2 way = new Vec2();

    void init(String vert){
        shader = new Shader(vert, Vars.tree.get("shaders/mshaders-motion.frag").readString()){
            @Override
            public void apply(){
                (hasMoves ? moves.getTexture() : Core.atlas.white().texture).bind(1);
                Gl.activeTexture(Gl.texture0);
                setUniformi("u_moves", 1);
                setUniformf("u_hasMoves", hasMoves ? 1f : 0f);
                setUniformf("u_view", viewX, viewY, viewZ);
                setUniformf("u_screen", screenW, screenH);
                setUniformf("u_most", mostPx);
            }
        };
        moves = new FrameBuffer(2, 2);
        out = new FrameBuffer(2, 2);
        moves.getTexture().setFilter(Texture.TextureFilter.linear, Texture.TextureFilter.linear);
        // A round spot, full in the middle and fading to nothing at its rim: what each unit is stamped into the picture
        // of moves with. At first the strokes were hard (a disc and a bar): inside one the world was smeared all the way,
        // just outside it not at all, and its outline stood in the picture as a ring or a box ("squares and circles
        // show like afterimages"). With a soft rim the smear fades out around the unit.
        int size = 64;
        Pixmap round = new Pixmap(size, size);
        for(int x = 0; x < size; x++){
            for(int y = 0; y < size; y++){
                float d = Mathf.dst(x + 0.5f, y + 0.5f, size / 2f, size / 2f) / (size / 2f);
                float a = 1f - Mathf.clamp((d - softFrom) / (1f - softFrom));
                a = a * a * (3f - 2f * a);
                round.set(x, y, Tmp.c1.set(1f, 1f, 1f, a).rgba());
            }
        }
        spotTexture = new Texture(round);
        spotTexture.setFilter(Texture.TextureFilter.linear, Texture.TextureFilter.linear);
        round.dispose();
        spot = new TextureRegion(spotTexture);
    }

    /** The spot: full out to this share of its radius, then fading. */
    private static final float softFrom = 0.5f;
    /** How far out the spot of a unit reaches, as a share of the unit's size (full to 0.9 of it, nothing at 1.8). */
    private static final float spotReach = 1.8f;
    private Texture spotTexture;
    private TextureRegion spot;
    /** Laid over what is in the picture by its cover: on the cleared 0.5 that leaves 0.5 + way x cover (as the shader reads it). */
    private static final Blending over = new Blending(Gl.srcAlpha, Gl.oneMinusSrcAlpha, Gl.one, Gl.oneMinusSrcAlpha);

    boolean ready(){
        return shader != null;
    }

    static boolean on(){
        return Core.settings.getBool(ShaderMod.motionOn, false) && ShaderMod.percent(ShaderMod.motionStrength, 100) > 0f;
    }

    static boolean fastOnly(){
        return Core.settings.getBool(ShaderMod.motionFast, true);
    }

    /** For the test kit's report: units and shots drawn into the picture of moves this frame. */
    int drawn(){
        return drawn;
    }

    /** Pictures not used for a while given back (as Scene.shrinkUnused does with its own). */
    void shrink(){
        long frame = Core.graphics.getFrameId();
        if(frame % 60 != 0 || moves == null) return;
        if(frame - movesUsed > 600 && moves.getWidth() > 2) moves.resize(2, 2);
        if(frame - outUsed > 600 && out.getWidth() > 2) out.resize(2, 2);
    }

    /**
     * The world picture smeared, or the picture as it is when nothing moves enough to be seen. Called after the
     * world's frame buffer is closed, before the last step of the frame draws it to the screen; the camera is as it was
     * for the frame.
     */
    Texture apply(Texture world){
        drawn = 0;
        long frame = Core.graphics.getFrameId();
        Camera cam = Core.camera;
        float k = Math.max(ShaderMod.percent(ShaderMod.motionStrength, 100), 0f) * shutter;
        boolean whole = !fastOnly();

        // the view: how far it moved since the last frame, in world units a tick. In game time, as the camera that
        // follows a unit and the units themselves move (so a followed unit cancels out); real time while the game
        // stands (paused, or a scene behind the menu held still), where the view still moves.
        boolean worldRuns = !Vars.state.isPaused() && Time.delta > 0.0001f;
        float ticks = worldRuns ? Math.max(Time.delta, 0.05f) : Math.max(Core.graphics.getDeltaTime() * 60f, 0.05f);
        int screenWide = Core.graphics.getWidth(), screenHigh = Core.graphics.getHeight();
        // the zoom by pixels to a world unit (a window made wider shows more world, but nothing zooms)
        float scale = screenWide / Math.max(cam.width, 1f);
        float mx = 0f, my = 0f, mz = 0f;
        boolean known = false;
        if(lastFrame == frame - 1 && !Float.isNaN(lastX) && lastScale > 0f){
            float dx = cam.position.x - lastX, dy = cam.position.y - lastY;
            // a jump (the view put somewhere else, a map loaded, the window resized): no smear for that frame
            boolean jump = screenWide != lastSw || screenHigh != lastSh || Math.abs(dx) > cam.width * 0.25f || Math.abs(dy) > cam.height * 0.25f || Math.abs(scale / lastScale - 1f) >= 0.2f;
            if(!jump){
                known = true;
                mx = dx / ticks;
                my = dy / ticks;
                // a still point of the ground moves away from the middle of the screen by this share of its distance
                // from it (zooming in: more pixels to a world unit)
                mz = (1f - lastScale / scale) / ticks;
            }
        }
        lastX = cam.position.x;
        lastY = cam.position.y;
        lastScale = scale;
        lastSw = screenWide;
        lastSh = screenHigh;
        lastFrame = frame;
        // (smoothed: the camera that follows a unit eases towards it by a share of the way each frame, and frame times
        // jitter - unsmoothed, the smear of the whole screen flickers in length. After a jump or a gap - motion blur
        // off a while, a map loaded - started anew: what the view did before is no way it moves now.)
        if(known){
            panX = Mathf.lerp(panX, mx, 0.5f);
            panY = Mathf.lerp(panY, my, 0.5f);
            zoom = Mathf.lerp(zoom, mz, 0.5f);
        }else{
            panX = panY = zoom = 0f;
        }
        if(k <= 0f) return world;

        int sw = world.width, sh = world.height;
        float pxPerWorld = sw / Math.max(cam.width, 1f);
        float most = longest * sh / 1080f;
        // the way a still point of the ground moves on the screen over the shutter, as a share of the screen: the other
        // way the view moves, and out from the middle as the view zooms in
        float camX = whole ? -panX * k / cam.width : 0f, camY = whole ? -panY * k / cam.height : 0f, camZ = whole ? zoom * k : 0f;
        boolean viewMoves = whole && (Math.abs(camX) * sw > 0.5f || Math.abs(camY) * sh > 0.5f || Math.abs(camZ) * Math.max(sw, sh) * 0.5f > 0.5f);

        // what moves in the world: units and shots, each a stroke along its way, its colour the way it moves on the
        // screen (what stands still in the world moves as the ground does: it needs no stroke). Only while the world
        // runs: paused, or in a scene behind the menu held still, the last move of each unit is still on it.
        if(worldRuns){
            Rect view = cam.bounds(Tmp.r1).grow(64f);
            boolean any = false;
            for(Unit u : Groups.unit){
                if(view.contains(u.x, u.y) && drawable(u) && moving(u, whole, k, pxPerWorld)){
                    any = true;
                    break;
                }
            }
            if(!any){
                for(Bullet b : Groups.bullet){
                    if(view.contains(b.x, b.y) && moving(b, whole, k, pxPerWorld)){
                        any = true;
                        break;
                    }
                }
            }
            if(any){
                movesUsed = frame;
                moves.resize(Math.max(sw / 2, 2), Math.max(sh / 2, 2));
                Draw.flush();
                Draw.proj(cam);
                // nothing moves: 0.5 in red and green, and nothing covered
                moves.begin(Tmp.c1.set(0.5f, 0.5f, 0f, 0f));
                try{
                    Draw.blend(over);
                    for(Unit u : Groups.unit){
                        if(!view.contains(u.x, u.y) || !drawable(u) || !moving(u, whole, k, pxPerWorld)) continue;
                        var icon = u.type.fullIcon;
                        float r = Math.max(icon.width, icon.height) * Draw.scl * 0.5f;
                        // its shadow goes with it (the game's: as far to the lower left as the unit is high, UnitType.drawShadow)
                        float e = Mathf.clamp(u.elevation, u.type.shadowElevation, 1f) * u.type.shadowElevationScl;
                        stroke(u.x, u.y, u.deltaX(), u.deltaY(), r, whole, k, pxPerWorld, most, camZ, UnitType.shadowTX * e, UnitType.shadowTY * e);
                    }
                    for(Bullet b : Groups.bullet){
                        if(!view.contains(b.x, b.y) || !moving(b, whole, k, pxPerWorld)) continue;
                        float r = Math.max(b.hitSize, 4f);
                        if(b.type instanceof BasicBulletType bb) r = Math.max(r, Math.max(bb.width, bb.height) * 0.5f);
                        stroke(b.x, b.y, b.deltaX(), b.deltaY(), r, whole, k, pxPerWorld, most, camZ, 0f, 0f);
                    }
                    Draw.flush();
                }finally{
                    // (whatever happens, the picture of moves is closed again: left open, everything after would draw into it)
                    Draw.blend();
                    moves.end();
                    Draw.color();
                }
            }
        }
        if(drawn == 0 && !viewMoves) return world;

        outUsed = frame;
        hasMoves = drawn > 0;
        viewX = camX;
        viewY = camY;
        viewZ = camZ;
        screenW = sw;
        screenH = sh;
        mostPx = most;
        out.resize(sw, sh);
        out.begin(Color.clear);
        Blending.disabled.apply();
        Draw.blit(world, shader);
        out.end();
        Blending.normal.apply();
        return out.getTexture();
    }

    /** How fast it moves in the world, in world units a tick (0 for one just made or put somewhere else). */
    private static float speed(Hitboxc e){
        float ticks = Math.max(Time.delta, 0.001f);
        float vx = e.deltaX() / ticks, vy = e.deltaY() / ticks;
        // a unit just made, or put somewhere else: its last place is no way it moved
        if(Math.abs(vx) > 40f || Math.abs(vy) > 40f) return 0f;
        return Mathf.len(vx, vy);
    }

    /** A unit that is drawn as a unit of its own (not a turret's, not hidden by its type or by the fog of war). */
    private static boolean drawable(Unit u){
        return !(u instanceof BlockUnitc) && u.type.drawBody && !(Vars.state.rules.fog && u.inFogTo(Vars.player.team()));
    }

    /** Whether it moves in the world enough to be smeared. */
    private static boolean moving(Hitboxc e, boolean whole, float k, float pxPerWorld){
        float s = speed(e);
        if(!whole && s < fastFrom) return false;
        return s * k * pxPerWorld > 0.5f;
    }

    /** One unit or shot into the picture of moves: a stroke along its way over the shutter, as wide as it. */
    private void stroke(float x, float y, float dx, float dy, float r, boolean whole, float k, float pxPerWorld, float most, float camZ, float shadowX, float shadowY){
        float ticks = Math.max(Time.delta, 0.001f);
        float vx = dx / ticks, vy = dy / ticks;
        if(Math.abs(vx) > 40f || Math.abs(vy) > 40f) return;
        float amount = 1f;
        if(whole){
            // how it moves against the view
            vx -= panX;
            vy -= panY;
        }else{
            amount = Mathf.curve(Mathf.len(vx, vy), fastFrom, fastFull);
            if(amount <= 0f) return;
            amount = amount * amount * (3f - 2f * amount);
        }
        // the way on the screen over the shutter, in pixels, no longer than "most"
        way.set(vx, vy).scl(k * pxPerWorld * amount);
        // and with the whole screen, the zoom of the view at its place, as the ground there has it
        if(whole) way.add((x - Core.camera.position.x) * pxPerWorld * camZ, (y - Core.camera.position.y) * pxPerWorld * camZ);
        if(way.len() > most) way.setLength(most);
        float wx = way.x / pxPerWorld * 0.5f, wy = way.y / pxPerWorld * 0.5f;
        Draw.color(0.5f + way.x / (2f * most), 0.5f + way.y / (2f * most), 0f, 1f);
        // the shadow first: where it lies under the unit, the unit's own stroke is drawn over it (the same way, anyway)
        if(Math.abs(shadowX) + Math.abs(shadowY) > 1f) capsule(x + shadowX, y + shadowY, wx, wy, r);
        capsule(x, y, wx, wy, r);
        drawn++;
    }

    /** Its way from where it was to where it will be, as soft spots one after another (closer than their full middles: no gaps). */
    private void capsule(float x, float y, float wx, float wy, float r){
        float reach = r * spotReach, len = Mathf.len(wx, wy) * 2f;
        int n = Math.min((int)Math.ceil(len / Math.max(r * 0.5f, 0.5f)), 16) + 1;
        for(int i = 0; i < n; i++){
            float t = n == 1 ? 0f : i / (float)(n - 1) * 2f - 1f;
            Draw.rect(spot, x + wx * t, y + wy * t, reach * 2f, reach * 2f);
        }
    }


    void dispose(){
        if(shader != null) shader.dispose();
        if(moves != null) moves.dispose();
        if(out != null) out.dispose();
        if(spotTexture != null) spotTexture.dispose();
    }
}
