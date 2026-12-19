package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;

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
    private static boolean was;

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
            if(!wanted) made.clear();
            was = false;
            return;
        }
        was = true;
        for(Texture t : Core.atlas.getTextures()){
            if(!made.contains(t)){
                try{
                    t.bind();
                    Gl.generateMipmap(Gl.texture2d);
                    keepFirstCopy();
                    // GL_TEXTURE_MAX_ANISOTROPY_EXT (ignored with an error flag where there is none)
                    Gl.texParameterf(Gl.texture2d, 0x84FE, 4f);
                    Gl.getError();
                    made.add(t);
                }catch(Throwable e){
                    Log.err("[mshaders] no mipmaps for a sprite texture", e);
                    made.add(t);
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
     * in the texture 2 pixels apart, their edge pixels copied once into that gap: a half-size pixel (2x2) stays within a
     * sprite and its copied edge, but a quarter-size one (4x4) takes in the empty gap and the next sprite. Floors came out
     * with a grid of lines along the tile edges and smoke puffs with dark rims (the maker: "with mipmaps on I see
     * something like a grid"). At the farthest zoom the half-size copy, read between its pixels, still averages 4x4.
     */
    private static void keepFirstCopy(){
        // GL_TEXTURE_MAX_LEVEL
        Gl.texParameteri(Gl.texture2d, 0x813D, 1);
    }
}
