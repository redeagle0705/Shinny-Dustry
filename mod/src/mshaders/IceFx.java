package mshaders;

import arc.*;
import arc.graphics.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;
import mindustry.graphics.CacheLayer.*;
import mindustry.graphics.Shaders.*;
import mindustry.world.*;

/**
 * Ice floor with a shader of its own.
 * The game draws floors in "cache layers"; a layer can have a shader (that is how water, tar and slag are animated,
 * graphics/CacheLayer.java:85-112), and CacheLayer.add() is the game's own way for a mod to add one. So the ice floors
 * are moved into a new layer whose shader is mshaders-ice.frag. Switched off, they go back to the normal layer and the
 * game draws them exactly as before.
 */
public class IceFx{
    private static IceFx current;
    private ShaderLayer layer;
    private Block[] floors;
    private boolean applied;

    public boolean ready(){
        return layer != null;
    }

    /** The ice's own layer (null when there is none). */
    static CacheLayer layer(){
        return current == null ? null : current.layer;
    }

    /** Whether the ice floors belong in this layer: switched on, and not drawn with the ground (FloorFx.iceMerged). */
    private static boolean wanted(){
        return Core.settings.getBool(ShaderMod.iceOn, true) && !FloorFx.iceMerged();
    }

    public void init(Scene scene){
        current = this;
        try{
            layer = new ShaderLayer(new IceShader(scene), false){
                // timed for the developer option "time of each step"
                @Override
                public void begin(){
                    Clock.begin("ice");
                    super.begin();
                }

                @Override
                public void end(){
                    super.end();
                    FloorFx.plainOresDone();
                    Clock.end();
                }
            };
        }catch(Throwable t){
            layer = null;
            Log.err("[mshaders] ice shader unavailable, ice stays as it is", t);
            return;
        }
        // ice-snow is left out on purpose: it is snow with lumps of ice, and gloss over snow looks wrong
        floors = new Block[]{Blocks.ice, Blocks.redIce};
        CacheLayer.add(layer);
        apply(wanted());
        Events.run(Trigger.preDraw, () -> {
            boolean on = wanted();
            if(on != applied) apply(on);
        });
    }

    /** Moves the ice floors into the shader layer or back; the floor has to be cached again for that to show. */
    private void apply(boolean on){
        applied = on;
        CacheLayer ground = FloorFx.layer();
        for(Block floor : floors){
            // leave it alone if another mod has put the floor into a layer of its own (the ground's layer is ours to take
            // it from: FloorFx gives it up in the same frame, in whichever order the two run)
            if(on){
                if(floor.cacheLayer == CacheLayer.normal || (ground != null && floor.cacheLayer == ground)) floor.cacheLayer = layer;
            }else if(floor.cacheLayer == layer){
                floor.cacheLayer = CacheLayer.normal;
            }
        }
        if(ShaderMod.inWorld()) Vars.renderer.blocks.floor.reload();
    }

    static class IceShader extends SurfaceShader{
        final Scene scene;

        IceShader(Scene scene){
            super(ShaderMod.source("screenspace.vert"), ShaderMod.source("mshaders-ice.frag"));
            this.scene = scene;
        }

        @Override
        public void apply(){
            // the ores lying on the ice (units 6 and 7) - first: a pending upload of their picture binds it to unit 2
            // on the way, where the mirror is bound next (after, it took the mirror's place for that frame)
            FloorFx.bindOres(this, 6, 7);
            boolean mirror = Core.settings.getBool(ShaderMod.reflectOn, true) && scene.bindReflection(this);
            if(hasUniform("u_reflect")) setUniformf("u_reflect", mirror ? ShaderMod.percent(ShaderMod.reflectStrength, 100) : 0f);
            super.apply(); // u_campos, u_resolution, u_time, u_noise; ends with texture unit 0 active
            if(hasUniform("u_ice")) setUniformf("u_ice", ShaderMod.percent(ShaderMod.iceStrength, 100));        }
    }
}
