package mshaders;

import arc.*;
import arc.math.geom.*;
import arc.scene.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.input.*;

/**
 * Developer option "RTS check": for finding out why unit selection sometimes does nothing in a multiplayer game (the
 * maker: "in multiplayer, joining through Steam above all, the RTS control goes dead now and then - units can't be
 * selected").
 *
 * The game turns command mode off every frame unless no block is held, no text field has the keyboard, no dialog is
 * open and the player's unit does not boost on the same key (DesktopInput.update); a press on the map only counts when
 * no UI element is under the mouse (scene.hasMouse); and a drag picks units from the team's unit tree
 * (TeamData.tree), which leaves out any unit outside the bounds it was made with. Each of these is shown on screen,
 * and every press and drag in command mode is written to the game's log (last_log.txt) with what got in its way.
 *
 * Read in Trigger.preDraw, every frame: Trigger.update comes with the game's calculation, which a mod may run less
 * often than frames are drawn (Fast Logic's smooth frames), and would miss presses.
 */
public class RtsProbe{
    static String status = "";
    private static String lastLogged = "";
    private static boolean pressed;
    private static float pressX, pressY;
    private static final Rect wb = new Rect();

    static boolean on(){
        return Core.settings.getBool(ShaderMod.devRts, false);
    }

    static void install(){
        Events.run(Trigger.preDraw, RtsProbe::frame);
        // The fix (always on, not only with the check): the menu scene runs in the game's own state, so each team's
        // unit tree gets made with the menu world's size; joining a server keeps that state (NetworkIO.loadWorld sets
        // the rules and the map but not the teams), and the tree, made only once, then leaves out every unit beyond
        // the small menu world - a drag picks nothing (seen: tree 1460x884 in a map of 3380x3700). A tree that does
        // not fit the world is dropped here; the game makes it anew at the right size the next time it is asked.
        Events.on(WorldLoadEvent.class, e -> fixTrees());
        Events.run(Trigger.update, RtsProbe::fixTrees);
    }

    private static final Rect fixBounds = new Rect();

    static void fixTrees(){
        if(Vars.world == null || Vars.state == null || Vars.state.teams == null || Vars.world.width() == 0) return;
        Vars.world.getQuadBounds(fixBounds);
        fixTeams(Vars.state.teams.present);
        fixTeams(Vars.state.teams.active);
    }

    private static void fixTeams(Seq<mindustry.game.Teams.TeamData> list){
        for(int i = 0; i < list.size; i++){
            var data = list.get(i);
            var tree = data.unitTree;
            if(tree == null) continue;
            Rect b = tree.bounds;
            if(b.x != fixBounds.x || b.y != fixBounds.y || b.width != fixBounds.width || b.height != fixBounds.height){
                Log.info("[mshaders] unit tree of team @ was @ in a world of @ - made anew", data.team.name, rect(b), rect(fixBounds));
                data.unitTree = null;
            }
        }
    }

    private static void frame(){
        if(!on() || !Vars.state.isGame() || Vars.control == null || Vars.control.input == null || Vars.player == null){
            status = "";
            return;
        }
        var input = Vars.control.input;
        var scene = Core.scene;

        // what keeps command mode off
        Seq<String> off = new Seq<>();
        if(input.block != null) off.add("block in hand: " + input.block.name);
        if(scene.hasField()) off.add("text field has the keyboard: " + describe(scene.getKeyboardFocus()));
        if(scene.hasDialog()) off.add("dialog open: " + describe(scene.getDialog()));
        Unit unit = Vars.player.unit();
        if(unit != null && !Vars.player.dead() && unit.type.canBoost && Binding.commandMode.value.key == Binding.boost.value.key){
            off.add("unit " + unit.type.name + " boosts on the command key");
        }
        var tree = Vars.player.team().data().tree();
        Vars.world.getQuadBounds(wb);
        boolean treeOk = tree.bounds.contains(wb.x + 1f, wb.y + 1f) && tree.bounds.contains(wb.x + wb.width - 1f, wb.y + wb.height - 1f);
        String state = "RTS: command mode " + (input.commandMode ? "on" : "off") + (off.isEmpty() ? "" : " - " + off.toString(", "))
            + (treeOk ? "" : ", unit tree " + rect(tree.bounds) + " smaller than the map " + rect(wb))
            + ", selected " + input.selectedUnits.size;
        status = state;
        // (logged when what is in the way changes, not every frame)
        String key = off.toString(",") + treeOk;
        if(!key.equals(lastLogged)){
            lastLogged = key;
            Log.info("[mshaders] rts check: @", state);
        }

        // a press on the map in command mode, and the drag it starts
        if(Core.input.keyTap(Binding.select)){
            Element hit = scene.hit(Core.input.mouseX(), Core.input.mouseY(), true);
            if(input.commandMode || hit != null){
                Log.info("[mshaders] rts check: press at tile @,@, command mode @, UI under the mouse: @",
                    (int)(Core.input.mouseWorldX() / Vars.tilesize), (int)(Core.input.mouseWorldY() / Vars.tilesize), input.commandMode,
                    hit == null ? "none" : describe(hit) + " (the press does not reach the map)");
            }
            pressed = input.commandMode && hit == null;
            pressX = Core.input.mouseWorldX();
            pressY = Core.input.mouseWorldY();
        }
        if(pressed && Core.input.keyRelease(Binding.select)){
            pressed = false;
            float x = Math.min(pressX, Core.input.mouseWorldX()), y = Math.min(pressY, Core.input.mouseWorldY());
            float w = Math.abs(pressX - Core.input.mouseWorldX()), h = Math.abs(pressY - Core.input.mouseWorldY());
            // the units of the team in the box, counted one by one - against what the game picked
            int inBox = 0, commandable = 0, outsideTree = 0;
            for(Unit u : Vars.player.team().data().units){
                if(u.x < x - 4f || u.y < y - 4f || u.x > x + w + 4f || u.y > y + h + 4f) continue;
                inBox++;
                if(u.isCommandable()) commandable++;
                if(!tree.bounds.contains(u.x, u.y)) outsideTree++;
            }
            Log.info("[mshaders] rts check: drag over @x@ tiles: units of the team in it @, can be commanded @, outside the unit tree @; selected now @",
                Math.max(1, (int)(w / Vars.tilesize)), Math.max(1, (int)(h / Vars.tilesize)), inBox, commandable, outsideTree, input.selectedUnits.size);
        }
    }

    private static String describe(Element e){
        if(e == null) return "-";
        String name = e.name != null ? e.name : e.getClass().getSimpleName();
        if(name.isEmpty()) name = e.getClass().getName();
        Element p = e.parent;
        // (and where it sits: its first named parent)
        while(p != null && p.name == null) p = p.parent;
        return name + (p != null ? " in " + p.name : "");
    }

    private static String rect(Rect r){
        return (int)r.x + "," + (int)r.y + " " + (int)r.width + "x" + (int)r.height;
    }
}
