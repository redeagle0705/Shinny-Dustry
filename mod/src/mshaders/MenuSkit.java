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

/**
 * Little plays behind the main menu, made in code ("an homage to a few of Factorio's menus"): a map built on the spot,
 * units that follow a script, the camera still. A scene of MenuWorld like the saved ones (the same round, fade and bag);
 * only its world is made here and its units are told what to do each frame (update, by the seconds since it began).
 */
class MenuSkit{
    // (wider than any view of it: the units run out of the screen on the right and must not meet the end of the map
    // there - the view is at most 84 tiles across, its middle at tile 48)
    static final int width = 120, height = 48;

    /** One play: its ground, what stands on it, and what happens when. */
    abstract static class Skit{
        Tiles tiles;
        final Team us = Team.sharded, them = Team.crux;
        /** Its script failed: no more updates, but it is still the play shown (its end too). */
        boolean stopped;
        /** Set by the play when it is over (seconds since it began; the fade out comes in its last 0.8 s): 0 none. */
        float endAt;

        /** The ground (in the generator): floors, ores, rocks. */
        abstract void ground();

        /** Blocks and the first units, once the map is loaded. */
        abstract void place();

        /** The play's own rules, over the common ones (another planet, building for free...). */
        void rules(Rules r){
        }

        /**
         * The campaign sector whose ground the play borrows (the maker: "the backgrounds are all alike - why not one of
         * the campaign's sectors?"): a piece of its map, as open as can be found, under the play. Null: made-up ground.
         */
        SectorPreset sector(){
            return null;
        }

        /** Where the play happens (tiles x0, y0, x1, y1): cleared of rocks and deep water, wherever the ground is from. */
        int[] stage(){
            return new int[]{24, 13, 104, 35};
        }

        /** What the play wants on its stage, when a sector's piece is chosen: points for that tile (its ore, say). */
        float want(Tile t, int x, int y){
            return 0f;
        }

        /** Set when the ground came from a sector: then the made-up ground (plain and the like) is left out. */
        boolean borrowed;

        /** Each frame, with the seconds since the scene was first shown. */
        abstract void update(float t);

        void floor(Block floor, int x0, int y0, int x1, int y1){
            for(int y = Math.max(y0, 0); y <= Math.min(y1, height - 1); y++){
                for(int x = Math.max(x0, 0); x <= Math.min(x1, width - 1); x++) tiles.getn(x, y).setFloor(floor.asFloor());
            }
        }

        void ore(Block ore, int x0, int y0, int x1, int y1){
            for(int y = Math.max(y0, 0); y <= Math.min(y1, height - 1); y++){
                for(int x = Math.max(x0, 0); x <= Math.min(x1, width - 1); x++) tiles.getn(x, y).setOverlay(ore);
            }
        }

        /**
         * Plain ground in big soft patches (by a slow noise): dark sand, sand, stone, a little grass at the edges of the
         * sand; a few specks of ore away from the middle row. As in the first play.
         */
        void plain(int seed){
            if(borrowed) return;
            for(int y = 0; y < height; y++){
                for(int x = 0; x < width; x++){
                    float n = arc.util.noise.Simplex.noise2d(seed, 2, 0.4, 1f / 38f, x, y);
                    float m = arc.util.noise.Simplex.noise2d(seed + 4, 2, 0.4, 1f / 16f, x, y);
                    Block f = n > 0.6f ? Blocks.sand : n < 0.38f ? Blocks.stone : Blocks.darksand;
                    if(n > 0.56f && n < 0.6f && m > 0.62f) f = Blocks.grass;
                    floor(f, x, y, x, y);
                    float o = arc.util.noise.Simplex.noise2d(seed + 16, 2, 0.4, 1f / 7f, x, y);
                    if(o > 0.8f && Math.abs(y - height / 2f) > 6f) ore(n < 0.5f ? Blocks.oreCopper : Blocks.oreLead, x, y, x, y);
                }
            }
        }

        /** A patch of that ore (or floor, if it is a floor) around that tile, its edge a little ragged. */
        void blob(Block what, float cx, float cy, float rx, float ry, int seed){
            for(int y = (int)(cy - ry - 2); y <= cy + ry + 2; y++){
                for(int x = (int)(cx - rx - 2); x <= cx + rx + 2; x++){
                    float d = Mathf.dst((x - cx) / rx, (y - cy) / ry);
                    float edge = 0.85f + 0.3f * arc.util.noise.Simplex.noise2d(seed, 2, 0.5, 1f / 3f, x, y);
                    if(d > edge) continue;
                    if(what instanceof mindustry.world.blocks.environment.OverlayFloor) ore(what, x, y, x, y);
                    else floor(what, x, y, x, y);
                }
            }
        }

