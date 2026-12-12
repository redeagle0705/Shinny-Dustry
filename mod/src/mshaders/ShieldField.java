package mshaders;

import arc.*;
import arc.files.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.util.*;
import mindustry.*;
import mindustry.graphics.*;

/**
 * How far each place on the screen is from the outline of the shields, as the game has drawn them this frame - the
 * outline of all of them together: where shields have merged, of the shape they make ("go by the outline of the
 * shields the game draws", the maker). Made right after the game has drawn the shields into its effect buffer
 * (Layer.shields + 0.99, before that buffer is laid over the screen at 126), a quarter of the screen's size:
 *   the shapes, smaller (mask) - the texels on the inner side of the outline (seeds) - jump flooding, each texel finding
 *   its nearest seed - the field: how deep inside, how far outside, which way the outline is - the colour of the
 *   nearest shield.
 * Read by the shield's shader (the cut-stone faces follow the outline where shields have merged, mshaders-shield.frag)
 * and, on a dark map, drawn as the light the shields give the ground (in place of one round light each: Shields.lights).
 *
 * Desktop only: phones keep the shields as before (and the round lights). Test key mshaders-test-noshieldfield = as before.
 */
final class ShieldField{
    /** world units stored: inside (the faces reach no deeper), outside (the deepening of the dark reaches this far) */
    static final float capIn = 128f, capOut = 256f;
    static boolean usable;
    private static Pass down, seed, jump, field, colour, light, copy;
    private static FrameBuffer mask, seedA, seedB, fieldBuffer, colourBuffer, under;
    /** the light picture being made (Scene.drawGameLighting sets it while its extra lights are drawn), or null */
    static FrameBuffer lightTarget;
    /** this frame's field is made (cleared at the start of every draw of the world: Shields' Trigger.draw) */
    private static boolean built;
    private static long builtFrame = -1;
    /** for the light: how strong (Shields.lights), and whether it is wanted this frame */
    static float lightStrength;
    static boolean lightWanted;
    private static float worldX, worldY;

    static final Runnable build = ShieldField::build;
    /** the shields' light, drawn into the light picture (Vars.renderer.lights.add) */
    static final Runnable lightRun = () -> drawLight(0f);

    private ShieldField(){}

    /** A pass: one shader, its uniforms set by the code given. */
    private static class Pass extends Shader{
        Runnable set = () -> {};

        Pass(String vert, String frag){
            super(vert, frag);
        }

        @Override
        public void apply(){
            set.run();
        }
    }

    static void init(){
        if(Vars.mobile || Vars.headless) return;
        try{
            String vert = ShaderMod.source("screenspace.vert"), frag = ShaderMod.source("mshaders-shieldfield.frag");
            down = new Pass(vert, "#define PASS_DOWN\n" + frag);
            seed = new Pass(vert, "#define PASS_SEED\n" + frag);
            jump = new Pass(vert, "#define PASS_JUMP\n" + frag);
            field = new Pass(vert, "#define PASS_FIELD\n" + frag);
            colour = new Pass(vert, "#define PASS_COLOR\n" + frag);
            light = new Pass(vert, "#define PASS_LIGHT\n" + frag);
            copy = new Pass(vert, "#define PASS_COPY\n" + frag);
            mask = new FrameBuffer(2, 2);
            seedA = new FrameBuffer(2, 2);
            seedB = new FrameBuffer(2, 2);
            fieldBuffer = new FrameBuffer(2, 2);
            colourBuffer = new FrameBuffer(2, 2);
            under = new FrameBuffer(2, 2);
            // the places packed into bytes must never be blended between texels
            seedA.getTexture().setFilter(TextureFilter.nearest, TextureFilter.nearest);
            seedB.getTexture().setFilter(TextureFilter.nearest, TextureFilter.nearest);
            mask.getTexture().setFilter(TextureFilter.nearest, TextureFilter.nearest);
            usable = true;
        }catch(Throwable t){
            Log.err("[mshaders] shield outline field unavailable, shields are shaded as before", t);
            usable = false;
        }
    }

    /** For the shield's own shader: the source with the field's code switched on (only where the field is made). */
    static Fi withField(Fi source){
        if(!usable) return source;
        return new Fi(source.path(), source.type()){
            @Override
            public String readString(){
                return "#define MSH_FIELD\n" + source.readString();
            }

            @Override
            public String readString(String charset){
                return "#define MSH_FIELD\n" + source.readString(charset);
            }
        };
    }

    static boolean on(){
        return usable && !Core.settings.getBool("mshaders-test-noshieldfield", false);
    }

    /** Called at the start of every draw of the world. */
    static void frameStart(){
        built = false;
        lightWanted = false;
    }

    /** This frame's field, or null. */
    static Texture now(){
        return built && builtFrame == Core.graphics.getFrameId() ? fieldBuffer.getTexture() : null;
    }

    /** world units per texel of the field (x) */
    static float texelWorld(){
        return worldX;
    }

