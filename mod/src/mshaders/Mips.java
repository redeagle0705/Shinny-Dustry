package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;

import java.nio.*;

/**
 * Smaller copies (mipmaps) of the game's sprite textures, for far out. At the farthest zoom four pixels of a sprite fall
 * on one pixel of the screen, and the game draws without such copies: each screen pixel takes one of those sixteen
 * (or four, with Linear Filtering), a different one as the camera moves - so the picture is coarse and shimmers ("zoomed
 * all the way out it looks pixelated"; the game without this mod does it too). With the copies the card takes the
 * average of them. Nothing changes where a sprite is drawn at its size or larger (that is the magnifying filter, left
 * as the game has it).
 *
 * Only while a sprite pixel is smaller than a screen pixel (farther out than about 1:1): nearer, the sprites are drawn as
 * the game draws them, to the pixel - with the copies on, the long thin ones (power lasers) went soft up close too, as
 * the card picks the copy by the narrow side. Far out, anisotropic filtering (4x, where the card has it) keeps those
 * from going soft lengthwise.
 *
 * A switch in the settings (blocks section), off by default (the maker: "put it in the settings as a switch").
 */
final class Mips{
    static final String key = "mshaders-mips";
    /** the textures the copies were made for (made once; again if the setting is switched on anew) */
    private static final ObjectSet<Texture> made = new ObjectSet<>();
    /** the textures that have no copies (not laid out anew, or making them failed): never given the mipmap filter - with no copy behind it they would draw black */
    private static final ObjectSet<Texture> without = new ObjectSet<>();
    private static boolean was, warned;

    private Mips(){}

    static void init(){
        Events.run(Trigger.preDraw, Mips::update);
    }

    private static void update(){
        // screen pixels per world unit; a sprite has 4 pixels per world unit
        float scale = Core.camera.width > 0f ? Core.graphics.getWidth() / Core.camera.width : 99f;
        boolean wanted = Core.settings.getBool(key, false);
        boolean on = wanted && Core.atlas != null && scale < 3.6f;
        if(!on && !was) return;
        boolean linear = Core.settings.getBool("linear", true);
        TextureFilter plain = linear ? TextureFilter.linear : TextureFilter.nearest;
        TextureFilter far = linear ? TextureFilter.mipMapLinearLinear : TextureFilter.mipMapNearestLinear;
        if(!on){
            for(Texture t : made) t.setFilter(plain, plain);
            // (the copies are kept while only the zoom has crossed over: making them again costs a few ms)
            if(!wanted){
                made.clear();
                without.clear();
            }
            was = false;
            return;
        }
        was = true;
        for(Texture t : Core.atlas.getTextures()){
            if(without.contains(t)) continue;
            if(!made.contains(t)){
                // (a texture the game packed with one rim pixel: its copy would show the grid of the tiles' edges)
                if(!Repack.readyForCopies(t)){
                    without.add(t);
                    if(!warned){
                        warned = true;
                        Log.info("[mshaders] mipmaps: a sprite texture was not laid out anew, it stays without copies");
                    }
                    continue;
                }
                try{
                    makeHalf(t);
                    t.bind();
                    keepFirstCopy();
                    // GL_TEXTURE_MAX_ANISOTROPY_EXT (ignored with an error flag where there is none)
                    Gl.texParameterf(Gl.texture2d, 0x84FE, 4f);
                    Gl.getError();
                    made.add(t);
                }catch(Throwable e){
                    Log.err("[mshaders] no mipmaps for a sprite texture", e);
                    without.add(t);
                    continue;
                }
            }
            // (the game sets the filter again when Linear Filtering is switched: put the far one back)
            if(t.getMinFilter() != far || t.getMagFilter() != plain){
                t.setFilter(far, plain);
                keepFirstCopy();
            }
        }
        Gl.activeTexture(Gl.texture0);
    }

