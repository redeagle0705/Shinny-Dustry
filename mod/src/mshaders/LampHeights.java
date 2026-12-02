package mshaders;

import arc.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

/**
 * How high each lamp (LightBlock: the illuminator) hangs, as the player sets it - on this computer only, nothing goes
 * to the server or into the save. The game has its lamps on the ground: a wall beside one cut its light off like a
 * door. A lamp on a pole shines over the blocks instead: their tops are lit, and they throw short shadows away from
 * it, longer the further from it (the same as the glow of a flying unit: LightTap, mshaders-light.frag).
 *
 * Kept by map (a campaign sector, or a map by its name and size) and tile, in half tiles; a lamp nobody has set hangs
 * at the height of the setting "lamps: height" (4 tiles to begin with). 0 = on the ground, as the game has it.
 * Set from the lamp's own config (the colour button, and next to it a slider): see {@link #install}.
 */
public class LampHeights{
    /** The highest a lamp can be set, in half tiles (8 tiles). */
    static final int most = 16;
    private static final IntIntMap heights = new IntIntMap();
    private static String world = null;

    /** Gives every plain lamp block a height slider in its config. @return how many kinds of lamps have one */
    static int install(){
        Events.on(WorldLoadEvent.class, e -> load());
        // a lamp taken down or destroyed: the next one built there starts from the setting again
        Events.on(BlockBuildEndEvent.class, e -> {
            if(e.breaking && e.tile != null) forget(e.tile.pos());
        });
        Events.on(BlockDestroyEvent.class, e -> {
            if(e.tile != null && e.tile.build instanceof LightBlock.LightBuild) forget(e.tile.pos());
        });
        int n = 0;
        for(Block block : Vars.content.blocks()){
            if(!(block instanceof LightBlock lamp) || block.buildType == null) continue;
            // only where the game's own lamp building is used (a mod's lamp with a building of its own is left as it is;
            // its light still hangs at the set height)
            if(block.buildType.get().getClass() != LightBlock.LightBuild.class) continue;
            lamp.buildType = () -> lamp.new LightBuild(){
                @Override
                public void buildConfiguration(Table table){
                    super.buildConfiguration(table);
                    LampHeights.heightControl(this, table);
                }
            };
            n++;
        }
        return n;
    }

    /** The slider next to the colour button: the height of this lamp, with what it is now written beside it. */
    static void heightControl(Building lamp, Table table){
        int now = halves(lamp);
        Label label = new Label(text(now));
        table.table(Styles.black5, t -> {
            t.margin(4f, 8f, 4f, 8f);
            Slider slider = t.slider(0, most, 1, now, v -> {
                set(lamp, (int)v);
                label.setText(text((int)v));
            }).width(140f).get();
            slider.setValue(now);
            t.add(label).width(84f).padLeft(8f).left();
        }).height(40f).padLeft(4f);
    }

    private static String text(int halves){
        return halves <= 0 ? Core.bundle.get("mshaders.lamp-ground", "ground") : Core.bundle.format("mshaders.lamp-high", Strings.autoFixed(halves / 2f, 1));
    }

    /** How high the light of that building hangs, in world units: 0 for anything not a lamp, or a lamp on the ground. */
    static float of(Building build){
        if(!(build instanceof LightBlock.LightBuild)) return 0f;
        return halves(build) * Vars.tilesize / 2f;
    }

    /** The height of that lamp in half tiles: as set for it, else the setting. */
    static int halves(Building lamp){
        check();
        int set = heights.get(lamp.tile.pos(), -1);
        return set >= 0 ? set : Math.max(Core.settings.getInt(ShaderMod.lampHeight, 8), 0);
    }

    static void set(Building lamp, int halves){
        check();
        heights.put(lamp.tile.pos(), Math.max(0, Math.min(halves, most)));
        save();
    }

    private static void forget(int pos){
        check();
        if(heights.containsKey(pos)){
            heights.remove(pos);
            save();
        }
    }

    /** This map: a campaign sector by planet and number, any other map by its name and size. */
    private static String worldKey(){
        if(Vars.state.rules.sector != null) return "sector-" + Vars.state.rules.sector.planet.name + "-" + Vars.state.rules.sector.id;
        String name = Vars.state.map == null ? "map" : Vars.state.map.name();
        return "map-" + name.replaceAll("[^A-Za-z0-9가-힣_-]", "_") + "-" + Vars.world.width() + "x" + Vars.world.height();
    }

    /** (the world may have changed under us without a load event: a new game started from the editor, say) */
    private static void check(){
        // (once a frame: asked for every lamp's light)
        long frame = Core.graphics.getFrameId();
        if(frame == checked && world != null) return;
        checked = frame;
        if(world == null || !world.equals(worldKey())) load();
    }

    private static long checked = -1;

    private static void load(){
        heights.clear();
        world = worldKey();
        String saved = Core.settings.getString("mshaders-lamps-" + world, "");
        if(saved.isEmpty()) return;
        for(String pair : saved.split(",")){
            int at = pair.indexOf(':');
            if(at <= 0) continue;
            try{
                heights.put(Integer.parseInt(pair.substring(0, at)), Integer.parseInt(pair.substring(at + 1)));
            }catch(NumberFormatException ignored){
            }
        }
    }

    private static void save(){
        StringBuilder b = new StringBuilder();
        for(IntIntMap.Entry e : heights){
            if(b.length() > 0) b.append(',');
            b.append(e.key).append(':').append(e.value);
        }
        if(b.length() == 0) Core.settings.remove("mshaders-lamps-" + world);
        else Core.settings.put("mshaders-lamps-" + world, b.toString());
    }
}
