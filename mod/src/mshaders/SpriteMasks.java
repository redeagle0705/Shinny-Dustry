package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;

import java.nio.*;

/**
 * Which pixels of a sprite are drawn (its opacity), for the reconstructor's body panels: a panel is cut only where the
 * unit has something (the maker: "it cuts out empty space" - a panel over a transparent corner of the sprite's box).
 *
 * The game does not hand out its sprites' pixels while it runs, so (as Silhouettes) the sprite is drawn into a small
 * buffer and read back - between frames (Trigger.update), not in the middle of the drawing: asked for while drawing,
 * a mask is null at first and made before the next frame.
 */
public class SpriteMasks{
    static final int room = 128;
    static final ObjectMap<TextureRegion, Mask> masks = new ObjectMap<>();
    static final Seq<TextureRegion> wanted = new Seq<>();
    static FrameBuffer buffer;
    static ByteBuffer pixels;
    static boolean failed, installed;

    static class Mask{
        /** opacity on a grid of w x h over the sprite, row 0 at its top */
        final float[] a;
        final int w, h;

        Mask(int w, int h){
            this.w = w;
            this.h = h;
            a = new float[w * h];
        }

        /** How much of the box (fractions of the sprite, x0..x1 from its left, y0..y1 from its top) is drawn, 0..1. */
        float cover(float x0, float x1, float y0, float y1){
            int i0 = Mathf.clamp((int)(x0 * w), 0, w - 1), i1 = Mathf.clamp((int)Math.ceil(x1 * w), i0 + 1, w);
            int j0 = Mathf.clamp((int)(y0 * h), 0, h - 1), j1 = Mathf.clamp((int)Math.ceil(y1 * h), j0 + 1, h);
            float sum = 0f;
            for(int j = j0; j < j1; j++) for(int i = i0; i < i1; i++) sum += a[j * w + i] > 0.3f ? 1f : 0f;
            return sum / ((i1 - i0) * (j1 - j0));
        }
    }

    static void install(){
        if(installed) return;
        installed = true;
        Events.run(Trigger.update, SpriteMasks::make);
    }

    /** The mask of that sprite, or null if not made yet (asked for; made before the next frame) or it cannot be. */
    static Mask of(TextureRegion r){
        if(r == null || failed) return null;
        Mask m = masks.get(r);
        if(m == null && !wanted.contains(r, true)) wanted.add(r);
        return m;
    }

    static void make(){
        if(wanted.isEmpty() || failed) return;
        try{
            for(TextureRegion r : wanted) masks.put(r, read(r));
        }catch(Throwable t){
            Log.err("[mshaders] sprites cannot be read: reconstructor panels go by the sprites' boxes", t);
            failed = true;
        }
        wanted.clear();
    }

    static Mask read(TextureRegion r){
        if(buffer == null){
            buffer = new FrameBuffer(room, room);
            pixels = Buffers.newByteBuffer(room * room * 4);
        }
        float scale = Math.min(1f, room / (float)Math.max(Math.max(r.width, r.height), 1));
        int w = Math.max(1, Math.round(r.width * scale)), h = Math.max(1, Math.round(r.height * scale));
        Draw.flush();
        Mat before = new Mat(Draw.proj());
        buffer.begin(Color.clear);
        Draw.proj(new Mat().setOrtho(0f, 0f, room, room));
        Draw.reset();
        Draw.blend(Blending.disabled);
        Draw.rect(r, w / 2f, h / 2f, w, h);
        Draw.flush();
        Draw.blend();
        pixels.clear();
        Gl.pixelStorei(Gl.packAlignment, 1);
        Gl.readPixels(0, 0, room, room, Gl.rgba, Gl.unsignedByte, pixels);
        buffer.end();
        Draw.proj(before);
        Mask m = new Mask(w, h);
        for(int j = 0; j < h; j++){
            // (the buffer's rows run up from its bottom; the mask's down from the sprite's top)
            int sy = h - 1 - j;
            for(int i = 0; i < w; i++) m.a[j * w + i] = (pixels.get((sy * room + i) * 4 + 3) & 0xff) / 255f;
        }
        return m;
    }
}
