package mshaders;

import arc.*;
import arc.struct.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.units.*;

/**
 * The few buildings the per-frame draws look for (construction sites, unit factories and reconstructors,
 * repair points). The building group is walked again only when one of these can have come or gone: a tile
 * whose building, before or after the change, is one of them, or a world loaded. (Any tile change at all came
 * every frame in a battle.) Kept in order of building id, so the order does not depend on how the group
 * shuffles itself as other buildings come and go.
 */
final class BuildScan{
    static final Seq<Building> sites = new Seq<>(false), factories = new Seq<>(false), repairs = new Seq<>(false);
    private static boolean dirty = true;
    private static int lastSize = -1;

    static{
        Events.on(TilePreChangeEvent.class, e -> { if(wanted(e.tile.build)) dirty = true; });
        Events.on(TileChangeEvent.class, e -> { if(wanted(e.tile.build)) dirty = true; });
        Events.on(BuildTeamChangeEvent.class, e -> { if(wanted(e.build)) dirty = true; });
        Events.on(WorldLoadEvent.class, e -> dirty = true);
    }

    private BuildScan(){}

    /** construction sites, in the building group's order */
    static Seq<Building> sites(){ refresh(); return sites; }
    /** unit factories and reconstructors, in the building group's order */
    static Seq<Building> factories(){ refresh(); return factories; }
    /** repair points, in the building group's order */
    static Seq<Building> repairs(){ refresh(); return repairs; }

    private static boolean wanted(Building b){
        return b instanceof ConstructBlock.ConstructBuild || b instanceof UnitFactory.UnitFactoryBuild
            || b instanceof Reconstructor.ReconstructorBuild || b instanceof RepairTurret.RepairPointBuild;
    }

    private static void refresh(){
        // (test: walk every building again each time)
        boolean test = Core.settings.getBool("mshaders-test-oldscan", false);
        if(!dirty && !test){
            // (a world made without its events - generated - is caught here: one gone from its group)
            if(lastSize == Groups.build.size() || !anyGone()) return;
        }
        dirty = false;
        lastSize = Groups.build.size();
        sites.clear();
        factories.clear();
        repairs.clear();
        Groups.build.each(b -> {
            if(b instanceof ConstructBlock.ConstructBuild) sites.add(b);
            else if(b instanceof UnitFactory.UnitFactoryBuild || b instanceof Reconstructor.ReconstructorBuild) factories.add(b);
            else if(b instanceof RepairTurret.RepairPointBuild) repairs.add(b);
        });
        sites.sort(byId);
        factories.sort(byId);
        repairs.sort(byId);
    }

    private static final java.util.Comparator<Building> byId = (a, b) -> Integer.compare(a.id, b.id);

    private static boolean gone(Building b){
        return b.tile == null || b.tile.build != b;
    }

    private static boolean anyGone(){
        lastSize = Groups.build.size();
        // (Building.isAdded is not kept for buildings: its tile is asked)
        for(int i = 0; i < sites.size; i++) if(gone(sites.get(i))) return true;
        for(int i = 0; i < factories.size; i++) if(gone(factories.get(i))) return true;
        for(int i = 0; i < repairs.size; i++) if(gone(repairs.get(i))) return true;
        return false;
    }
}
