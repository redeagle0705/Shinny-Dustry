package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;
import mindustry.world.draw.*;

/**
 * The lamps of batteries show the charge. The large battery has eight holes around its middle: an eighth of the charge
 * each, lit one after the other clockwise from the top, the one being filled as bright as it is full; the middle one
 * and the only one of the small battery go from dark to bright with the whole charge (the maker's idea). The game draws
 * a battery in three pieces - body, one square in the colour of the charge, the top with holes - and this stands in for
 * the square; only for the game's own two batteries, whose holes are known.
 */
public class BatteryLamps extends DrawBlock{
    static final String key = "mshaders-batteries";
    private static final Color dark = Color.valueOf("3b3136"), lit = Color.valueOf("ff7a2e"), tint = new Color();
    /** the eight holes around the middle of the large battery, clockwise from the top (world units, from its middle) */
    private static final float[] holes = {0f, 4f, 3f, 3f, 4f, 0f, 3f, -3f, 0f, -4f, -3f, -3f, -4f, 0f, -3f, 3f};
    private static TextureRegion soft;

    /** the game's own piece: drawn when the effect is off */
    private final DrawBlock was;
    private final boolean large;

    private BatteryLamps(DrawBlock was, boolean large){
        this.was = was;
        this.large = large;
    }

    /** @return how many batteries have the lamps now */
    static int install(){
        int n = 0;
        for(Block block : new Block[]{Blocks.battery, Blocks.batteryLarge}){
            if(!(block instanceof Battery b) || !(b.drawer instanceof DrawMulti m) || m.drawers == null) continue;
            for(int i = 0; i < m.drawers.length; i++){
                if(!(m.drawers[i] instanceof DrawPower)) continue;
                m.drawers[i] = new BatteryLamps(m.drawers[i], block == Blocks.batteryLarge);
                // (the game asks only blocks marked so for their light, and batteries are not)
                block.emitLight = true;
                block.lightClipSize = Math.max(block.lightClipSize, block.size * 24f);
                n++;
                break;
            }
        }
        return n;
    }

    private static boolean on(){
        return Core.settings.getBool(key, true);
    }

    private static float charge(Building build){
        return build.power == null ? 0f : Mathf.clamp(build.power.status);
    }

    @Override
    public void draw(Building build){
        if(!on()){
            was.draw(build);
            return;
        }
        float c = charge(build), z = Draw.z();
        // (a little wider than the holes, which are 2 units across: the top covers the rest)
        hole(build.x, build.y, c, 1.25f);
        if(large) for(int i = 0; i < 8; i++) hole(build.x + holes[i * 2], build.y + holes[i * 2 + 1], eighth(c, i), 1.25f);

        // the glow of the lit ones over the top; far out it is smaller than a pixel or two, and left out
        if(c > 0.001f && Core.graphics.getWidth() / Math.max(Core.camera.width, 1f) > 1.75f){
            if(soft == null) soft = Core.atlas.find("circle-shadow");
            Draw.z(Layer.block + 0.01f);
            Draw.blend(Blending.additive);
            glow(build.x, build.y, c);
            if(large) for(int i = 0; i < 8; i++) glow(build.x + holes[i * 2], build.y + holes[i * 2 + 1], eighth(c, i));
            Draw.blend();
        }
        Draw.color();
        Draw.z(z);
    }

    /** How full that one of the eight is. */
    private static float eighth(float charge, int i){
        return Mathf.clamp(charge * 8f - i);
    }

    private static void hole(float x, float y, float full, float half){
        Draw.color(tint.set(dark).lerp(lit, full));
        Fill.square(x, y, half);
    }

    private static void glow(float x, float y, float full){
        if(full <= 0.01f) return;
        Draw.color(lit, 0.16f * full);
        Draw.rect(soft, x, y, 4f, 4f);
    }

    @Override
    public void drawLight(Building build){
        if(!on()){
            was.drawLight(build);
            return;
        }
        float c = charge(build);
        if(c <= 0.01f) return;
        // (only glow, as the power lines' is: a bank of batteries must not take the places of the real lamps)
        float radius = build.block.size * 12f, alpha = 0.3f * c;
        if(Vars.renderer.lights instanceof LightTap tap) tap.addPlain(build.x, build.y, radius, lit, alpha);
        else Vars.renderer.lights.add(build.x, build.y, radius, lit, alpha);
    }

    @Override
    public void drawPlan(Block block, BuildPlan plan, Eachable<BuildPlan> list){
        was.drawPlan(block, plan, list);
    }

    @Override
    public void load(Block block){
        was.load(block);
    }

    @Override
    public TextureRegion[] icons(Block block){
        return was.icons(block);
    }
}
