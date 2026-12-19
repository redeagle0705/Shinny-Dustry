package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.g2d.TextureAtlas.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;

/**
 * Lays the game's sprite textures out anew right after the game has packed them (when it loads), with a wider rim round
 * every sprite: its outermost pixels twice over (the game packs them once), and each sprite at an even place.
 *
 * Why: the half-size copy that far zoom reads (Mips) takes the pixels two by two. With the game's own packing, the
 * pixel of that copy just outside a sprite was half the sprite's rim and half the rim of the sprite next to it in the
 * texture - and far out, read between pixels, a tile's edge took a quarter of that neighbour's colour. Floors had a
 * grid of dark lines along the tile edges, in a brick pattern (only where the neighbour was darker), and only with
 * mipmaps on (the maker: "with mipmaps on I see something like a grid", "switched off it goes away"). With two rim
 * pixels and even places, every pixel of the copy round a sprite is the sprite's own.
 *
 * Nothing else changes: up close the sprites are drawn from the same pixels as before. The sprites keep their objects
 * (the game and the mods hold on to them), only where they lie is changed - before any content asks for them, as the
 * game hands out its sprites to the content after this (ContentLoader.load). The texture of the interface is left as
 * it is (the letters are put into it after this, and it is not read far out). A texture whose new layout would not fit
 * on the graphics card stays as the game packed it.
 */
final class Repack{
    /** rim pixels round each sprite */
    static final int rim = 2;

    /** whether the game packed its sprites at load and this laid them out (no packing: no event, nothing done) */
    static boolean ran;
    /** textures the game packed that stayed as packed (the new layout did not fit): Mips leaves them without copies */
    static final ObjectSet<Texture> left = new ObjectSet<>();

    private Repack(){}

    /** Whether the half-size copy of this texture is free of the neighbours' colours (Mips makes copies only then). */
    static boolean readyForCopies(Texture t){
        // (-Dmshaders.norepack: copies of the game's own packing, to compare)
        if(Boolean.getBoolean("mshaders.norepack")) return true;
        return ran && !left.contains(t);
    }

    static void init(){
        // (test: -Dmshaders.norepack=true leaves the textures as the game packed them, to compare)
        if(Boolean.getBoolean("mshaders.norepack")) return;
        Events.on(AtlasPackEvent.class, e -> {
            try{
                run(e.multiPacker);
            }catch(Throwable t){
                Log.err("[mshaders] the sprite textures stay as the game packed them", t);
            }
        });
    }

    private static void run(MultiPacker packer) throws Exception{
        var field = MultiPacker.class.getDeclaredField("packers");
        field.setAccessible(true);
        PixmapPacker[] packers = (PixmapPacker[])field.get(packer);
        ObjectMap<Texture, Pixmap> images = new ObjectMap<>();
        for(PixmapPacker p : packers){
            if(p == null) continue;
            for(PixmapPacker.Page page : p.getPages()){
                if(page.texture != null && page.image != null && !page.image.isDisposed()) images.put(page.texture, page.image);
            }
        }
        AtlasRegion white = Core.atlas.find("whiteui");
        Texture ui = white == null || !white.found() ? null : white.texture;
        ObjectMap<Texture, Seq<AtlasRegion>> byPage = new ObjectMap<>();
        for(AtlasRegion region : Core.atlas.getRegions()){
            if(region.texture == null || region.texture == ui || !images.containsKey(region.texture)) continue;
            byPage.get(region.texture, Seq::new).add(region);
        }
        // what the card takes (4096 where it does not say)
        int max = 4096;
        try{
            int card = Gl.getInt(Gl.maxTextureSize);
            if(card > 0) max = card;
        }catch(Throwable ignored){
        }
        for(var entry : byPage){
            Texture old = entry.key;
            Pixmap image = images.get(old);
            long start = Time.millis();
            Pixmap out = layOut(image, entry.value, max);
            if(out == null){
                left.add(old);
                Log.info("[mshaders] sprite texture @x@ stays as packed (the new layout would not fit)", old.width, old.height);
                continue;
            }
            ran = true;
            Log.info("[mshaders] sprite texture @x@ laid out anew with a rim of @: @x@, @ sprites, @ ms", old.width, old.height, rim, out.width, out.height, entry.value.size, Time.timeSinceMillis(start));
        }
    }

