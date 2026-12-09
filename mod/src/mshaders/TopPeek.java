package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import java.lang.reflect.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.units.*;

/**
 * With the cursor over a unit factory or a reconstructor, its top (the frame and the beams over the bay) goes see-through,
 * so the unit being put together under it shows (the maker: "like the drill, only the top goes see-through when the
 * cursor is on it"). Each building fades on its own over a few frames and back when the cursor leaves; not while a block
 * is being placed (as OrePeek).
 *
 * HOW: the game draws the top itself (UnitFactoryBuild / ReconstructorBuild.draw: Draw.z(35.1), Draw.rect(topRegion, x,
 * y), no turn) with whatever colour is set, from a field of the block shared by every building of it - nothing to hook
 * per building. So nothing is changed while the game queues its sprites: a runnable at the very bottom of the frame's
 * layers (run first when the sorted frame is played back, before any sprite is laid down) goes over the queued sprites
 * and, for each that is the top of a fading building - that block's top picture, centred on that building - thins the
 * colour of its four corners. Everything else drawing the same top (a factory carried as a payload, on a payload
 * conveyor, a build plan) sits elsewhere and is left as it is. The normal-map pass (Surfaces, which draws each building
 * again while the frame plays back) leaves out a faded top's map itself (hidesMap), or the top's shading would stay with
 * no top under it. Only buildings drawn as the game's own two classes do (a mod's block that draws itself differently
 * is left alone: its top might not be where this looks for it).
 */
public class TopPeek{
    /** For the test kit: where the cursor is taken to be (world units); NaN = the real cursor. */
    public static float testX = Float.NaN, testY = Float.NaN;
    /** how much of the top is left when it is see-through (the block still reads), and how fast it fades */
    static final float faint = 0.2f, speed = 0.15f;
    /** each building fading: 0 = its top as drawn, 1 = see-through */
    static final ObjectFloatMap<Building> fade = new ObjectFloatMap<>();
    static final ObjectMap<Class<?>, Boolean> plain = new ObjectMap<>();
    static final Seq<Building> gone = new Seq<>();
    /** this frame's fading buildings, their top and how much of it is left (filled in draw(), read in thin()) */
    static final Seq<Building> builds = new Seq<>();
    static final Seq<TextureRegion> tops = new Seq<>();
    static final FloatSeq keep = new FloatSeq();
    static final Runnable thin = TopPeek::thin;
    static final Color tmp = new Color();
    /** the sprite batch's queue (not public: read by reflection); null = could not be reached, nothing is thinned */
    static Field fCopy, fCount, fVerts, fTexture, fOffset, fLength;
    static boolean reached;

    public static void init(){
        Events.run(Trigger.draw, TopPeek::draw);
        Events.on(WorldLoadEvent.class, e -> fade.clear());
        try{
            fCopy = open(SpriteBatch.class, "copy");
            fCount = open(SpriteBatch.class, "numRequests");
            fVerts = open(SpriteBatch.class, "requestVerts");
            Class<?> req = Class.forName("arc.graphics.g2d.SpriteBatch$DrawRequest");
            fTexture = open(req, "texture");
            fOffset = open(req, "verticesOffset");
            fLength = open(req, "verticesLength");
            reached = true;
        }catch(Throwable t){
            Log.warn("[mshaders] top peek: the sprite queue cannot be reached (@); factory tops stay as they are", t.toString());
        }
    }