        Building put(Block block, int x, int y, int rotation){
            return put(block, us, x, y, rotation);
        }

        Building put(Block block, Team team, int x, int y, int rotation){
            Tile t = Vars.world.tile(x, y);
            if(t == null) return null;
            t.setBlock(block, team, rotation);
            return t.build;
        }

        Unit spawn(UnitType type, Team team, float x, float y, float rotation){
            Unit u = type.spawn(team, x * Vars.tilesize, y * Vars.tilesize);
            u.rotation = rotation;
            return u;
        }
    }

    /** The play running now (null: none). */
    static Skit current;

    /**
     * Where the screen ends left and right now (world units; set by MenuWorld each frame): a play's units go out of
     * the screen and come in from beyond these, whatever the window.
     */
    static float viewLeft = 18f * Vars.tilesize, viewRight = 78f * Vars.tilesize;
    /** At least this many tiles beside the menu's buttons; never more than this many across the screen. */
    static final float freeTiles = 46f, maxViewTiles = 84f;

    /**
     * The zoom of a play's view, that many tiles across the screen with the camera at that x (world units), and where its
     * edges are (viewLeft, viewRight): further out in a small window, where the menu's buttons take more of it (the maker:
     * "in a small screen, zoom out a little"), never wider than the room a play has to come in and go out of the screen,
     * never taller than its map.
     */
    static float view(float viewTiles, float camX){
        float sw = arc.Core.graphics.getWidth(), sh = arc.Core.graphics.getHeight();
        float free = Math.max(sw - arc.scene.ui.layout.Scl.scl(360f), sw * 0.4f);
        float zoom = Math.min(sw / (viewTiles * Vars.tilesize), free / (freeTiles * Vars.tilesize));
        zoom = Math.max(zoom, sw / (maxViewTiles * Vars.tilesize));
        zoom = Math.max(zoom, sh / (height * Vars.tilesize));
        float half = sw / Math.max(zoom, 0.0001f) / 2f;
        viewLeft = camX - half;
        viewRight = camX + half;
        return zoom;
    }

    /** Makes that play's map in place of whatever was loaded. False if it could not be made. */
    static boolean load(Skit s){
        current = null;
        try{
            // the sector's ground first (its map read in place of the world, a piece of it kept), before anything else
            Piece piece = s.sector() == null ? null : pieces.get(s.getClass(), () -> piece(s));
            // (a fresh game state, as a save's load makes one: the last scene's cores were still the team's, and a core unit
            // could come out of one into the play)
            Vars.logic.reset();
            // (a made map brings no entities of its own and takes none away)
            Groups.clear();
            Vars.world.loadGenerator(width, height, tiles -> {
                s.tiles = tiles;
                tiles.each((x, y) -> tiles.set(x, y, new Tile(x, y, Blocks.darksand, Blocks.air, Blocks.air)));
                if(piece != null){
                    s.borrowed = true;
                    tiles.each((x, y) -> {
                        int i = x + y * width;
                        if(piece.floors[i] == null) return;
                        Tile t = tiles.getn(x, y);
                        t.setFloor(piece.floors[i]);
                        t.setOverlay(piece.overlays[i]);
                        t.setBlock(piece.walls[i]);
                    });
                }
                s.ground();
                // the stage: no rocks, no deep water (the units must get through, the blocks stand)
                int[] st = s.stage();
                boolean erekir = s.sector() != null && s.sector().planet == Planets.erekir;
                for(int y = Math.max(st[1], 0); y <= Math.min(st[3], height - 1); y++){
                    for(int x = Math.max(st[0], 0); x <= Math.min(st[2], width - 1); x++){
                        Tile t = tiles.getn(x, y);
                        if(t.block() != Blocks.air) t.setBlock(Blocks.air);
                        if(t.floor().isDeep()) t.setFloor((erekir ? Blocks.rhyolite : Blocks.darksandWater).asFloor());
                    }
                }
            });
            Rules rules = new Rules();
            rules.planet = Planets.serpulo;
            rules.teams.get(Team.sharded).cheat = true;
            // (the base in the background stays whole whatever is fired near it)
            rules.teams.get(Team.sharded).blockHealthMultiplier = 1000f;
            rules.fog = false;
            rules.lighting = false;
            rules.waves = false;
            // (no core, so no room for units: every unit of ours fell dead the moment it was made)
            rules.unitCap = 1000;
            s.rules(rules);
            Vars.state.rules = rules;
            // (a play may have set the player aside: back to our team)
            Vars.player.team(Team.sharded);
            s.place();
            current = s;
            return true;
        }catch(Throwable t){
            Log.err("[mshaders] the menu play could not be made", t);
            return false;
        }
    }

