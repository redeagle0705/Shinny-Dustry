package mshaders;

import arc.*;
import arc.struct.*;
import mindustry.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.*;

/**
 * Whether units and cores give off light at all ("lights with a reason": only factories, lamps and shots). The game
 * draws a unit's light by UnitType.lightRadius (UnitType.drawLight) and a core's by CoreBlock.lightRadius
 * (CoreBuild.drawLight); switched off, that radius is set to 0 - so there is no such light anywhere, in this mod's
 * lighting or in the game's own on a dark map - and put back as it was when switched on again.
 */
public class OwnLights{
    private static final ObjectFloatMap<UnitType> unitRadius = new ObjectFloatMap<>();
    private static final ObjectFloatMap<Block> coreRadius = new ObjectFloatMap<>();
    private static int applied = -1;

    /** Called every update; does something only when one of the two settings has changed (or the first time). */
    public static void apply(){
        boolean units = Core.settings.getBool(ShaderMod.lightFromUnits, true), cores = Core.settings.getBool(ShaderMod.lightFromCores, true);
        int now = (units ? 1 : 0) | (cores ? 2 : 0);
        if(now == applied) return;
        applied = now;
        for(UnitType type : Vars.content.units()){
            if(!unitRadius.containsKey(type)) unitRadius.put(type, type.lightRadius);
            type.lightRadius = units ? unitRadius.get(type, type.lightRadius) : 0f;
        }
        for(Block block : Vars.content.blocks()){
            if(!(block instanceof CoreBlock)) continue;
            if(!coreRadius.containsKey(block)) coreRadius.put(block, block.lightRadius);
            block.lightRadius = cores ? coreRadius.get(block, block.lightRadius) : 0f;
        }
    }
}