    /**
     * Only the first, half-size copy is used (GL_TEXTURE_MAX_LEVEL 1), for the texture bound. The sprites lie packed
     * in the texture a few pixels apart: a quarter-size pixel (4x4) takes in the gap and the next sprite. Floors came out
     * with a grid of lines along the tile edges and smoke puffs with dark rims (the maker: "with mipmaps on I see
     * something like a grid"). At the farthest zoom the half-size copy, read between its pixels, still averages 4x4.
     */
    private static void keepFirstCopy(){
        // GL_TEXTURE_MAX_LEVEL
        Gl.texParameteri(Gl.texture2d, 0x813D, 1);
    }

    /**
     * The half-size copy, made here rather than by the card (glGenerateMipmap). The card averages colour and cover alike,
     * so a 2x2 that takes in the empty gap beside a sprite comes out half see-through, and the empty pixels' colour (black)
     * darkens it: a floor tile's edge, read between pixels at middle distances, showed the ground under the floor as a line
     * along every tile ("there's still a grid"). Here the colour is the average of the visible pixels only (weighted by
     * how visible), and the cover that of the most visible one: a sprite's edge stays as solid as the sprite and keeps its
     * own colour. (Outlines grow by at most half a pixel of the copy, a quarter of a screen pixel at the farthest zoom.)
     * That the pixels of the copy round a sprite are the sprite's own, and not half the next sprite's, comes from the
     * layout of the textures (Repack: a rim of two pixels, each sprite at an even place).
     * The texture is read back through a framebuffer; false if the card would not, and the card's copies are made instead.
     */
    private static boolean makeHalf(Texture t){
        int w = t.width, h = t.height, hw = Math.max(w / 2, 1), hh = Math.max(h / 2, 1);
        IntBuffer prev = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asIntBuffer();
        Gl.getIntegerv(Gl.framebufferBinding, prev);
        ByteBuffer full = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        int fb = Gl.genFramebuffer();
        boolean read = false;
        try{
            Gl.bindFramebuffer(Gl.framebuffer, fb);
            Gl.framebufferTexture2D(Gl.framebuffer, Gl.colorAttachment0, Gl.texture2d, t.getTextureObjectHandle(), 0);
            if(Gl.checkFramebufferStatus(Gl.framebuffer) == Gl.framebufferComplete){
                Gl.pixelStorei(Gl.packAlignment, 1);
                Gl.readPixels(0, 0, w, h, Gl.rgba, Gl.unsignedByte, full);
                read = true;
            }
        }finally{
            Gl.bindFramebuffer(Gl.framebuffer, prev.get(0));
            Gl.deleteFramebuffer(fb);
        }
        t.bind();
        if(!read){
            Gl.generateMipmap(Gl.texture2d);
            return false;
        }
        ByteBuffer half = ByteBuffer.allocateDirect(hw * hh * 4).order(ByteOrder.nativeOrder());
        for(int y = 0; y < hh; y++){
            for(int x = 0; x < hw; x++){
                int r = 0, g = 0, b = 0, a = 0, most = 0, rr = 0, gg = 0, bb = 0;
                for(int k = 0; k < 4; k++){
                    int px = Math.min(x * 2 + (k & 1), w - 1), py = Math.min(y * 2 + (k >> 1), h - 1);
                    int i = (py * w + px) * 4;
                    int pr = full.get(i) & 0xff, pg = full.get(i + 1) & 0xff, pb = full.get(i + 2) & 0xff, pa = full.get(i + 3) & 0xff;
                    r += pr * pa;
                    g += pg * pa;
                    b += pb * pa;
                    a += pa;
                    most = Math.max(most, pa);
                    rr += pr;
                    gg += pg;
                    bb += pb;
                }
                int o = (y * hw + x) * 4;
                if(a == 0){
                    // (nothing visible: the colour the packer bled into the gap, as it was)
                    half.put(o, (byte)(rr / 4)).put(o + 1, (byte)(gg / 4)).put(o + 2, (byte)(bb / 4)).put(o + 3, (byte)0);
                }else{
                    half.put(o, (byte)(r / a)).put(o + 1, (byte)(g / a)).put(o + 2, (byte)(b / a)).put(o + 3, (byte)most);
                }
            }
        }
        Gl.pixelStorei(Gl.unpackAlignment, 1);
        Gl.texImage2D(Gl.texture2d, 1, Gl.rgba, hw, hh, 0, Gl.rgba, Gl.unsignedByte, half);
        return true;
    }
}