    static Field open(Class<?> type, String name) throws Exception{
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** Whether that building is a factory or reconstructor drawn the game's way (its top where this looks for it). */
    static boolean fits(Building b){
        if(!(b instanceof UnitFactory.UnitFactoryBuild) && !(b instanceof Reconstructor.ReconstructorBuild)) return false;
        if(!(b.block instanceof PayloadBlock pb) || pb.topRegion == null || !pb.topRegion.found()) return false;
        Boolean ok = plain.get(b.getClass());
        if(ok == null){
            try{
                Class<?> at = b.getClass().getMethod("draw").getDeclaringClass();
                ok = at == UnitFactory.UnitFactoryBuild.class || at == Reconstructor.ReconstructorBuild.class;
            }catch(Throwable t){
                ok = false;
            }
            plain.put(b.getClass(), ok);
        }
        return ok;
    }

    private static void draw(){
        if(!reached || !Core.settings.getBool(ShaderMod.topPeekOn, true) || !ShaderMod.inWorld()){
            fade.clear();
            return;
        }
        var input = Vars.control.input;
        boolean placing = input != null && (input.block != null || !input.selectPlans.isEmpty());
        float wx = Float.isNaN(testX) ? Core.input.mouseWorldX() : testX, wy = Float.isNaN(testY) ? Core.input.mouseWorldY() : testY;
        Building b = placing || Core.scene.hasMouse() && Float.isNaN(testX) ? null : Vars.world.buildWorld(wx, wy);
        Building hover = b != null && fits(b) ? b : null;
        if(hover != null && !fade.containsKey(hover)) fade.put(hover, 0f);
        if(fade.size == 0) return;
        // fades in and out over a few frames, each on its own
        gone.clear();
        for(var e : fade){
            float f = Mathf.approachDelta(e.value, e.key == hover ? 1f : 0f, speed);
            if(f <= 0.001f && e.key != hover || !e.key.isValid()) gone.add(e.key);
            else fade.put(e.key, f);
        }
        for(int i = 0; i < gone.size; i++) fade.remove(gone.get(i), 0f);
        if(fade.size == 0) return;
        builds.clear();
        tops.clear();
        keep.clear();
        for(var e : fade){
            builds.add(e.key);
            tops.add(((PayloadBlock)e.key.block).topRegion);
            keep.add(1f - e.value * (1f - faint));
        }
        Draw.draw(Layer.min - 1f, thin);
    }

    /** Run as the sorted frame starts playing back: thins the queued tops of the fading buildings. */
    static void thin(){
        if(builds.isEmpty() || !(Core.batch instanceof SpriteBatch batch)) return;
        try{
            int count = fCount.getInt(batch);
            Object[] copy = (Object[])fCopy.get(batch);
            float[] verts = (float[])fVerts.get(batch);
            if(copy == null || verts == null) return;
            for(int r = 0; r < count; r++){
                Object req = copy[r];
                Object texture = fTexture.get(req);
                if(texture == null || fLength.getInt(req) != SpriteBatch.SPRITE_SIZE) continue;
                for(int i = 0; i < builds.size; i++){
                    TextureRegion top = tops.get(i);
                    if(top.texture != texture) continue;
                    int o = fOffset.getInt(req);
                    // (corners: x, y, colour, u, v, mix each - the first lower left, the third upper right)
                    if(verts[o + 3] != top.u || verts[o + 4] != top.v2 || verts[o + 15] != top.u2 || verts[o + 16] != top.v) continue;
                    Building b = builds.get(i);
                    if(Math.abs((verts[o] + verts[o + 12]) / 2f - b.x) > 0.01f || Math.abs((verts[o + 1] + verts[o + 13]) / 2f - b.y) > 0.01f) continue;
                    tmp.abgr8888(verts[o + 2]);
                    tmp.a *= keep.get(i);
                    float c = tmp.toFloatBits();
                    for(int k = 0; k < 4; k++) verts[o + 2 + k * SpriteBatch.VERTEX_SIZE] = c;
                    break;
                }
            }
        }catch(Throwable t){
            reached = false;
            Log.warn("[mshaders] top peek: the sprite queue could not be read (@); factory tops stay as they are", t.toString());
        }
        builds.clear();
        tops.clear();
        keep.clear();
    }

    /** For the normal-map pass: whether that sprite is the top of that building, faded enough that its map is left out. */
    static boolean hidesMap(Building b, TextureRegion region){
        if(fade.size == 0 || b == null || !(b.block instanceof PayloadBlock pb) || region != pb.topRegion) return false;
        // (as soon as the top starts thinning: shading at full strength over a thinning top would show as a step later)
        return fade.get(b, 0f) > 0.05f;
    }
}