    /** The pieces read so far, by play (a big map is read and searched once a game, not at each showing). */
    static final ObjectMap<Class<?>, Piece> pieces = new ObjectMap<>();

    /** A piece of a sector's map, the size of a play's: its floors, ores and rocks (null floors: beyond the map). */
    static class Piece{
        final mindustry.world.blocks.environment.Floor[] floors = new mindustry.world.blocks.environment.Floor[width * height];
        final Block[] overlays = new Block[width * height], walls = new Block[width * height];
    }

    /**
     * Reads the play's sector's map (as the menu reads the player's own sectors: never linked to the campaign) and keeps
     * the piece of it with the fewest rocks and the least deep water where the play happens - and of those, the one with
     * the most to look at around it (walls, rocks, ore). Null if it could not be read.
     */
    static Piece piece(Skit s){
        try{
            mindustry.io.SaveIO.load(s.sector().generator.map.file, new MenuWorld.Unlinked());
            int w = Vars.world.width(), h = Vars.world.height();
            int[] st = s.stage();
            // (where the play is, in the piece; and how far from the map's edge it must keep - its dark border)
            int step = 3, margin = 3;
            int bestX = 0, bestY = 0;
            float best = Float.MAX_VALUE;
            for(int oy = margin; oy <= Math.max(margin, h - height - margin); oy += step){
                for(int ox = margin; ox <= Math.max(margin, w - width - margin); ox += step){
                    int bad = 0, seen = 0;
                    float wanted = 0f;
                    for(int y = st[1]; y <= st[3]; y++){
                        for(int x = st[0]; x <= st[2]; x++){
                            Tile t = Vars.world.tile(ox + x, oy + y);
                            if(t == null || t.solid() || t.floor().isDeep() || t.floor() == Blocks.empty || t.floor().solid) bad++;
                            else wanted += s.want(t, x, y);
                        }
                    }
                    for(int y = 0; y < height; y += 2){
                        for(int x = 0; x < width; x += 2){
                            if(x >= st[0] && x <= st[2] && y >= st[1] && y <= st[3]) continue;
                            Tile t = Vars.world.tile(ox + x, oy + y);
                            if(t != null && (t.block() != Blocks.air || t.overlay() != Blocks.air)) seen++;
                        }
                    }
                    // (each blocked tile weighs most; the view a little: but not a wall of rock all round either)
                    float score = bad * 6f - Math.min(seen, 400) * 0.5f - wanted;
                    if(score < best){
                        best = score;
                        bestX = ox;
                        bestY = oy;
                    }
                }
            }
            Piece p = new Piece();
            for(int y = 0; y < height; y++){
                for(int x = 0; x < width; x++){
                    Tile t = Vars.world.tile(bestX + x, bestY + y);
                    if(t == null || t.floor() == Blocks.empty) continue;
                    int i = x + y * width;
                    p.floors[i] = t.floor();
                    p.overlays[i] = t.overlay();
                    // (only the ground's own blocks: walls of rock, boulders - not what was built there)
                    Block b = t.block();
                    p.walls[i] = b.isStatic() || b instanceof mindustry.world.blocks.environment.Prop ? b : Blocks.air;
                }
            }
            Log.info("[mshaders] menu play @ on @: piece at @,@ of @x@ (score @)", s.getClass().getSimpleName(), s.sector().name, bestX, bestY, w, h, best);
            return p;
        }catch(Throwable t){
            Log.err("[mshaders] the sector's map could not be read for the menu play", t);
            return null;
        }
    }

    /** Each frame of the scene: the script. */
    static void update(float t){
        if(current == null || current.stopped) return;
        try{
            current.update(t);
        }catch(Throwable e){
            Log.err("[mshaders] the menu play stopped", e);
            current.stopped = true;
        }
    }

    static boolean gone(Unit u){
        return u == null || u.dead() || !u.isAdded();
    }

    /**
     * After Factorio's menu (the maker: "the crawlers run off to the right and the alpha goes after them, shooting; both
     * go off the screen, then the alpha comes running back to the left - a toxopid coming after it, firing").
     * Bare ground only ("no buildings: just make the floor a bit nice").
     */
    static class Ambush extends Skit{
        /** The row everything runs along (tiles); the camera looks at the middle of the map. */
        static final float lane = 23f;
        Unit hero, toxopid;
        final Seq<Unit> crawlers = new Seq<>();
        /** 0 the chase to the right, 1 off the screen (it meets the toxopid there), 2 running back to the left. */
        int mode;
        float offAt;
        int lastLog = -1;