    private static void build(){
        if(!on()) return;
        FrameBuffer eb = Vars.renderer.effectBuffer;
        if(eb == null || !eb.isBound()) return;
        Clock.begin("shieldfield");
        Draw.flush();
        int w = Math.max(eb.getWidth() / 4, 1), h = Math.max(eb.getHeight() / 4, 1);
        mask.resize(w, h);
        seedA.resize(w, h);
        seedB.resize(w, h);
        fieldBuffer.resize(w, h);
        colourBuffer.resize(w, h);
        worldX = Core.camera.width / w;
        worldY = Core.camera.height / h;
        float srcX = 1f / eb.getWidth(), srcY = 1f / eb.getHeight();
        boolean done = false;
        try{
            Blending.disabled.apply();
            // the shapes, a quarter of the size (the effect buffer stays bound under these: begin/end nest)
            down.set = () -> down.setUniformf("u_src", srcX, srcY);
            mask.begin();
            Draw.blit(eb.getTexture(), down);
            mask.end();

            seed.set = () -> {
                seed.setUniformi("u_mask", 0);
                seed.setUniformf("u_src", 1f / w, 1f / h);
                seed.setUniformf("u_size", w, h);
            };
            seedA.begin();
            Draw.blit(mask.getTexture(), seed);
            seedA.end();

            // jumps from as far as the field must reach (or the size of the picture) down to one texel, and one more
            int need = (int)Math.ceil(capOut / Math.max(Math.min(worldX, worldY), 0.001f));
            int first = Integer.highestOneBit(Math.max(Math.min(need, Math.max(w, h)), 1));
            FrameBuffer from = seedA, to = seedB;
            for(int s = first; ; s /= 2){
                int stepNow = Math.max(s, 1);
                jump.set = () -> {
                    jump.setUniformf("u_size", w, h);
                    jump.setUniformf("u_step", stepNow);
                    jump.setUniformf("u_world", worldX, worldY);
                };
                to.begin();
                Draw.blit(from.getTexture(), jump);
                to.end();
                FrameBuffer t = from;
                from = to;
                to = t;
                if(s <= 0) break;
                // (the one after the step of 1: once more at 1, which mends most of jump flooding's few misses)
                if(s == 1) s = 0;
            }
            FrameBuffer seeds = from;

            mask.getTexture().bind(1);
            Gl.activeTexture(Gl.texture0);
            field.set = () -> {
                field.setUniformi("u_mask", 1);
                field.setUniformf("u_size", w, h);
                field.setUniformf("u_world", worldX, worldY);
                field.setUniformf("u_cap", capIn, capOut);
            };
            fieldBuffer.begin();
            Draw.blit(seeds.getTexture(), field);
            fieldBuffer.end();

            mask.getTexture().bind(1);
            Gl.activeTexture(Gl.texture0);
            colour.set = () -> {
                colour.setUniformi("u_mask", 1);
                colour.setUniformf("u_size", w, h);
            };
            colourBuffer.begin();
            Draw.blit(seeds.getTexture(), colour);
            colourBuffer.end();
            done = true;
        }catch(Throwable t){
            Log.err("[mshaders] the shield outline field failed, shields are shaded as before", t);
            usable = false;
        }finally{
            // the game lays the shields over the screen without setting the blending itself
            Blending.normal.apply();
            Gl.activeTexture(Gl.texture0);
            Clock.end();
        }
        built = done;
        builtFrame = Core.graphics.getFrameId();
    }

    /** The shields' light into the bound light picture (mode 0), or into the picture of how near light is (mode 1). */
    private static void drawLight(float mode){
        if(now() == null) return;
        Draw.flush();
        colourBuffer.getTexture().bind(1);
        Gl.activeTexture(Gl.texture0);
        light.set = () -> {
            light.setUniformi("u_mask", 1);
            light.setUniformf("u_cap", capIn, capOut);
            light.setUniformf("u_strength", lightStrength);
            light.setUniformf("u_mode", mode);
        };
        if(mode < 0.5f){
            // The light picture keeps the colour as it is (not times the amount), the amount in alpha. Blended normally,
            // the shield's light left colour x amount where no other light was - a dim colour, so the light went greyish
            // there and the edge of the core's round light stood out as a hard half circle ("the half-circle mark at
            // the edge of the core's light"). Blending cannot mix such colours rightly (it would need a division by
            // what is already there), so where the picture is known (Scene's, the mod's lights on) it is copied, and the
            // shader writes the whole of it again: amount a + b - ab (light on light, no edge where another light rises
            // above), colour the mean of the two weighted by how much each gives - and where the shield gives no
            // light, exactly what was there. Lights drawn after this one meet it with max, as before (those beyond the
            // light limit). On the game's own light renderer (the mod's lights off) it is blended as the game would.
            FrameBuffer target = lightTarget;
            if(target != null && target.isBound() && !Core.settings.getBool("mshaders-test-shieldlight-oldcolor", false)){
                target.end();
                under.resize(target.getWidth(), target.getHeight());
                Blending.disabled.apply();
                under.begin();
                Draw.blit(target.getTexture(), copy);
                under.end();
                target.begin();
                colourBuffer.getTexture().bind(1);
                under.getTexture().bind(2);
                Gl.activeTexture(Gl.texture0);
                light.set = () -> {
                    light.setUniformi("u_mask", 1);
                    light.setUniformi("u_under", 2);
                    light.setUniformf("u_cap", capIn, capOut);
                    light.setUniformf("u_strength", lightStrength);
                    light.setUniformf("u_mode", 2f);
                };
                Draw.blit(fieldBuffer.getTexture(), light);
                Blending.normal.apply();
                return;
            }
        }
        Draw.blit(fieldBuffer.getTexture(), light);
    }

    /** Scene, deepening the dark: the shields count as light near, far around them (as the round lights did). */
    static void drawNear(FrameBuffer near){
        if(!lightWanted || now() == null) return;
        Draw.flush();
        near.begin();
        Blending.normal.apply();
        Gl.blendEquationSeparate(Gl.max, Gl.max);
        drawLight(1f);
        Gl.blendEquationSeparate(Gl.funcAdd, Gl.funcAdd);
        near.end();
        Blending.disabled.apply();
    }
}