    /** Lays out one texture's sprites; null if the result would be larger than the card takes (nothing changed then). */
    private static Pixmap layOut(Pixmap image, Seq<AtlasRegion> regions, int max){
        Texture old = regions.first().texture;
        // one place per spot of the old texture (several names may share a picture)
        ObjectIntMap<String> spot = new ObjectIntMap<>();
        IntSeq sx = new IntSeq(), sy = new IntSeq(), sw = new IntSeq(), sh = new IntSeq();
        int[] of = new int[regions.size];
        for(int i = 0; i < regions.size; i++){
            AtlasRegion r = regions.get(i);
            int x = r.getX(), y = r.getY(), w = r.width, h = r.height;
            String key = x + "," + y + "," + w + "," + h;
            int at = spot.get(key, -1);
            if(at == -1){
                at = sx.size;
                spot.put(key, at);
                sx.add(x);
                sy.add(y);
                sw.add(w);
                sh.add(h);
            }
            of[i] = at;
        }
        int n = sx.size;
        // tallest first, row by row (Shelf), each box an even size so every sprite starts at an even place
        Integer[] order = new Integer[n];
        for(int i = 0; i < n; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> sh.get(b) != sh.get(a) ? sh.get(b) - sh.get(a) : sw.get(b) - sw.get(a));
        IntSeq bw = new IntSeq(n), bh = new IntSeq(n);
        for(int i = 0; i < n; i++){
            int k = order[i];
            bw.add(even(sw.get(k) + rim * 2));
            bh.add(even(sh.get(k) + rim * 2));
        }
        Shelf shelf = new Shelf(bw, bh, image.width);
        if(shelf.width > max || shelf.height > max) return null;
        Pixmap out = new Pixmap(shelf.width, shelf.height);
        int[] nx = new int[n], ny = new int[n];
        for(int i = 0; i < n; i++){
            int k = order[i];
            int x = shelf.x[i] + rim, y = shelf.y[i] + rim;
            copy(image, sx.get(k), sy.get(k), sw.get(k), sh.get(k), out, x, y, bw.get(i), bh.get(i));
            nx[k] = x;
            ny[k] = y;
        }
        Texture texture = new Texture(out);
        texture.setFilter(old.getMinFilter(), old.getMagFilter());
        for(int i = 0; i < regions.size; i++){
            AtlasRegion r = regions.get(i);
            int k = of[i];
            boolean fx = r.isFlipX(), fy = r.isFlipY();
            r.set(texture, nx[k], ny[k], sw.get(k), sh.get(k));
            if(fx || fy) r.flip(fx, fy);
            if(r.pixmapRegion != null) r.pixmapRegion = new PixmapRegion(out, nx[k], ny[k], sw.get(k), sh.get(k));
        }
        Core.atlas.getTextures().remove(old);
        Core.atlas.getTextures().add(texture);
        // (the game keeps a texture's pixels only where it kept them before: so does this)
        var pixmaps = Core.atlas.getPixmaps();
        boolean kept = pixmaps.containsKey(old);
        if(kept){
            pixmaps.remove(old);
            pixmaps.put(texture, out);
        }
        // Other listeners of the same event may still read the pixels or hold the old texture: let go of them once
        // the event is over (the game disposes the old page images itself, with its packer).
        Core.app.post(() -> {
            old.dispose();
            if(!kept){
                for(AtlasRegion r : regions) if(r.texture == texture) r.pixmapRegion = null;
                out.dispose();
            }
        });
        return out;
    }

    private static int even(int v){
        return (v + 1) & ~1;
    }

    /**
     * One sprite into its box: the sprite at (x, y), the rest of the box (its rim, rim pixels and more where the box was
     * rounded up to an even size) filled with the nearest of its pixels.
     */
    static void copy(Pixmap from, int fx, int fy, int w, int h, Pixmap to, int x, int y, int boxW, int boxH){
        if(w <= 0 || h <= 0) return;
        to.draw(from, fx, fy, w, h, x, y, w, h, false, false);
        int left = x - rim, top = y - rim;
        for(int py = top; py < top + boxH; py++){
            int row = Math.min(Math.max(py - y, 0), h - 1);
            boolean inside = py >= y && py < y + h;
            for(int px = left; px < left + boxW; px++){
                if(inside && px >= x && px < x + w) continue;
                int col = Math.min(Math.max(px - x, 0), w - 1);
                to.set(px, py, from.get(fx + col, fy + row));
            }
        }
    }
}