        @Override
        SectorPreset sector(){
            return SectorPresets.frontier;
        }

        @Override
        void ground(){
            if(borrowed) return;
            // big soft patches: dark sand, sand, stone, a little grass at the edges of the sand (by a slow noise); a few
            // ore patches; a shallow pool
            for(int y = 0; y < height; y++){
                for(int x = 0; x < width; x++){
                    float n = arc.util.noise.Simplex.noise2d(7, 2, 0.4, 1f / 38f, x, y);
                    float m = arc.util.noise.Simplex.noise2d(11, 2, 0.4, 1f / 16f, x, y);
                    Block f = n > 0.6f ? Blocks.sand : n < 0.38f ? Blocks.stone : Blocks.darksand;
                    if(n > 0.56f && n < 0.6f && m > 0.62f) f = Blocks.grass;
                    floor(f, x, y, x, y);
                    float o = arc.util.noise.Simplex.noise2d(23, 2, 0.4, 1f / 7f, x, y);
                    // (ore away from the lane: on it the units would hide it)
                    if(o > 0.8f && Math.abs(y - lane) > 5f) ore(n < 0.5f ? Blocks.oreCopper : Blocks.oreLead, x, y, x, y);
                }
            }
            for(int y = 33; y < 45; y++){
                for(int x = 56; x < 74; x++){
                    float d = Mathf.dst(x / 1.5f, y, 65f / 1.5f, 39f);
                    if(d < 5f) floor(d < 3f ? Blocks.water : Blocks.darksandWater, x, y, x, y);
                }
            }
        }

        @Override
        void place(){
            // a handful of crawlers in the middle, the alpha right behind them
            for(int i = 0; i < 6; i++){
                Unit c = spawn(UnitTypes.crawler, them, 49f + i * 2.2f + Mathf.random(1.5f), lane + Mathf.range(3.5f), 0f);
                // (popping at a shot or two)
                c.health = 40f;
                c.controller(new Crawler(this));
                crawlers.add(c);
            }
            hero = spawn(UnitTypes.alpha, us, 40f, lane, 0f);
            // (it is a play: the alpha never falls, whatever hits it)
            hero.health = 1e9f;
            hero.controller(new Hero(this));
        }

        @Override
        void update(float t){
            // the alpha off the screen on the right: there it meets the toxopid (and if it got stuck somewhere, on with
            // the play anyway)
            if(mode == 0 && (hero.x > viewRight + 4f * Vars.tilesize || t > 10f)){
                mode = 1;
                offAt = t;
            }
            if(mode == 1 && toxopid == null){
                // (well beyond the edge: its legs are laid out round it when it is made, some nine tiles long - made close
                // to the edge, they sprang into the screen ahead of it: "sometimes the legs pop out first")
                toxopid = spawn(UnitTypes.toxopid, them, viewRight / Vars.tilesize + 16f, lane + 1f, 180f);
                toxopid.health = 1e9f;
                toxopid.controller(new Toxopid(this));
            }
            // the alpha runs when the toxopid's legs reach the edge
            if(mode == 1 && (toxopid != null && toxopid.x < viewRight + 9f * Vars.tilesize || t - offAt > 4f)) mode = 2;
            // past the left edge: gone
            if(mode == 2 && !gone(hero) && hero.x < viewLeft - 3f * Vars.tilesize) hero.remove();
            // (test kit: where everyone is, twice a second)
            if(arc.Core.settings.getBool("mshaders-test-menulog", false) && (int)(t * 2f) != lastLog){
                lastLog = (int)(t * 2f);
                Log.info("[mshaders] play t=@ mode @ alpha @ shooting @ | toxopid @ firing @ | crawlers @ | units @", Strings.fixed(t, 1), mode,
                    gone(hero) ? "-" : Strings.fixed(hero.x / Vars.tilesize, 1), !gone(hero) && hero.isShooting,
                    gone(toxopid) ? "-" : Strings.fixed(toxopid.x / Vars.tilesize, 1), !gone(toxopid) && toxopid.isShooting, crawlers.count(c -> !gone(c)), Groups.unit.size());
            }
        }
    }

    /** Where the crawlers run to (tiles): well beyond the right edge of the screen. */
    static float flee(){
        return viewRight / Vars.tilesize + 10f;
    }

    /** Towards that tile at that speed (world units a tick), slowing near it. */
    static void go(Unit unit, Vec2 to, float x, float y, float speed){
        to.set(x * Vars.tilesize, y * Vars.tilesize).sub(unit);
        unit.movePref(to.limit(Math.min(speed, to.len() / 8f)));
    }

