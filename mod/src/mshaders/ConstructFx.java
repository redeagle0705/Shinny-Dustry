package mshaders;

import arc.*;
import arc.graphics.gl.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;

/** Construction and unit production, printed bottom-up along Builds.java's head line. Client-side draw state only. */
public class ConstructFx{
    public static final String setting = "mshaders-construct", heatSetting = "mshaders-construct-heat", flipSetting = "mshaders-construct-flip";
    static Shaders.BlockBuildShader origBlock, fancyBlock;
    static Shaders.UnitBuildShader origUnit, fancyUnit;
    static float strength = 1f, upSign = 1f;

    static float gtime(){ return Time.time % 2520f; }

    static class Block extends Shaders.BlockBuildShader{
        @Override
        protected String preprocess(String source, boolean fragment){
            if(fragment) source = ShaderMod.source("mshaders-blockbuild.frag");
            return super.preprocess(source, fragment);
        }
        @Override
        public void apply(){
            super.apply();
            if(hasUniform("u_gtime")) setUniformf("u_gtime", gtime());
            if(hasUniform("u_upsign")) setUniformf("u_upsign", upSign);
            if(hasUniform("u_strength")) setUniformf("u_strength", strength);
            boolean frame = Assembly.frameFor(region, time);
            if(hasUniform("u_frame")) setUniformf("u_frame", frame ? 1f : 0f);
            if(hasUniform("u_rimonly")) setUniformf("u_rimonly", Assembly.rimOnly ? 1f : 0f);
            // (base first, then what turns on it: each layer printed over its own half)
            if(frame) setUniformf("u_progress", Assembly.layerProgress(region, progress));
        }
    }

    static class Unit extends Shaders.UnitBuildShader{
        @Override
        protected String preprocess(String source, boolean fragment){
            if(fragment) source = ShaderMod.source("mshaders-unitbuild.frag");
            return super.preprocess(source, fragment);
        }
        @Override
        public void apply(){
            super.apply();
            if(hasUniform("u_gtime")) setUniformf("u_gtime", gtime());
            if(hasUniform("u_strength")) setUniformf("u_strength", strength);
            // (a unit put together in its factory: only the frame, the pieces are carried in by FactoryAssembly; in a
            // reconstructor the frame is the slot its new feet and body are printed into - ReconAssembly prints them
            // through this shader itself, from a copy of each region, never framed)
            // (by the factory or reconstructor itself - accent coloured -, not a payload deconstructor taking one of
            // that type apart, Pal.remove)
            boolean framed = FactoryAssembly.frameFor(region) && !(color.r == Pal.remove.r && color.g == Pal.remove.g && color.b == Pal.remove.b);
            if(hasUniform("u_frame")) setUniformf("u_frame", framed ? 1f : 0f);
            // (its parts stack on it one by one: the whole unit stays blueprint under them)
            if(framed) setUniformf("u_progress", 0f);
        }
    }

    /** From ShaderMod.init(), after the headless return (next to Builds.install(), line ~171). */
    static void init(){
        origBlock = Shaders.blockbuild;
        origUnit = Shaders.build;
        try{ fancyBlock = new Block(); }catch(Throwable e){ fancyBlock = null; Log.err("[mshaders] construct block shader unavailable, keeping the built-in one", e); }
        try{ fancyUnit = new Unit(); }catch(Throwable e){ fancyUnit = null; Log.err("[mshaders] construct unit shader unavailable, keeping the built-in one", e); }
        Events.run(Trigger.preDraw, ConstructFx::sync);
    }

    /** Before any batch each frame; only swaps a static that still points at one of our two copies (other mods win). */
    static void sync(){
        boolean on = Core.settings.getBool(setting, true);
        strength = ShaderMod.percent(heatSetting, 100);
        upSign = Core.settings.getBool(flipSetting, false) ? -1f : 1f;
        if(fancyBlock != null){
            Shaders.BlockBuildShader want = on ? fancyBlock : origBlock, other = on ? origBlock : fancyBlock;
            if(Shaders.blockbuild == other) Shaders.blockbuild = want;
        }
        if(fancyUnit != null){
            Shaders.UnitBuildShader want = on ? fancyUnit : origUnit, other = on ? origUnit : fancyUnit;
            if(Shaders.build == other) Shaders.build = want;
        }
    }

    static boolean unitsActive(){ return fancyUnit != null && Shaders.build == fancyUnit; }

    static boolean blocksActive(){ return fancyBlock != null && Shaders.blockbuild == fancyBlock; }
}
