package mshaders;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.sandbox.*;

import static mshaders.MenuSkit.*;

/**
 * More little plays behind the main menu (MenuSkit), after Factorio's menus; the maker chose them from a list: the polys
 * building a mine, a wave held at a wall, the alpha mining (and the crawler behind it), a launch pad, a patrol on Erekir.
 * Each is its world, its units' orders, and its timing: as the first play, the camera still in the middle.
 */
class MenuPlays{

    /** A play that can say where its units are (test kit: twice a second, with mshaders-test-menulog). */
    abstract static class Play extends Skit{
        int lastLog = -1;

        void log(float t, String what, Object... args){
            if(!arc.Core.settings.getBool("mshaders-test-menulog", false) || (int)(t * 2f) == lastLog) return;
            lastLog = (int)(t * 2f);
            Log.info("[mshaders] play t=@ @ | units @", Strings.fixed(t, 1), Strings.format(what, args), Groups.unit.size());
        }

        /** Tiles beyond the right edge of the screen now. */
        static float right(float beyond){
            return viewRight / Vars.tilesize + beyond;
        }
    }

    /** Never shoots (only the script says when). */
    abstract static class Calm extends AIController{
        final Vec2 to = new Vec2();

        @Override
        public void updateTargeting(){
            unit.isShooting = false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The polys build a mine (after Factorio's construction robots): out of the right a few polys fly in to a core on
     * bare ground and lay drills on two ore fields and the belts from them to the core; when all stands, the ore flows.
     */
    static class Build extends Play{
        static final int coreX = 44, coreY = 24;
        final Seq<Unit> polys = new Seq<>();
        Building core;
        float builtAt = -1f;

        @Override
        SectorPreset sector(){
            return SectorPresets.groundZero;
        }

        @Override
        void ground(){
            plain(31);
            // the drills go where the ground has ore of its own (the maker: "build on the resources already on the
            // ground"): the best row above the core and the best below it; only where there is none, a field is laid
            above = bestRun(27, 33, true);
            if(above == null){
                blob(Blocks.oreCopper, 65f, 30.5f, 5.5f, 2.6f, 5);
                above = bestRun(27, 33, true);
            }
            below = bestRun(14, 20, false);
            if(below == null){
                blob(Blocks.oreLead, 65f, 17.5f, 5.5f, 2.6f, 6);
                below = bestRun(14, 20, false);
            }
        }

        /** The drills' row (y, first x, how many), above or below the core: the most ore under a run of 2 to 4 drills. */
        int[] above, below;

        @Override
        float want(Tile t, int x, int y){
            // (a piece with ore where the drills go, above and below the core)
            boolean band = x >= 50 && x <= 80 && (y >= 27 && y <= 34 || y >= 14 && y <= 21);
            return band && !t.floor().isLiquid && t.overlay().itemDrop != null && t.overlay().itemDrop.hardness <= 3 ? 3f : 0f;
        }

        int[] bestRun(int y0, int y1, boolean up){
            int[] best = null;
            int bestScore = 0;
            for(int y = y0; y <= y1; y++){
                for(int x0 = 50; x0 <= 74; x0++){
                    int score = 0, n = 0;
                    for(int k = 0; k < 4; k++){
                        int x = x0 + k * 2;
                        if(x + 1 > 80) break;
                        int c = ore(x, y);
                        if(c < 2) break;
                        score += c;
                        n++;
                    }
                    // (nearer the core a little better: a shorter belt)
                    if(n >= 2 && score * 10 - x0 > bestScore){
                        bestScore = score * 10 - x0;
                        best = new int[]{y, x0, n};
                    }
                }
            }
            return best;
        }

        /** How many tiles under a drill at that tile (2x2 from it) have an ore a drill can take. */
        int ore(int x, int y){
            int c = 0;
            for(int dy = 0; dy < 2; dy++){
                for(int dx = 0; dx < 2; dx++){
                    Tile t = tiles.get(x + dx, y + dy);
                    if(t != null && t.block() == Blocks.air && t.overlay().itemDrop != null && t.overlay().itemDrop.hardness <= 3) c++;
                }
            }
            return c;
        }

        /** The drill for the ore under it: the pneumatic one for titanium, else the first. */
        Block drill(int x, int y){
            int hard = 0;
            for(int dy = 0; dy < 2; dy++){
                for(int dx = 0; dx < 2; dx++){
                    Tile t = Vars.world.tile(x + dx, y + dy);
                    if(t != null && t.overlay().itemDrop != null) hard = Math.max(hard, t.overlay().itemDrop.hardness);
                }
            }
            return hard > 2 ? Blocks.pneumaticDrill : Blocks.mechanicalDrill;
        }

        @Override
        void rules(Rules r){
            // (building takes nothing: there is no core with items to take it from at the start)
            r.teams.get(us).infiniteResources = true;
            // (quicker than in a game - a play is short)
            r.teams.get(us).buildSpeedMultiplier = 0.35f;
        }

        @Override
        void place(){
            core = put(Blocks.coreShard, coreX, coreY, 0);
            // two polys to each field: one lays the drills, the other the belt from them to the core
            Seq<Seq<BuildPlan>> jobs = new Seq<>();
            for(int[] run : new int[][]{above, below}){
                if(run == null) continue;
                boolean up = run == above;
                int yd = run[0], x0 = run[1], n = run[2];
                Seq<BuildPlan> drills = new Seq<>(), belt = new Seq<>();
                for(int k = 0; k < n; k++) drills.add(new BuildPlan(x0 + k * 2, yd, 0, drill(x0 + k * 2, yd)));
                // the belt along the drills on the core's side of them, then down or up into the core
                int yb = up ? yd - 1 : yd + 2;
                for(int x = x0 + n * 2 - 1; x >= coreX + 1; x--) belt.add(new BuildPlan(x, yb, 2, Blocks.conveyor));
                if(up){
                    for(int y = yb; y >= coreY + 2; y--) belt.add(new BuildPlan(coreX, y, 3, Blocks.conveyor));
                }else{
                    for(int y = yb; y <= coreY - 2; y++) belt.add(new BuildPlan(coreX, y, 1, Blocks.conveyor));
                }
                jobs.add(drills);
                jobs.add(belt);
            }
            for(int i = 0; i < jobs.size; i++){
                Unit p = spawn(UnitTypes.poly, us, right(2f + i * 2.5f), coreY + (i < 2 ? 5f : -5f) + Mathf.range(2f), 180f);
                p.health = 1e9f;
                for(BuildPlan plan : jobs.get(i)) p.addBuild(plan);
                p.controller(new Builder(coreX + 4f + i * 1.5f, coreY + (i % 2 == 0 ? 3f : -3f)));
                polys.add(p);
            }
        }

        @Override
        void update(float t){
            // (the player is of our team, and with a core of its team the game brings it back to life at it - an alpha out of
            // the core in the play: its time dead is kept short of the second it waits. Not by setting the player to
            // another team - then our blocks were "theirs" and showed so: "the yellow marks")
            Vars.player.deathTimer = 0f;
            boolean busy = polys.contains(p -> !gone(p) && p.plans.size > 0);
            if(!busy && builtAt < 0f && t > 1f){
                builtAt = t;
                // a little while to see the ore flow, then over
                endAt = t + 12f;
            }
            log(t, "build: polys busy @, core items @", busy, core == null ? 0 : core.items.total());
        }
    }

    /** A poly: to whatever it builds now, close above it; when all is built, idling about near the core. */
    static class Builder extends Calm{
        final float homeX, homeY, phase = Mathf.random(10f);

        Builder(float homeX, float homeY){
            this.homeX = homeX;
            this.homeY = homeY;
        }

        @Override
        public void updateMovement(){
            BuildPlan p = unit.buildPlan();
            if(p != null){
                go(unit, to, p.drawx() / Vars.tilesize, p.drawy() / Vars.tilesize + 2.5f, unit.speed());
                // (building only once there, not from afar on the way)
                unit.updateBuilding = unit.within(p.drawx(), p.drawy() + 2.5f * Vars.tilesize, 3f * Vars.tilesize);
                unit.lookAt(p.drawx(), p.drawy());
            }else{
                float k = Time.time / 70f + phase;
                go(unit, to, homeX + Mathf.sin(k) * 3f, homeY + Mathf.cos(k * 0.7f) * 2f, unit.speed() * 0.4f);
                faceMovement();
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A wave held at a wall (after Factorio's biters at the turret line): a wall across the screen, duos behind it; from
     * the right daggers, then flares, then two maces that burn through one block of the wall - and there it ends.
     */
    static class Wave extends Play{
        static final int wallX = 64;
        final Seq<Unit> enemies = new Seq<>();
        Building weak;
        int wave;
        boolean broke;

        @Override
        SectorPreset sector(){
            return SectorPresets.frozenForest;
        }

        @Override
        void ground(){
            plain(43);
        }

        @Override
        void rules(Rules r){
            // (the wall must be able to give way)
            r.teams.get(us).blockHealthMultiplier = 1f;
        }

        @Override
        void place(){
            for(int y = 14; y <= 34; y++){
                Building w = put(Blocks.titaniumWall, wallX, y, 0);
                // (the block the maces come to: worn already)
                if(y == 24 && w != null){
                    w.health = w.maxHealth * 0.6f;
                    weak = w;
                }
            }
            for(int y = 16; y <= 32; y += 3){
                Building d = put(Blocks.duo, wallX - 5, y, 0);
                // (one load is enough: with the team's cheat it is never used up)
                if(d != null) d.handleItem(null, Items.graphite);
            }
        }

        void enemy(mindustry.type.UnitType type, float x, float y, float health){
            Unit u = spawn(type, them, x, y, 180f);
            if(health > 0f) u.health = health;
            u.controller(new Raider(this, y));
            enemies.add(u);
        }

        @Override
        void update(float t){
            if(wave == 0 && t > 0.3f){
                wave = 1;
                for(int i = 0; i < 5; i++) enemy(UnitTypes.dagger, right(2f + Mathf.random(3f)), 18f + i * 3f, 0f);
            }
            if(wave == 1 && t > 6.5f){
                wave = 2;
                for(int i = 0; i < 4; i++) enemy(UnitTypes.dagger, right(2f + Mathf.random(3f)), 19.5f + i * 3f, 0f);
                for(int i = 0; i < 3; i++) enemy(UnitTypes.flare, right(4f + i * 2f), 17f + i * 7f, 0f);
            }
            if(wave == 2 && t > 12.5f){
                wave = 3;
                // (the maces must last: they are what breaks through)
                enemy(UnitTypes.mace, right(3f), 23.3f, 2600f);
                enemy(UnitTypes.mace, right(5f), 24.9f, 2600f);
                for(int i = 0; i < 3; i++) enemy(UnitTypes.dagger, right(4f + Mathf.random(3f)), 18f + i * 6f, 0f);
            }
            // (it holds against the daggers and flares - the maces are the ones to break it: worn down to the end before
            // they come, by the shots of the first waves, it would give way to a dagger)
            if(wave < 3 && weak != null && weak.isValid()) weak.health = Math.max(weak.health, weak.maxHealth * 0.45f);
            // the worn block gives way (if the flames have not done it by now, it goes anyway): the maces push through
            if(!broke && weak != null && (weak.dead() || !weak.isValid() || t > 22f)){
                if(weak.isValid() && !weak.dead()) weak.kill();
                broke = true;
                endAt = t + 2.6f;
            }
            log(t, "wave @ broke @ weak @ | enemies @", wave, broke, weak == null ? "-" : Strings.fixed(weak.health, 0), enemies.count(e -> !gone(e)));
        }
    }

    /** One of the wave: in to its place before the wall and fighting there (a mace, once the wall is broken, through it). */
    static class Raider extends AIController{
        final Wave play;
        final float lane;
        final Vec2 to = new Vec2();

        Raider(Wave play, float lane){
            this.play = play;
            this.lane = lane;
        }

        @Override
        public void updateMovement(){
            if(unit.type.flying){
                if(target != null){
                    moveTo(target, unit.type.range * 0.8f);
                    unit.lookAt(target);
                }else{
                    go(unit, to, Wave.wallX - 6f, lane, unit.speed());
                    faceMovement();
                }
                return;
            }
            float stop = unit.type == UnitTypes.mace ? (play.broke ? Wave.wallX - 9f : Wave.wallX + 1.7f) : Wave.wallX + 5f;
            float y = unit.type == UnitTypes.mace && play.broke ? 24f : lane;
            go(unit, to, stop, y, unit.speed());
            faceTarget();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The alpha mining in peace (a little joke): it mines copper; a crawler creeps up behind it, stopping and starting; the
     * alpha turns round at the last moment - and the crawler goes off. The alpha, spun away, comes back and mines on.
     */
    static class Mine extends Play{
        /** Where the alpha hovers while it mines (tiles): a little up and left of its ore. */
        float homeX = 54f, homeY = 25f;
        /** The ore tile it mines (tiles). */
        int oreX = 58, oreY = 22;
        Unit alpha, crawler;
        Tile ore;
        /** 0 mining, 1 it turns round, 2 blown off, 3 back to work. */
        int stage;
        float stageAt;

        @Override
        SectorPreset sector(){
            return SectorPresets.crateredBattleground;
        }

        @Override
        void ground(){
            plain(57);
            // the ore the ground has of its own, on dry land (the maker, of a patch laid over water: "it is mining the
            // water!"); the alpha's tier: copper, lead, sand, scrap. Only where there is none, a patch is laid - and the
            // ground under it made dry
            int best = 0;
            for(int y = 18; y <= 30; y++){
                for(int x = 37; x <= 68; x++){
                    if(!mineable(x, y)) continue;
                    int n = 0;
                    for(int dy = -2; dy <= 2; dy++) for(int dx = -2; dx <= 2; dx++) if(mineable(x + dx, y + dy)) n++;
                    // (nearer the middle of the screen a little better)
                    int score = 40 + n * 4 - Math.abs(x - 58) - Math.abs(y - 23);
                    if(n >= 3 && score > best){
                        best = score;
                        oreX = x;
                        oreY = y;
                    }
                }
            }
            if(best == 0){
                for(int y = oreY - 4; y <= oreY + 4; y++){
                    for(int x = oreX - 5; x <= oreX + 5; x++){
                        Tile t = tiles.get(x, y);
                        if(t != null && t.floor().isLiquid) t.setFloor(Blocks.stone.asFloor());
                    }
                }
                blob(Blocks.oreCopper, oreX, oreY, 3.5f, 2.6f, 9);
            }
            // (on the ore's right: the menu's buttons are on the left)
            homeX = oreX + 4f;
            homeY = oreY + 2.5f;
        }

        @Override
        float want(Tile t, int x, int y){
            // (a piece with ore of the alpha's tier on dry land in the middle of the screen: there it mines)
            boolean middle = x >= 38 && x <= 66 && y >= 19 && y <= 29;
            return middle && !t.floor().isLiquid && t.overlay().itemDrop != null && t.overlay().itemDrop.hardness <= 1 ? 40f : 0f;
        }

        boolean mineable(int x, int y){
            Tile t = tiles.get(x, y);
            return t != null && t.block() == Blocks.air && !t.floor().isLiquid && t.overlay().itemDrop != null && t.overlay().itemDrop.hardness <= 1;
        }

        @Override
        void place(){
            ore = Vars.world.tile(oreX, oreY);
            alpha = spawn(UnitTypes.alpha, us, homeX, homeY, 0f);
            alpha.health = 1e9f;
            alpha.controller(new Miner(this));
            crawler = spawn(UnitTypes.crawler, them, right(2f), homeY + 0.5f, 180f);
            crawler.controller(new Sneak(this));
        }

        @Override
        void update(float t){
            if(stage == 0 && !gone(crawler) && crawler.within(alpha, 3.4f * Vars.tilesize)){
                stage = 1;
                stageAt = t;
            }
            if(stage == 1 && t - stageAt > 0.75f){
                // (the crawler's own death is its explosion)
                if(!gone(crawler)){
                    // (the push first: the explosion's own work uses the same scratch vector)
                    alpha.vel.add(Tmp.v1.set(alpha).sub(crawler).setLength(4.5f));
                    crawler.kill();
                }
                stage = 2;
                stageAt = t;
            }
            if(stage == 2 && t - stageAt > 1.3f){
                stage = 3;
                stageAt = t;
                endAt = t + 3.5f;
            }
            // (with no core to take its load, the alpha would stop when full)
            if(!gone(alpha) && alpha.stack.amount > 20) alpha.clearItem();
            log(t, "mine: stage @ alpha @,@ crawler @", stage, Strings.fixed(alpha.x / Vars.tilesize, 1), Strings.fixed(alpha.y / Vars.tilesize, 1),
                gone(crawler) ? "-" : Strings.fixed(crawler.x / Vars.tilesize, 1));
        }
    }

    /** The alpha: at its spot, mining; turning round; spinning, blown off; back. */
    static class Miner extends Calm{
        final Mine play;

        Miner(Mine play){
            this.play = play;
        }

        @Override
        public void updateMovement(){
            if(play.stage == 0 || play.stage == 3){
                go(unit, to, play.homeX, play.homeY, unit.speed() * 0.5f);
                unit.lookAt(play.ore.worldx(), play.ore.worldy());
                unit.mineTile = play.ore;
            }else if(play.stage == 1){
                unit.mineTile = null;
                if(!gone(play.crawler)) unit.lookAt(play.crawler);
            }else{
                unit.mineTile = null;
                unit.rotation += 22f * Time.delta;
            }
        }
    }

    /** The crawler: creeping up, a few steps and a stop, a few steps and a stop; still when it is seen. */
    static class Sneak extends Calm{
        final Mine play;

        Sneak(Mine play){
            this.play = play;
        }

        @Override
        public void updateMovement(){
            if(play.stage != 0 || gone(play.alpha)) return;
            boolean step = (Time.time / 60f) % 1.5f < 0.95f;
            go(unit, to, play.alpha.x / Vars.tilesize + 0.6f, play.alpha.y / Vars.tilesize + 0.4f, step ? unit.speed() * 0.7f : 0f);
            if(step) faceMovement();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A launch pad (after Factorio's rocket): two belts bring ore in from the right; full, the pad sends its pod up with a
     * roar, fills again and sends the next; after the third, over.
     */
    static class Launch extends Play{
        static final int padX = 60, padY = 24;
        Building pad;
        int launches;
        int lastItems;

        @Override
        SectorPreset sector(){
            return SectorPresets.saltFlats;
        }

        @Override
        void ground(){
            plain(71);
            // the pad on plates (a 4x4 pad covers padX-1 .. padX+2: the plates round that, not round padX - "it looks out
            // of place")
            for(int y = padY - 4; y <= padY + 5; y++){
                for(int x = padX - 4; x <= padX + 5; x++){
                    boolean edge = x == padX - 4 || x == padX + 5 || y == padY - 4 || y == padY + 5;
                    floor(edge ? Blocks.metalFloorDamaged : Blocks.metalFloor, x, y, x, y);
                }
            }
        }

        @Override
        void place(){
            // (the pad of the game now - the 3x3 one is the old one, kept for old saves: "that is the old version")
            pad = put(Blocks.advancedLaunchPad, padX, padY, 0);
            // (half loaded already: three launches in the scene's time)
            if(pad != null) pad.items.add(Items.copper, 40);
            // the belts from far off the screen on the right, where the ore comes from (an item source each)
            // (beyond the widest view, not far: the ore must not take long to come)
            int from = 92;
            // (one kind on both belts: the new pad takes one kind of item at a time - with two, one belt stood still)
            Item[] items = {Items.copper, Items.copper};
            int[] rows = {padY - 1, padY};
            for(int i = 0; i < 2; i++){
                for(int x = from - 1; x >= padX + 3; x--) put(Blocks.titaniumConveyor, x, rows[i], 2);
                Building source = put(Blocks.itemSource, from, rows[i], 0);
                if(source instanceof ItemSource.ItemSourceBuild s) s.outputItem = items[i];
            }
            // and the oil it burns, in a pipe along the belts (the maker: "the new pad needs oil")
            for(int x = from - 1; x >= padX + 3; x--) put(Blocks.conduit, x, padY + 2, 2);
            Building oil = put(Blocks.liquidSource, from, padY + 2, 0);
            if(oil instanceof LiquidSource.LiquidSourceBuild s) s.source = Liquids.oil;
            // and power, from off the screen, node to node by laser (the maker: "it launches with no power")
            Building src = put(Blocks.powerSource, from, padY + 5, 0);
            Building a = put(Blocks.powerNodeLarge, from - 4, padY + 5, 0);
            Building b = put(Blocks.powerNodeLarge, from - 16, padY + 5, 0);
            Building c = put(Blocks.powerNodeLarge, padX + 5, padY + 5, 0);
            link(src, a);
            link(a, b);
            link(b, c);
            link(c, pad);
        }

        void link(Building from, Building to){
            if(from != null && to != null) from.configureAny(to.pos());
        }

        @Override
        void rules(Rules r){
            // (no cheat here: the pad runs on what it is given - the power, the oil - or not at all)
            r.teams.get(us).cheat = false;
        }

        @Override
        void update(float t){
            if(pad instanceof LaunchPad.LaunchPadBuild p && p.isValid()){
                // its charge fills as in a game, only sped up to the scene (half a minute a launch is the pad's own): so it
                // shows - and only with the power and oil that come to it
                float full = ((LaunchPad)p.block).launchTime, seconds = 5.5f;
                if(p.launchCounter < full) p.launchCounter = Math.min(full, p.launchCounter + p.edelta() * (full / (seconds * 60f) - 1f));
                int n = p.items.total();
                if(n < lastItems - 20){
                    launches++;
                    if(launches >= 3) endAt = t + 2.8f;
                }
                lastItems = n;
            }
            log(t, "launch: pad items @, launches @, charge @, efficiency @", lastItems, launches,
                pad instanceof LaunchPad.LaunchPadBuild p ? Strings.fixed(p.launchCounter, 0) : "-", pad == null ? "-" : Strings.fixed(pad.efficiency, 2));
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A patrol on Erekir: three stells roll along from the left; meruis skitter in from the right; a short fight, one
     * stell left burning; the others roll on and out of the screen.
     */
    static class Patrol extends Play{
        static final float lane = 24f;
        final Seq<Unit> stells = new Seq<>(), bugs = new Seq<>();
        boolean came, won;

        @Override
        SectorPreset sector(){
            return SectorPresets.onset;
        }

        @Override
        void ground(){
            if(borrowed) return;
            for(int y = 0; y < height; y++){
                for(int x = 0; x < width; x++){
                    float n = arc.util.noise.Simplex.noise2d(83, 2, 0.4, 1f / 30f, x, y);
                    float m = arc.util.noise.Simplex.noise2d(89, 2, 0.5, 1f / 12f, x, y);
                    Block f = n > 0.62f ? Blocks.carbonStone : n < 0.36f ? Blocks.roughRhyolite : Blocks.rhyolite;
                    if(m > 0.7f && n > 0.45f && n < 0.6f) f = Blocks.beryllicStone;
                    if(m < 0.22f && n < 0.42f) f = Blocks.rhyoliteCrater;
                    floor(f, x, y, x, y);
                    float o = arc.util.noise.Simplex.noise2d(97, 2, 0.4, 1f / 6f, x, y);
                    boolean off = Math.abs(y - lane) > 7f;
                    if(o > 0.8f && off) ore(n < 0.5f ? Blocks.oreBeryllium : Blocks.oreTungsten, x, y, x, y);
                    // (a few boulders, away from the road: they would stop the tanks)
                    if(off && o < 0.12f && m > 0.55f) tiles.getn(x, y).setBlock(n > 0.62f ? Blocks.carbonBoulder : Blocks.rhyoliteBoulder);
                }
            }
        }

        @Override
        void rules(Rules r){
            r.planet = Planets.erekir;
            r.env = Planets.erekir.defaultEnv;
        }

        @Override
        void place(){
            for(int i = 0; i < 3; i++){
                Unit s = spawn(UnitTypes.stell, us, 38f - i * 4.5f, lane + (i == 1 ? 2.2f : i == 2 ? -2.2f : 0f), 0f);
                s.controller(new Tank(this, s.y / Vars.tilesize));
                stells.add(s);
            }
            // (the last of them does not make it)
            stells.peek().health = 60f;
        }

        @Override
        void update(float t){
            if(!came && t > 3.5f){
                came = true;
                for(int i = 0; i < 4; i++){
                    Unit b = spawn(UnitTypes.merui, Team.malis, right(2f + i * 1.8f), lane - 4.5f + i * 3f, 180f);
                    b.health = 110f;
                    b.controller(new Bug(this));
                    bugs.add(b);
                }
            }
            if(came && !won && (bugs.allMatch(MenuSkit::gone) || t > 19f)){
                won = true;
                for(Unit b : bugs) if(!gone(b)) b.kill();
            }
            // over when the last of them is out of the screen
            if(won && endAt <= 0f && stells.allMatch(s -> gone(s) || s.x > viewRight + 2f * Vars.tilesize)) endAt = t + 1f;
            log(t, "patrol: stells @ bugs @ won @", stells.count(s -> !gone(s)), bugs.count(b -> !gone(b)), won);
        }
    }

    /** A stell: on along its row; stopping to fight while the meruis are there; then on out of the screen. */
    static class Tank extends AIController{
        final Patrol play;
        final float row;
        final Vec2 to = new Vec2();

        Tank(Patrol play, float row){
            this.play = play;
            this.row = row;
        }

        @Override
        public void updateMovement(){
            float x = play.came && !play.won ? Math.min(unit.x / Vars.tilesize + 0.5f, 54f) : Play.right(14f);
            go(unit, to, x, row, unit.speed());
            faceTarget();
        }
    }

    /** A merui: at the nearest stell, to within its reach. */
    static class Bug extends AIController{
        final Patrol play;
        final Vec2 to = new Vec2();

        Bug(Patrol play){
            this.play = play;
        }

        @Override
        public void updateMovement(){
            Unit near = play.stells.min(s -> !gone(s), s -> s.dst2(unit));
            if(near != null) moveTo(near, unit.type.range * 0.55f);
            faceTarget();
        }

        @Override
        public Teamc findMainTarget(float x, float y, float range, boolean air, boolean ground){
            // (all on the last stell while it stands: it is the one that does not make it)
            Unit last = play.stells.peek();
            if(!gone(last) && last.within(x, y, range + last.hitSize)) return last;
            // (the plain search: the game's own findMainTarget asks findTarget, which is this)
            return target(x, y, range, air, ground);
        }

        @Override
        public Teamc findTarget(float x, float y, float range, boolean air, boolean ground){
            return findMainTarget(x, y, range, air, ground);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** Walks to a place (tiles) at its own speed, stopping and starting if told to creep; does not shoot. */
    static class Walk extends Calm{
        float x, y, speed = 1f;
        boolean creep, stop;

        @Override
        public void updateMovement(){
            if(stop) return;
            boolean step = !creep || (Time.time / 60f) % 1.4f < 0.9f;
            go(unit, to, x, y, step ? unit.speed() * speed : 0f);
            if(step) faceMovement();
        }
    }

    /**
     * The reactor (the maker: "a crawler blows the coolant pipe of a thorium reactor and the reactor goes up"): cryofluid
     * comes in a long pipe from off the screen to a thorium reactor; a crawler creeps up to the pipe and goes off on it;
     * with no coolant the reactor heats - smoke, flashes - and blows.
     */
    static class Reactor extends Play{
        static final int reactorX = 56, reactorY = 24, pipeY = 24, popX = 70;
        Building reactor;
        Unit crawler;
        Walk walk;
        boolean popped, blown;

        @Override
        SectorPreset sector(){
            return SectorPresets.nuclearComplex;
        }

        @Override
        void ground(){
            plain(91);
        }

        @Override
        void rules(Rules r){
            // (as in a game: the reactor runs on its fuel and coolant, the pipe breaks when hit)
            r.teams.get(us).cheat = false;
            r.teams.get(us).blockHealthMultiplier = 1f;
        }

        @Override
        void place(){
            reactor = put(Blocks.thoriumReactor, reactorX, reactorY, 0);
            // (full: with less, the heat crept up and fell back before it got anywhere - once the coolant stops, a few
            // seconds to the end)
            if(reactor != null) reactor.items.add(Items.thorium, reactor.block.itemCapacity);
            int from = 92;
            for(int x = from - 1; x >= reactorX + 2; x--) put(Blocks.conduit, x, pipeY, 2);
            Building source = put(Blocks.liquidSource, from, pipeY, 0);
            if(source instanceof LiquidSource.LiquidSourceBuild s) s.source = Liquids.cryofluid;
            // (and the reactor full of coolant from the start: no heat while the pipe fills)
            if(reactor != null) reactor.liquids.add(Liquids.cryofluid, reactor.block.liquidCapacity);
            crawler = spawn(UnitTypes.crawler, them, right(2f), pipeY - 7f, 150f);
            walk = new Walk();
            walk.x = popX;
            walk.y = pipeY - 0.8f;
            walk.speed = 0.6f;
            walk.creep = true;
            crawler.controller(walk);
        }

        @Override
        void update(float t){
            if(!popped && (!gone(crawler) && crawler.within(popX * Vars.tilesize, pipeY * Vars.tilesize, 1.3f * Vars.tilesize) || t > 11f)){
                popped = true;
                if(!gone(crawler)) crawler.kill();
                // (the pipe there gone, whatever the blast did: the coolant spills and stops)
                for(int x = popX - 1; x <= popX + 1; x++){
                    Building b = Vars.world.build(x, pipeY);
                    if(b != null && b.block == Blocks.conduit) b.kill();
                }
                // (and what was in the reactor runs out through the break: a reactor full of coolant kept cool a minute)
                if(reactor != null && reactor.isValid()) reactor.liquids.clear();
                for(int x = reactorX + 2; x < popX - 1; x++){
                    Building b = Vars.world.build(x, pipeY);
                    if(b != null && b.liquids != null) b.liquids.clear();
                }
            }
            if(!blown && (reactor == null || !reactor.isValid())){
                blown = true;
                endAt = t + 3.2f;
            }
            log(t, "reactor: popped @ heat @ coolant @", popped,
                reactor instanceof mindustry.world.blocks.power.NuclearReactor.NuclearReactorBuild r && r.isValid() ? Strings.fixed(r.heat, 2) : "-",
                reactor != null && reactor.isValid() ? Strings.fixed(reactor.liquids.currentAmount(), 1) : "-");
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The meltdown (the maker: "daggers shooting at a meltdown, its cooldown ends and the daggers are gone"): a meltdown
     * on real power and water stands cooling down after a shot; three daggers walk up and plink at it; then it is ready.
     */
    static class Meltdown extends Play{
        static final int turretX = 56, turretY = 24;
        Building turret;
        final Seq<Unit> daggers = new Seq<>();
        float readyAt = 8.5f;
        boolean fired;

        @Override
        SectorPreset sector(){
            return SectorPresets.impact0078;
        }

        @Override
        void ground(){
            plain(97);
        }

        @Override
        void rules(Rules r){
            // (as in a game: on the power and water it is given)
            r.teams.get(us).cheat = false;
        }

        @Override
        void place(){
            turret = put(Blocks.meltdown, turretX, turretY, 0);
            int from = 92;
            // power from off the screen, node to node; water in a pipe under it, turned up into it at the end
            Building src = put(Blocks.powerSource, from, turretY + 6, 0);
            Building a = put(Blocks.powerNodeLarge, from - 4, turretY + 6, 0);
            Building b = put(Blocks.powerNodeLarge, from - 16, turretY + 6, 0);
            Building c = put(Blocks.powerNodeLarge, turretX + 6, turretY + 6, 0);
            link(src, a);
            link(a, b);
            link(b, c);
            link(c, turret);
            for(int x = from - 1; x >= turretX + 2; x--) put(Blocks.conduit, x, turretY - 2, 2);
            put(Blocks.conduit, turretX + 1, turretY - 2, 1);
            Building water = put(Blocks.liquidSource, from, turretY - 2, 0);
            if(water instanceof LiquidSource.LiquidSourceBuild s) s.source = Liquids.water;
            for(int i = 0; i < 3; i++){
                Unit d = spawn(UnitTypes.dagger, them, right(2f + i * 2f), turretY - 3f + i * 3f, 180f);
                d.controller(new Plinker(66f + i * 1.5f, turretY - 3f + i * 3f));
                daggers.add(d);
            }
        }

        void link(Building from, Building to){
            if(from != null && to != null) from.configureAny(to.pos());
        }

        @Override
        void update(float t){
            // cooling down until then: the daggers' moment
            if(turret instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild tb && tb.isValid()){
                // (a laser turret counts its cooldown down: held full, it waits; at nothing, it fires)
                if(t < readyAt) tb.reloadCounter = ((mindustry.world.blocks.defense.turrets.Turret)tb.block).reload;
                else if(!fired){
                    fired = true;
                    tb.reloadCounter = 0f;
                }
            }
            if(fired && endAt <= 0f && daggers.allMatch(MenuSkit::gone)) endAt = t + 2.5f;
            log(t, "meltdown: fired @ daggers @ power @", fired, daggers.count(d -> !gone(d)),
                turret == null ? "-" : Strings.fixed(turret.power == null ? -1f : turret.power.status, 2));
        }
    }

    /** A dagger: walks up to its place before the meltdown and shoots at it. */
    static class Plinker extends AIController{
        final float x, y;
        final Vec2 to = new Vec2();

        Plinker(float x, float y){
            this.x = x;
            this.y = y;
        }

        @Override
        public void updateMovement(){
            go(unit, to, x, y, unit.speed());
            faceTarget();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The impact reactor (a friend of the maker's: "an impact reactor about to go off, on an eclipse?" - the maker: "the
     * eclipse goes with it"): an impact reactor runs full on its blast compound, cryofluid and power, fed from off the
     * screen on the left; an eclipse sails in from the right, stops beside it (in the blast) and fires; the reactor goes up and takes the
     * eclipse with it.
     */
    static class Impact extends Play{
        static final int reactorX = 50, reactorY = 24;
        /** Where the eclipse stops (tiles): in the blast (it reaches 12 tiles, weaker outwards). */
        static final float hoverX = reactorX + 7.5f, hoverY = reactorY + 1f;
        Building reactor;
        Unit eclipse;
        boolean blown, caught;
        float blownAt;

        @Override
        SectorPreset sector(){
            return SectorPresets.planetaryTerminal;
        }

        @Override
        void ground(){
            plain(103);
            // (on plates, as the launch pad: a 4x4 block covers x-1 .. x+2)
            for(int y = reactorY - 4; y <= reactorY + 5; y++){
                for(int x = reactorX - 4; x <= reactorX + 5; x++){
                    boolean edge = x == reactorX - 4 || x == reactorX + 5 || y == reactorY - 4 || y == reactorY + 5;
                    floor(edge ? Blocks.metalFloorDamaged : Blocks.metalFloor, x, y, x, y);
                }
            }
        }

        @Override
        void rules(Rules r){
            // (as in a game: it runs on what it is given, and goes off as it does in one)
            r.teams.get(us).cheat = false;
            // (five times its health, not the menu's 1000: under the eclipse's fire from as far as it reaches, it holds
            // till the eclipse is well in the blast - at 4 it went off with the eclipse at its very edge)
            r.teams.get(us).blockHealthMultiplier = 5.5f;
        }

        @Override
        void place(){
            reactor = put(Blocks.impactReactor, reactorX, reactorY, 0);
            // fed from off the screen on the left: the blast compound on a belt, the cryofluid in a pipe, power by laser
            int from = 1;
            // (the belt full from the start, as if it had run for hours: the maker: "the blast compound already in, full")
            for(int x = from + 1; x <= reactorX - 2; x++){
                if(put(Blocks.titaniumConveyor, x, reactorY + 1, 0) instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild belt){
                    // (three to a tile, 0.4 apart: as many as a belt holds)
                    belt.len = 3;
                    for(int i = 0; i < 3; i++){
                        belt.ids[i] = Items.blastCompound;
                        belt.xs[i] = 0f;
                        belt.ys[i] = 0.05f + i * 0.4f;
                    }
                    belt.minitem = 0.05f;
                }
            }
            Building items = put(Blocks.itemSource, from, reactorY + 1, 0);
            if(items instanceof ItemSource.ItemSourceBuild s) s.outputItem = Items.blastCompound;
            for(int x = from + 1; x <= reactorX - 2; x++) put(Blocks.conduit, x, reactorY - 1, 0);
            Building cryo = put(Blocks.liquidSource, from, reactorY - 1, 0);
            if(cryo instanceof LiquidSource.LiquidSourceBuild s) s.source = Liquids.cryofluid;
            Building src = put(Blocks.powerSource, from, reactorY + 5, 0);
            Building a = put(Blocks.powerNodeLarge, from + 5, reactorY + 5, 0);
            Building b = put(Blocks.powerNodeLarge, from + 17, reactorY + 5, 0);
            Building c = put(Blocks.powerNodeLarge, from + 29, reactorY + 5, 0);
            Building d = put(Blocks.powerNodeLarge, reactorX - 6, reactorY + 5, 0);
            link(src, a);
            link(a, b);
            link(b, c);
            link(c, d);
            link(d, reactor);
            // (already up to speed: from nothing it takes the game minutes - and under 0.3 it would not go off at all)
            if(reactor != null){
                reactor.items.add(Items.blastCompound, reactor.block.itemCapacity);
                reactor.liquids.add(Liquids.cryofluid, reactor.block.liquidCapacity);
                if(reactor instanceof ImpactReactor.ImpactReactorBuild r) r.warmup = 1f;
            }
            // (just beyond the screen - it is big, and slow: eight seconds in from further out)
            eclipse = spawn(UnitTypes.eclipse, them, right(5f), hoverY + 3f, 180f);
            // (the one that does not get away: the blast does a few thousand there, not its 22000)
            eclipse.health = 1200f;
            eclipse.controller(new Doom(this));
        }

        void link(Building from, Building to){
            if(from != null && to != null) from.configureAny(to.pos());
        }

        @Override
        void update(float t){
            if(!blown && (reactor == null || !reactor.isValid())){
                blown = true;
                blownAt = t;
            }
            if(blown && !caught){
                caught = gone(eclipse);
                // (if the blast left it flying after all - by the numbers it does not - it goes now)
                if(!caught && t > blownAt + 0.6f){
                    Log.info("[mshaders] impact: the eclipse lived through the blast (@ hp); killed", eclipse.health);
                    eclipse.kill();
                    caught = true;
                }
                if(caught) endAt = t + 3.5f;
            }
            // (if it never got there - it does - the reactor goes anyway)
            if(!blown && t > 20f && reactor != null && reactor.isValid()) reactor.kill();
            boolean up = reactor != null && reactor.isValid();
            log(t, "impact: warmup @ efficiency @ reactor hp @ | eclipse x @ hp @",
                up && reactor instanceof ImpactReactor.ImpactReactorBuild r ? Strings.fixed(r.warmup, 2) : "-",
                up ? Strings.fixed(reactor.efficiency, 2) : "-", up ? (int)reactor.health : -1,
                gone(eclipse) ? "-" : Strings.fixed(eclipse.x / Vars.tilesize, 1), gone(eclipse) ? -1 : (int)eclipse.health);
        }
    }

    /** The eclipse: in to its place by the reactor at its own speed; shoots at the reactor only, from as soon as it reaches it. */
    static class Doom extends AIController{
        final Impact play;
        final Vec2 to = new Vec2();

        Doom(Impact play){
            this.play = play;
        }

        @Override
        public void updateMovement(){
            go(unit, to, Impact.hoverX, Impact.hoverY, unit.speed());
            if(target != null) unit.lookAt(target);
            else faceMovement();
        }

        @Override
        public Teamc findMainTarget(float x, float y, float range, boolean air, boolean ground){
            Building r = play.reactor;
            // (firing as soon as it is in reach, still coming on: the maker: "it shoots right away as it comes")
            return ground && r != null && r.isValid() && r.within(x, y, range + r.block.size * Vars.tilesize / 2f) ? r : null;
        }

        @Override
        public Teamc findTarget(float x, float y, float range, boolean air, boolean ground){
            return findMainTarget(x, y, range, air, ground);
        }
    }
}