    /** The alpha: after the crawlers to the right, shooting; off the screen; back to the left as fast as it goes. */
    static class Hero extends AIController{
        final Ambush play;
        final Vec2 to = new Vec2();

        Hero(Ambush play){
            this.play = play;
        }

        @Override
        public void updateMovement(){
            // all at full speed (the maker: "faster is fine - everyone at top speed"); only, an alpha runs three times as
            // fast as a crawler, so in the chase it keeps a few tiles behind the last of them (else it would run past
            // them) - when they are all gone, off it goes
            if(play.mode == 0){
                float x = Float.MAX_VALUE;
                for(Unit c : play.crawlers){
                    if(!gone(c)) x = Math.min(x, c.x);
                }
                x = x == Float.MAX_VALUE ? flee() + 8f : x / Vars.tilesize - 4f;
                go(unit, to, x, Ambush.lane, unit.speed());
                faceTarget();
            }else if(play.mode == 1){
                if(!gone(play.toxopid)) unit.lookAt(play.toxopid);
            }else{
                go(unit, to, viewLeft / Vars.tilesize - 14f, Ambush.lane, unit.speed());
                unit.lookAt(180f);
            }
        }

        @Override
        public void updateTargeting(){
            if(play.mode == 0){
                super.updateTargeting();
                return;
            }
            unit.isShooting = false;
            for(var m : unit.mounts){
                m.shoot = false;
                m.rotate = false;
            }
        }

        @Override
        public Teamc findMainTarget(float x, float y, float range, boolean air, boolean ground){
            return mindustry.entities.Units.closestEnemy(unit.team, x, y, range, u -> u.type == UnitTypes.crawler);
        }

        @Override
        public Teamc findTarget(float x, float y, float range, boolean air, boolean ground){
            return findMainTarget(x, y, range, air, ground);
        }
    }

    /** A crawler: runs off to the right; waits off the screen; comes back with the toxopid. */
    static class Crawler extends AIController{
        final Ambush play;
        final Vec2 to = new Vec2();
        final float lane, wobble = Mathf.random(100f), ahead = Mathf.random(2f, 7f);

        Crawler(Ambush play){
            this.play = play;
            lane = Ambush.lane + Mathf.range(3.5f);
        }

        @Override
        public void updateMovement(){
            float y = lane + Mathf.sin(Time.time / 20f + wobble) * 1.5f;
            if(play.mode < 2 || gone(play.toxopid)){
                go(unit, to, flee(), y, unit.speed());
            }else{
                // at the toxopid's side, a little ahead of it
                go(unit, to, play.toxopid.x / Vars.tilesize - ahead, y, unit.speed());
            }
            faceMovement();
        }

        @Override
        public void updateTargeting(){
        }
    }

    /** The toxopid: from the right, after the alpha, firing; it stops in the middle. */
    static class Toxopid extends AIController{
        final Ambush play;
        final Vec2 to = new Vec2();

        Toxopid(Ambush play){
            this.play = play;
        }

        @Override
        public void updateMovement(){
            moveTo(to.set(46f * Vars.tilesize, (Ambush.lane + 1f) * Vars.tilesize), 8f);
            if(!gone(play.hero)) faceTarget();
            else faceMovement();
        }

        /** Where it shells when the alpha is gone (world units), and when it picks the next spot. */
        float aimX, aimY, nextAim;

        @Override
        public void updateWeapons(){
            if(!gone(play.hero) && unit.within(play.hero, unit.range())){
                super.updateWeapons();
                return;
            }
            // the alpha got away (or out of reach): it keeps shelling the way it went, the shells walking over the ground ahead of it,
            // to the end of the scene (the maker: "the firing ends too soon")
            if(Time.time >= nextAim){
                nextAim = Time.time + Mathf.random(25f, 45f);
                aimX = unit.x - unit.range() * Mathf.random(0.5f, 0.95f);
                aimY = (Ambush.lane + Mathf.range(5f)) * Vars.tilesize;
            }
            unit.isShooting = true;
            for(var m : unit.mounts){
                if(!m.weapon.controllable || m.weapon.noAttack) continue;
                m.rotate = true;
                m.shoot = true;
                m.aimX = aimX;
                m.aimY = aimY;
            }
        }

        @Override
        public Teamc findMainTarget(float x, float y, float range, boolean air, boolean ground){
            return gone(play.hero) ? null : play.hero;
        }

        @Override
        public Teamc findTarget(float x, float y, float range, boolean air, boolean ground){
            return findMainTarget(x, y, range, air, ground);
        }
    }
}
