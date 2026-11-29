package mshaders;

import arc.*;
import arc.graphics.*;
import arc.struct.*;
import arc.util.*;

/**
 * Where boxes go in one texture: left to right in rows ("shelves"), a new row when the next would pass the width limit.
 * The maps and outlines were all in a single row, a texture as wide as all their widths together - with more pictures
 * drawn, wider than a graphics chip takes (a phone's often 4096 pixels), and then nothing of it shows. Rows keep it
 * within the limit; a box wider than the limit alone gets a row of its own (and the texture is that wide).
 */
final class Shelf{
    /** The top-left corner of each box. */
    final int[] x, y;
    /** The size of all the rows together. */
    final int width, height;

    Shelf(IntSeq widths, IntSeq heights, int limit){
        int n = widths.size;
        x = new int[n];
        y = new int[n];
        int cx = 0, cy = 0, row = 0, w = 0;
        for(int i = 0; i < n; i++){
            int bw = widths.get(i), bh = heights.get(i);
            if(cx > 0 && cx + bw > limit){
                cy += row;
                cx = 0;
                row = 0;
            }
            x[i] = cx;
            y[i] = cy;
            cx += bw;
            row = Math.max(row, bh);
            w = Math.max(w, cx);
        }
        width = w;
        height = cy + row;
    }

    /** How wide a row may be: 4096 (every chip takes that), less if this one takes less; a test setting to force it. */
    static int limit(){
        // (test: -Dmshaders.shelf=256 - the textures are made while the game loads, before any setting of a test shot)
        int test = Strings.parseInt(System.getProperty("mshaders.shelf", "0"), 0);
        if(test > 0) return test;
        int max = 4096;
        try{
            int chip = Gl.getInt(Gl.maxTextureSize);
            if(chip > 0) max = Math.min(max, chip);
        }catch(Throwable t){
            Log.err("[mshaders] the largest texture size could not be asked", t);
        }
        return max;
    }
}
