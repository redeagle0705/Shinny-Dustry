package mstest;

import arc.*;
import arc.files.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;
import mindustry.graphics.CacheLayer.*;
import mindustry.maps.Map;
import mindustry.mod.*;
import mindustry.ui.dialogs.*;
import mindustry.world.*;

import java.lang.reflect.*;

/**
 * Test profile only. With -Dmstest.out=<folder> it loads a built-in map, points the camera at a shore, and for each entry of
 * -Dmstest.shots ("name|key=value,key=value;name2|...") applies the settings, waits, saves <folder>/<name>.png, then exits.
 * Values true/false and integers are written to the game settings. Special keys:
 *   ui=true        draw the UI                      dialog=last    open the last settings category
 *   fx=true        spawn glowing effects            zoom=N         camera zoom
 *   blocks=true    place buildings on open land     shore=true     place buildings on a shore with water to the south
 *   belt=true      add conveyors, sorters and two linked power nodes to those buildings
 *   blockrow=a+b   those blocks in a row above the test buildings, two tiles apart; the camera moves there
 *   sortrow=true   a row of conveyor, junction, sorter, inverted sorter, overflow gate, underflow gate, router, distributor above them; the camera moves there
 *   drill=true     add a mechanical drill on copper ore (its rotator turns)
 *   drillbelt=true add a conveyor along the south side of that drill with items held half under the drill (as when they come out of it)
 *   row=true       add six smelters side by side, touching (nothing may leak between them)
 *   door=true      add a short wall with a door in it      dooropen=true/false  open or shut that door
 *   cluster=true   add a core with a container touching each side, plus a conveyor and a boulder near it
 *   walls=true     a row of the ten wall materials (1x1, touching) and a row of their large versions; the camera moves there
 *   drivers=true   three mass drivers above the test buildings; the camera moves there      aim=N  hold their heads at N, N+115 and N+230 degrees   recoil=N  and pushed back (1 = right after a shot)
 *   turrets=true   duo, hail, lancer, ripple, repair point, parallax, segment and build tower in a row above the test buildings; aim=N and recoil=N hold their heads too
 *   turrets=a+b    those blocks instead, six tiles apart, all aiming at aim=N      warm=N  held that far warmed up (0..1; parts that open or slide)
 *   joins=true     add four conveyor joins (fed from both sides, one per direction) above the buildings and look at them
 *   joincam=N      look at join N (0..3) alone       time=N   hold the animation clock (Time.time) at N
 *   cam=X:Y        look at the tile X,Y counted from the lower-left corner of the test buildings (after blocks=true)
 *   field=true     fill the view with conveyors (rows running right and left, a column joining them every few tiles)
 *   fill=true      put items on every conveyor in and around the view
 *   lamp=true      two test lamps (Drawf.light)     unit=flare     spawn that unit next to the buildings
 *   pin=X:Y        hold the unit spawned last at the tile X,Y counted from the lower-left corner of the test buildings (it does not fly off)
 *   band=true      wait until the glint band is over the view centre
 *   beam=true      a still glowing beam over the water (shore scene)
 *   laser=true     the continuous laser of the vela, held in place across the middle of the view
 *   crowd=a+b      one unit of each of those kinds held in a row just below the first test lamp; the camera moves there
 *   enemy=name     a unit of the other team held to the right of that row, so the row shoots at it (nothing held dies); enemyright=N: that far right of the lamp (before enemy=; 0 = under the middle of the row)
 *   heldshot=F     a shot of the first unit of that row held at the first test lamp, with the share F of its time used up (0 = just fired .. 1)
 *   face=N         hold the units of that row turned to N degrees (0 = right, 90 = up)      facestep=M  each one M degrees further than the one before
 *   ring=DX:DY:AGE a shot stopped that far from the projector, AGE ticks before the held time (time=)
 *   shields=true   a force projector and a quasar with its force field (no power needed)      pelt=N  shots at them every N ticks
 *   swerve=N:K     the units of that row turn by N degrees at 8 a tick, and K ticks after the turn began the clock stops
 *   spin=N         turn the units of that row by N degrees a tick (from face=)      fly=F:S  give them a speed: F of their top speed
 *                  forwards and S of it to their left (they stay where they are held; only what goes by the speed shows it)
 *   unitcolors=true  report for every unit of the game the colour its sprite is marked with besides grey and the orange of
 *                  the team cell (the green of the support units, the purple of others), as "name = rrggbb" (run without the shader mod)
 *   landing=F      play the landing of the player's core and hold it at the share F of its way down (0 = high up .. 1 = down);
 *                  the camera goes where the game puts it      landing=off  ends it
 *   savefile=FROM>TO  copy that file there now (as if a picture had just been saved while the game is open)
 *   click=TEXT     press the button on screen that is named TEXT, or whose text holds TEXT (spaces as _)
 *   onwalls=true   move the row of units (crowd=) onto the nearest natural walls that border open ground, and the camera there
 *   kit=a+b        save those atlas sprites pixel for pixel as <sprite>.png, and the shape of each filled with the colour
 *                  of a flat face as <sprite>-flat.png - what there is to draw over (run without the shader mod)
 *   open=CLASS     make a dialog of that class (of any mod) and show it, e.g. open=mshaders.EngineDialog
 *   stride=N       hold the two-legged units of that row at the point N of their walk (0 .. 4 strides), so their legs show
 *   unitkit=a+b    for those units: report the sprites each is put together from (body, legs, treads, weapons, with sizes and
 *                  places) and save each sprite pixel for pixel as <sprite>.png, plus a flat normal map of its shape to
 *                  start drawing from as <sprite>-flat.png (run without the shader mod)
 *   flash=true     a still muzzle flash next to the spawned unit
 *   boom=true      the explosion effect of a thorium reactor next to the first test lamp (after blocks=true); nothing is destroyed
 *   many=N         N weak lights of equal strength over the view (a busy base)
 *   edgeshots=N    0 to N shot lights just outside the view, their number changing: do the lights of the base blink with them?
 *   illuminator=true  a real Illuminator block with power (blocks scene)   tick=N  set the game clock
 *   flicker=true   report how much 8 frames in a row differ
 *   flickerset=KEY:A:B:..  while those frames are taken: the setting (a whole number) to A after 5 frames, to B 5 later ..
 *   dark=true      switch on the map lighting rule (the game's own darkness and lights)
 *   fps=true       report the frame rate of the shot (vsync and the fps cap are switched off in the test profile)
 *   gl=true        report what a frame of the shot asks of the graphics card: draw calls, texture bindings, shader switches
 *                  (counting slows the game down: not together with fps=true)
 *   fieldof=a+b    fill the view with those blocks, taking turns (a busy base seen from far away)
 *   wallshapes=a+b for each of those walls, above the test buildings: one alone, a row of four, a column of three, an L, a
 *                  square of four and a T, each kind in a band of its own; the camera moves to the first band
 *   sprites=a+b    save atlas sprites enlarged and report where their light and dark pixels are
 *   turretlist=true  report every turret-like block with the sprites it is put together from (base, body, parts; effects apart)
 *   weaponlist=true  report every unit with its weapons: the colours of each shot and the colour of its light (run without the shader mod)
 * Facts about the shaders go to <folder>/report.txt.
 */
public class TestKit extends Mod{
    final String outDir = System.getProperty("mstest.out");
    final String mapName = System.getProperty("mstest.map", "archipelago");
    /** Floor to point the camera at (its internal name, e.g. "ice"); empty = water. */
    final String findFloor = System.getProperty("mstest.find", "");
    final String shotSpec = System.getProperty("mstest.shots", "shot|");
    final int wait = Integer.getInteger("mstest.wait", 90);

    final Seq<String[]> shots = new Seq<>();
    /** partpass=: what the shader mod knew of each unit's moving parts before they were switched off. */
    final ObjectMap<Object, Object[]> partsKept = new ObjectMap<>();
    final StringBuilder report = new StringBuilder();
    int index = -1, phase, fpsFrames;
    /** fps=true: the slowest frame of the shot (ms), counted from the start of the shot, and when it came (s). */
    float worstFrame, worstAt;
    long lastFrameNanos;
    /** gl=true: the counter of the engine, and what it counted over the frames of this shot. */
    arc.profiling.GLProfiler profiler;
    boolean glShot;
    long glFrames, glDraws, glBinds, glSwitches, glCalls;
    float camX, camY, panX, panY, walkSpin = 1f;
    boolean camSet, fx, lamp, fpsShot, bandShot, beam, flickerShot, flash;
    mindustry.gen.Unit lastUnit;
    boolean laser;
    mindustry.gen.Bullet laserShot;
    /** flame=true: the first liquid turret's continuous shot (a sublimate's flame, after turrets=sublimate) held from it, the way its head points. */
    boolean flame;
    int flameAmmo;
    /** fire=N: liquid turrets fed ammo N and firing on their own (-1 = no); where they aim (from their head at the start). */
    int fire = -1;
    float fireAim = Float.NaN, fireFrom;
    boolean fireReported;
    float flameSpin;
    mindustry.gen.Bullet flameShot;
    /** Where the unit spawned last is held every frame (world units); null = it is left to itself. */
    float[] pinAt;
    /** crowd=a+b: units held in a row just below the first test lamp, and where each is held. */
    final Seq<mindustry.gen.Unit> crowd = new Seq<>();
    final FloatSeq crowdAt = new FloatSeq();
    /** face=N: the direction the units of the row are held turned to (NaN = left alone); facestep=M: each one that much further. */
    float face = Float.NaN, faceStep;
    /** landing=F: the share of its way down the landing of the core is held at (NaN = no landing). */
    float landing = Float.NaN;
    /** spin=N: degrees a tick the units of the row are turned by; fly=F:S: the speed they are given, forwards and to the left, as shares of their top speed. */
    float spin = Float.NaN, flyForward = Float.NaN, flySide;
    /**
     * swerve=N:K: the units of the row fly straight (face=), then turn by N degrees at 8 degrees a tick; K ticks after
     * the turn began the game's clock is stopped and they are held as they are - a short sharp turn, looked at at one
     * moment. swerveFrom: when the turn begins (Time.time).
     */
    float swerve = Float.NaN, swerveStop, swerveFrom;
    /**
     * shields=true: a force projector (its team set to need no power) and a quasar with its force field beside it, the
     * camera between them. pelt=N: every N ticks a shot of another team flies at each of them from the right (0 = none).
     */
    float shieldX = Float.NaN, shieldY, pelt, lastPelt;
    boolean shieldHold = true;
    /** pulses=true: where the mend projector stands (for wave=). */
    float pulseX, pulseY;
    /** place=: hold the mouse cursor on the middle of the window. */
    boolean holdCursor;
    /** churn=true: a wall is put down and taken away again every frame, beside the camera (the block picture is uploaded every frame). */
    boolean churn;
    /** construct=true: the player's unit is given walls to build one after another beside the camera (real construction, with its beam). */
    boolean construct;
    /** hot=true: every crafter is held fully warmed up and every turret at full barrel heat (for the heat haze). */
    boolean hot;
    /** smoke=true: smoke puffs and clouds rise beside the middle of the view, a few every frame. */
    boolean smoke;
    /** beams=true: a meltdown's beam sweeping slowly over the ground left of the middle, and a lancer firing every second right of it. */
    boolean beams;
    mindustry.gen.Bullet sweep;
    boolean beamWalls;
    boolean hitWalls, hitPlaced, freeze;
    float warmCrafters = -1f;
    final arc.struct.Seq<mindustry.gen.Building> stoppedBelts = new arc.struct.Seq<>();
    final arc.struct.Seq<mindustry.gen.Unit> walkers = new arc.struct.Seq<>();
    float walkStart;
    float hitX, hitY;
    int constructAt;
    /** statuses=a+b+c (after crowd=): the units of the row get those status effects, one each in turn, held. */
    String[] statusRow;
    /** barrage=N: keep about N shots in the air over the view, fired across it from its edges. */
    int barrage;
    /** layers=true: time each band of the game's draw layers until the shot is taken (LayerTimer). */
    final LayerTimer layerTimer = new LayerTimer();
    boolean layersShot;
    /** shieldhurt=F: how much of both shields is held used up, 0 .. 1. */
    float shieldHurt;
    mindustry.gen.Unit shieldUnit;
    boolean swerveArmed;
    /** stride=N: where in their walk the two-legged units of the row are held (NaN = left alone). */
    float stride = Float.NaN;
    /** How far below the lamp the row is, world units (crowdbelow=N, before crowd=). */
    float crowdBelow = 34f;
    /** How far to the right of the lamp the unit of the other team is held, world units (enemyright=N, before enemy=). */
    float enemyRight = 64f;
    /** heldshot=F: a shot of the first unit of the row, held at the first test lamp with that share of its time used up (0..1); below 0 = none. */
    float heldShot = -1f, heldDx, heldDy;
    mindustry.gen.Bullet shotHeld;
    int many, baseMany, edgeShots;
    /** many=N: how far out from the middle of the view they are scattered, a share of the view (0.45 = over all of it; small = packed together, as a swarm's missiles). */
    float manySpread = 0.45f;
    float[] beamPos;
    byte[] lastFrame;
    int flickerFrames, flickerCount = 8;
    String[] flickerSet;
    int bolts, burn;
    float lastBurn = -1000f;
    boolean rtsHooked, rtsDriven;
    int rtsGot, rtsLeft, rtsSent;
    float rtsEvery = 60f, rtsLast;

    void rtsStep(){
        if(rtsLeft <= 0 || Vars.state.isMenu() || Time.time - rtsLast < rtsEvery) return;
        rtsLast = Time.time;
        rtsLeft--;
        var input = Vars.control.input;
        int all = 0, commandable = 0;
        float sx = 0f, sy = 0f;
        input.selectedUnits.clear();
        for(var u : mindustry.gen.Groups.unit){
            if(u.team != Vars.player.team()) continue;
            all++;
            if(u.isCommandable()){
                commandable++;
                input.selectedUnits.add(u);
                sx += u.x;
                sy += u.y;
            }
        }
        if(commandable == 0){
            line("  [" + Time.millis() + "] rts: team " + Vars.player.team() + " units " + all + ", none can be commanded - nothing sent");
            return;
        }
        // to a point 6 tiles to one side of where they stand, the other side next time
        // what a drag over them would pick (the game's own selection: the team's unit tree), and the tree's bounds
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for(var u : input.selectedUnits){
            minX = Math.min(minX, u.x); minY = Math.min(minY, u.y); maxX = Math.max(maxX, u.x); maxY = Math.max(maxY, u.y);
        }
        var picked = input.selectedCommandUnits(minX - 8f, minY - 8f, maxX - minX + 16f, maxY - minY + 16f).size;
        var tree = Vars.player.team().data().tree();
        var wb = Vars.world.getQuadBounds(new arc.math.geom.Rect());
        line("  [" + Time.millis() + "] rts: a drag over them picks " + picked + " of " + commandable + "; unit tree bounds " + (int)tree.bounds.x + "," + (int)tree.bounds.y + " " + (int)tree.bounds.width + "x" + (int)tree.bounds.height + ", world " + (int)wb.width + "x" + (int)wb.height + ", units around tile " + (int)(minX / 8) + "," + (int)(minY / 8));
        float side = (rtsSent % 2 == 0 ? 48f : -48f);
        arc.math.geom.Vec2 world = new arc.math.geom.Vec2(sx / commandable + side, sy / commandable);
        arc.math.geom.Vec2 screen = Core.camera.project(world.cpy());
        input.commandMode = true;
        input.commandTap(screen.x, screen.y);
        rtsSent++;
        line("  [" + Time.millis() + "] rts sent #" + rtsSent + ": team " + Vars.player.team() + " units " + all + ", commandable " + commandable + ", selected " + input.selectedUnits.size + ", to " + (int)world.x + "," + (int)world.y + ", client " + Vars.net.client() + ", ping " + (Vars.net.client() ? Vars.netClient.getPing() : -1));
    }
    float boltEvery = 20f, lastBolt = -1000f;
    float flickerMean, flickerMax;
    final StringBuilder flickerLumas = new StringBuilder(), flickerSpikes = new StringBuilder();
    final arc.struct.FloatSeq flickerLumaSeq = new arc.struct.FloatSeq();
    final arc.struct.LongSeq flickerFrameIds = new arc.struct.LongSeq();
    float[] lampPos, unitPos, hoverPos;
    float holdTime = -1f;
    float holdLand = -1f;
    /** The accelerator the accel key put down last. */
    mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild accelPlaced;
    /** recon=: the reconstructor placed last and the share of its upgrade asked for; reconhold=true holds it there */
    mindustry.world.blocks.units.Reconstructor.ReconstructorBuild reconPlaced;
    float reconFraction;
    boolean reconHold;
    /** pod=: the launch pod put in the air, and how far along its flight it is held. */
    mindustry.gen.LaunchPayload podHeld;
    float podFraction;
    /** landpod=: the landing pad with a pod coming down, and how far down it is held. */
    mindustry.world.blocks.campaign.LandingPad.LandingPadBuild landHeld;
    float landFraction;
    int lastBuildX = -1, lastBuildY = -1;
    boolean holdSide;
    /** Where the test mass drivers stand (tile of the first one; 0 = none), and the angle their heads are held at. */
    int driverX, driverY;
    float driverAim = Float.NaN;
    float driverRecoil = 0f;
    /** Where the test turrets stand (tile of the first one; 0 = none); they are four tiles apart. */
    int turretX, turretY, turretCount, turretStep = 4;
    /** How far each of them is turned on from the one before, and how far warmed up they are held (NaN = left alone). */
    float turretTurn = 50f, turretWarm = Float.NaN;
    int joinX, joinY;
    long fpsStart, fpsCpu, shotStart, lastFx, runStart = Time.millis();
    String pendingDialog, pendingPreview, pendingFold;
    float pdEvery, lastPd;
    /** hurt=a+b: units of ours kept at a quarter of their health (to be mended on and on); hurtblocks: our buildings too. */
    final arc.struct.Seq<mindustry.gen.Unit> hurtUnits = new arc.struct.Seq<>();
    boolean hurtBlocks;
    /** powerall=true: every building runs as if fully powered (a segment needs power to shoot down shots). */
    boolean powerAll;
    final arc.struct.IntSet poweredPd = new arc.struct.IntSet();
    int pdShots;

    void fold(String v){
        String title = Core.bundle.get("setting.mshaders-section-" + v + ".name", v);
        var found = new arc.struct.Seq<arc.scene.ui.Button>();
        findButtons(Vars.ui.settings, title, found);
        if(found.any()) found.first().fireClick(); // (only one: a header found twice was opened and closed again)
        line("  fold " + v + ": " + found.size + " button(s)");
        // the settings rows now shown under it, by name (to see a hidden one appear; the page may be longer than the screen)
        Core.app.post(() -> {
            var labels = new arc.struct.Seq<String>();
            collectLabels(Vars.ui.settings, labels);
            Log.info("[mstest]   rows after fold " + v + ": " + labels.select(t -> t.length() > 1).toString(" | "));
            // and scroll the page down to the last rows of what was opened
            var panes = new arc.struct.Seq<arc.scene.ui.ScrollPane>();
            findPanes(Vars.ui.settings, panes);
            panes.each(p -> { p.layout(); p.setScrollYForce(p.getMaxY()); });
        });
    }

    static void collectLabels(arc.scene.Element e, arc.struct.Seq<String> out){
        if(e instanceof arc.scene.ui.Label l) out.add(l.getText().toString());
        else if(e instanceof arc.scene.Group g) g.getChildren().each(c -> collectLabels(c, out));
    }

    static void findPanes(arc.scene.Element e, arc.struct.Seq<arc.scene.ui.ScrollPane> out){
        if(e instanceof arc.scene.ui.ScrollPane p) out.add(p);
        if(e instanceof arc.scene.Group g) g.getChildren().each(c -> findPanes(c, out));
    }

    static void findButtons(arc.scene.Element e, String text, arc.struct.Seq<arc.scene.ui.Button> out){
        if(e instanceof arc.scene.ui.Button b && labelled(b, text)) out.add(b);
        else if(e instanceof arc.scene.Group g) g.getChildren().each(c -> findButtons(c, text, out));
    }

    static boolean labelled(arc.scene.Element e, String text){
        if(e instanceof arc.scene.ui.Label l) return l.getText().toString().contains(text);
        if(e instanceof arc.scene.Group g) return g.getChildren().contains(c -> labelled(c, text));
        return false;
    }

    void showPreview(String v){
        try{
            var m = Vars.mods.mainLoader().loadClass("mshaders.Preview").getDeclaredMethod("show", String.class);
            m.setAccessible(true);
            m.invoke(null, v);
            line("  preview " + v);
        }catch(Throwable t){ line("  no preview: " + t); }
    }
    int viewX, viewY, viewW, viewH;
    int baseX, baseY, baseW;
    boolean baseShore;

    @Override
    public void init(){
        if(outDir == null || Vars.headless) return;
        for(String s : shotSpec.split(";")){
            if(s.trim().isEmpty()) continue;
            String[] p = s.trim().split("[|]", 2);
            shots.add(new String[]{p[0], p.length > 1 ? p[1] : ""});
        }
        Core.settings.put("backgroundpause", false);
        // frame rate measurements need the frame limiters off (test profile only)
        Core.settings.put("vsync", false);
        Core.settings.put("fpscap", 245);
        // silent: the tests run while the maker is at the computer ("turn the sound down a bit")
        Core.settings.put("sfxvol", 0);
        Core.settings.put("musicvol", 0);
        Core.settings.put("ambientvol", 0);
        Events.on(ClientLoadEvent.class, e -> Core.app.post(this::start));
    }

    void start(){
        try{
            line("game: " + Version.buildString() + ", GL " + Core.graphics.getGLVersion());
            Vars.mods.list().each(m -> line("mod: " + m.name + " state=" + m.state));
            shaderFacts("at client load");

            Map map = Vars.maps.all().find(m -> m.file.nameWithoutExtension().equalsIgnoreCase(mapName) || m.name().equalsIgnoreCase(mapName));
            // "erekir/onset", "serpulo/groundZero": a map of the campaign, read from the game's own files (maps/<name>.msav)
            if(map == null && mapName.contains("/")){
                Fi file = Vars.tree.get("maps/" + mapName + "." + Vars.mapExtension);
                if(file.exists()) map = mindustry.io.MapIO.createMap(file, false);
            }
            // a map file given by its path (a copy of one the maker sent, in the test profile)
            if(map == null && mapName.endsWith("." + Vars.mapExtension)){
                Fi file = new Fi(mapName);
                if(file.exists()) map = mindustry.io.MapIO.createMap(file, true);
            }
            if(map == null){
                fail("map not found: " + mapName + " (have " + Vars.maps.all().map(m -> m.file.nameWithoutExtension()) + ")");
                return;
            }
            Core.graphics.setVSync(false);
            Rules rules = map.applyRules(Gamemode.sandbox);
            if(mapName.startsWith("erekir/")){
                // what the planet lays on every map of it (Planet.applyRules): its surroundings - Env.scorching, which is
                // what makes the game draw the red haze (EnvRenderers) - and fog of war. The fog is left out here, it
                // would hide all but the surroundings of the core; the key fog=true turns it on for a shot.
                Planets.erekir.applyRules(rules, true);
                rules.fog = rules.staticFog = false;
            }
            Vars.control.playMap(map, rules);
            // (also at the update, before the frame: the mod reads the camera at the start of the frame - Wetness - and
            // saw the place the game had eased it to, a frame's worth of edge left dry)
            // (not in the menu: the scene behind it has its own camera - held at the test row there, every scene but the
            // largest showed nothing but black)
            Events.run(Trigger.update, () -> {
                if(camSet && !Vars.state.isMenu()) Core.camera.position.set(camX, camY);
            });
            Events.run(Trigger.preDraw, () -> {
                if(camSet && !Vars.state.isMenu()){
                    // pan=DX:DY: the view moves on by that many world units a tick (real time, so also while frozen)
                    float pt = Core.graphics.getDeltaTime() * 60f;
                    camX += panX * pt;
                    camY += panY * pt;
                    Core.camera.position.set(camX, camY);
                }
                if(construct && Vars.player.unit() != null && !Vars.player.unit().activelyBuilding()){
                    int tx = (int)(Core.camera.position.x / 8f) + 3 + (constructAt % 6), ty = (int)(Core.camera.position.y / 8f) + 3 + (constructAt / 6) % 3;
                    constructAt++;
                    Vars.player.unit().addBuild(new mindustry.entities.units.BuildPlan(tx, ty, 0, Blocks.copperWall));
                }
                for(var sb : stoppedBelts) sb.enabled = false;
                for(var nb : glassNeighbours){
                    if(!nb.isValid()) continue;
                    nb.rotation = 0f;
                    nb.recoilOffset.set(-14f, 0f);
                }
                if(glassSpin != 0f){
                    // glassspin=S: the glass rig's heads swing back and forth (S times the usual pace) and fire now and then
                    for(int i = 0; i < glassHeads.size; i++){
                        var tb = glassHeads.get(i);
                        if(!tb.isValid()) continue;
                        tb.rotation = 90f + 70f * Mathf.sin(Time.time * 0.035f * glassSpin + i * 1.3f);
                        if(((int)(Time.time / 40f) + i) % 3 == 0) tb.heat = 1f;
                    }
                }
                for(int i = 0; i < walkers.size; i++){
                    var u = walkers.get(i);
                    if(!u.isValid()) continue;
                    float ang = (Time.time - walkStart) * 0.6f * walkSpin + i * 120f, r = 40f + i * 18f;
                    float wx = camX - 60f + i * 60f + Angles.trnsx(ang, r), wy = camY + Angles.trnsy(ang, r);
                    u.rotation(ang + 90f);
                    u.vel.set(wx - u.x, wy - u.y);
                    u.set(wx, wy);
                }
                if(warmCrafters >= 0f){
                    // warmcrafters=W: every crafter of ours held at that warmup, each frame (as if at work)
                    for(var bd : Vars.state.teams.get(Vars.player.team()).buildings){
                        if(bd instanceof mindustry.world.blocks.production.GenericCrafter.GenericCrafterBuild g){
                            g.warmup = warmCrafters;
                            // (and what turns in it, turns)
                            if(!Vars.state.isPaused()) g.totalProgress += warmCrafters * Time.delta;
                        }
                        if(bd instanceof mindustry.world.blocks.power.ConsumeGenerator.ConsumeGeneratorBuild g){
                            g.warmup = g.productionEfficiency = warmCrafters;
                            if(!Vars.state.isPaused()) g.totalTime += warmCrafters * Time.delta;
                        }
                        if(bd instanceof mindustry.world.blocks.production.WallCrafter.WallCrafterBuild g){
                            g.warmup = warmCrafters;
                            if(!Vars.state.isPaused()) g.totalTime += warmCrafters * Time.delta;
                        }
                        if(bd instanceof mindustry.world.blocks.power.ThermalGenerator.ThermalGeneratorBuild g) g.sum = g.productionEfficiency = warmCrafters;
                    }
                }
                if(hitWalls && !Vars.state.isPaused()){
                    // three enemy walls above the middle: the left one under heavy fire, the middle one light, the right one none
                    if(!hitPlaced){
                        hitPlaced = true;
                        Vars.state.rules.teams.get(mindustry.game.Team.crux).blockHealthMultiplier = 100000f;
                        int cx = (int)(Core.camera.position.x / Vars.tilesize), cy = (int)(Core.camera.position.y / Vars.tilesize);
                        for(int w = -1; w <= 1; w++){
                            var t = Vars.world.tile(cx + w * 4, cy + 3);
                            if(t != null){
                                if(t.build != null || t.block() != Blocks.air) t.setAir();
                                t.setBlock(Blocks.titaniumWallLarge, mindustry.game.Team.crux, 0);
                            }
                        }
                        hitX = cx * Vars.tilesize;
                        hitY = (cy + 3) * Vars.tilesize;
                    }
                    var shot = mindustry.content.UnitTypes.dagger.weapons.first().bullet;
                    long f = Core.graphics.getFrameId();
                    if(f % 3 == 0) shot.create(null, Vars.player.team(), hitX - 32f + Mathf.range(4f), hitY - 60f, 90f);
                    if(f % 30 == 0) shot.create(null, Vars.player.team(), hitX + Mathf.range(4f), hitY - 60f, 90f);
                }
                if(beams && !beamWalls){
                    // a row of walls across the meltdown's sweep and the lancer's line, where the camera is now
                    beamWalls = true;
                    // (enemy walls, or the beams pass through them; nearly unbreakable, or the meltdown cuts them away at once)
                    Vars.state.rules.teams.get(mindustry.game.Team.crux).blockHealthMultiplier = 100000f;
                    int cx = (int)(Core.camera.position.x / Vars.tilesize), cy = (int)(Core.camera.position.y / Vars.tilesize);
                    for(int dx = -16; dx <= 16; dx++){
                        var t = Vars.world.tile(cx + dx, cy + 3);
                        if(t != null && t.build == null && !t.floor().isDeep()){
                            if(t.block() != Blocks.air) t.setAir();
                            t.setBlock(Blocks.titaniumWall, mindustry.game.Team.crux, 0);
                        }
                    }
                }
                if(beams && !Vars.state.isPaused()){
                    var team = Vars.player.team();
                    var melt = ((mindustry.world.blocks.defense.turrets.LaserTurret)Blocks.meltdown).shootType;
                    float ang = -90f + Mathf.sin((float)(mindustry.Vars.state.tick / 60.0), 3f, 35f);
                    if(sweep == null || !sweep.isAdded() || sweep.type != melt) sweep = melt.create(null, team, Core.camera.position.x - 60f, Core.camera.position.y + 70f, ang);
                    sweep.time = Math.min(sweep.time, 10f);
                    sweep.rotation(ang);
                    if(mindustry.Vars.state.tick % 60 < 1){
                        var lancer = ((mindustry.world.blocks.defense.turrets.PowerTurret)Blocks.lancer).shootType;
                        lancer.create(null, team, Core.camera.position.x + 40f, Core.camera.position.y + 70f, -100f);
                    }
                }
                if(smoke && Core.graphics.getFrameId() % 6 == 0){
                    float sx = camX - 40f, sy = camY + 10f;
                    Fx.smokeCloud.at(sx + Mathf.range(14f), sy + Mathf.range(14f));
                    Fx.smoke.at(sx + 60f + Mathf.range(8f), sy + Mathf.range(8f));
                    Fx.shootBigSmoke.at(sx + 110f, sy - 20f, 90f);
                    Fx.smeltsmoke.at(sx + 20f + Mathf.range(6f), sy - 50f + Mathf.range(6f));
                }
                if(hot){
                    for(mindustry.gen.Building b : mindustry.gen.Groups.build){
                        if(b instanceof mindustry.world.blocks.production.GenericCrafter.GenericCrafterBuild c) c.warmup = 1f;
                        if(b instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild tb) tb.heat = 1f;
                    }
                }
                if(churn){
                    Tile t = Vars.world.tileWorld(Core.camera.position.x + 24f, Core.camera.position.y + 24f);
                    if(t != null){
                        if(t.build != null) t.remove();
                        else t.setNet(Blocks.copperWall, Vars.player.team(), 0);
                    }
                }
                if(!Float.isNaN(landing)){
                    var core = Vars.player.team().core();
                    // the game counts the landing down from its full time; held at the same moment every frame
                    if(core != null) arc.util.Reflect.set(mindustry.core.Renderer.class, Vars.renderer, "landTime", core.launchDuration() * Math.max(1f - landing, 0.004f));
                }
                // conveyors pick their animation frame from this clock while they are drawn
                if(holdTime >= 0f) Time.time = holdTime;
                if(holdLand >= 0f) Vars.renderer.landTime = holdLand;
                if(reconHold && reconPlaced != null && reconPlaced.isValid() && reconPlaced.payload != null){
                    reconPlaced.progress = ((mindustry.world.blocks.units.Reconstructor)reconPlaced.block).constructTime * reconFraction;
                    reconPlaced.speedScl = 1f;
                }
                if(podHeld != null && podHeld.isAdded()) podHeld.time(podHeld.lifetime() * podFraction);
                if(landHeld != null && landHeld.isValid()){
                    landHeld.arriving = mindustry.content.Items.copper;
                    landHeld.arrivingTimer = landFraction;
                }
                if(holdSide) holdItemsAtDrill();
                for(int c = 0; c < crowd.size; c++){
                    if(crowd.get(c).isValid()){
                        crowd.get(c).set(crowdAt.get(c * 2), crowdAt.get(c * 2 + 1));
                        crowd.get(c).health = crowd.get(c).maxHealth;
                        if(!Float.isNaN(face)){
                            crowd.get(c).rotation = face + c * faceStep;
                            if(crowd.get(c) instanceof mindustry.gen.Mechc mech) mech.baseRotation(face + c * faceStep);
                        }
                        if(!Float.isNaN(spin)){
                            crowd.get(c).rotation = (Float.isNaN(face) ? 90f : face) + c * faceStep + Time.time * spin;
                        }
                        if(statusRow != null){
                            var effect = Vars.content.statusEffect(statusRow[c % statusRow.length]);
                            if(effect != null) crowd.get(c).apply(effect, 120f);
                        }
                        if(!Float.isNaN(swerve)){
                            // (Counted from here, not from where the key is read: the clock held for the shot before
                            // is held only while the game draws, and once let go it is as far on as if it had never
                            // been held - the turn would be over within a frame.)
                            if(swerveArmed){
                                swerveArmed = false;
                                swerveFrom = Time.time + 30f;
                                line("  swerve: now " + Time.time + ", the turn begins at " + swerveFrom);
                            }
                            float since = Mathf.clamp(Time.time - swerveFrom, 0f, swerveStop);
                            crowd.get(c).rotation = (Float.isNaN(face) ? 90f : face) + c * faceStep + Math.signum(swerve) * Math.min(since * 8f, Math.abs(swerve));
                            if(holdTime < 0f && Time.time - swerveFrom >= swerveStop){
                                holdTime = Time.time;
                                line("  swerve: clock stopped at " + Time.time + ", unit turned to " + crowd.get(c).rotation);
                            }
                        }
                        if(!Float.isNaN(flyForward)){
                            var held = crowd.get(c);
                            held.vel.trns(held.rotation, flyForward * held.type.speed, flySide * held.type.speed);
                        }
                        if(!Float.isNaN(stride) && crowd.get(c) instanceof mindustry.gen.Mechc mech) mech.walkTime(stride * crowd.get(c).type.mechStride);
                    }
                }
                if(!Float.isNaN(shieldX)) holdShields();

                if(barrage > 0){
                    var shotType = UnitTypes.dagger.weapons.first().bullet;
                    int missing = Math.min(barrage - mindustry.gen.Groups.bullet.size(), 200);
                    for(int i = 0; i < missing; i++){
                        float a = Mathf.random(360f), r = Math.max(Core.camera.width, Core.camera.height) * 0.5f;
                        float bx = Core.camera.position.x + Angles.trnsx(a, r), by = Core.camera.position.y + Angles.trnsy(a, r);
                        shotType.create(null, i % 2 == 0 ? Vars.player.team() : mindustry.game.Team.crux, bx, by, a + 180f + Mathf.range(40f), -1f, 1f, r * 2f / (shotType.speed * shotType.lifetime), null);
                    }
                }
                if(pinAt != null && lastUnit != null && lastUnit.isValid()){
                    lastUnit.set(pinAt[0], pinAt[1]);
                    lastUnit.vel.setZero();
                    lastUnit.rotation = 90f;
                }
                if(driverX != 0 && !Float.isNaN(driverAim)) holdDrivers();
                if(turretX != 0 && !Float.isNaN(driverAim)) holdTurrets();
            });
            Events.run(Trigger.draw, this::drawLamps);
            layerTimer.install();
            Core.app.addListener(new ApplicationListener(){
                @Override
                public void update(){
                    try{
                        tick();
                    }catch(Throwable t){
                        fail(Strings.getStackTrace(t));
                    }
                }
            });
        }catch(Throwable t){
            fail(Strings.getStackTrace(t));
        }
    }

    /** Runs after ClientLauncher.update(), i.e. after the world and the UI of this frame are drawn and before the buffer swap. */
    void tick(){
        if(phase == 2) return;
        if(Time.timeSinceMillis(runStart) > 400_000){
            fail("timeout in phase " + phase + " shot " + index);
            return;
        }
        if(phase == 0){
            if(!Vars.state.isGame() || Vars.renderer.isCutscene() || Vars.world.isGenerating()) return;
            if(Core.scene.getDialog() != null) Core.scene.getDialog().hide();
            pickCamera();
            phase = 1;
            nextShot();
            return;
        }
        // (freeze=true: held paused, to take two shots of the very same moment with something switched between them)
        if(freeze){
            if(Vars.state.is(State.playing)) Vars.state.set(State.paused);
        }else if(Vars.state.is(State.paused) && Core.scene.getDialog() == null) Vars.state.set(State.playing);
        // Everything here goes by the clock, not by frames: with the frame limiters off the game runs at thousands of
        // frames per second. "wait" keeps its meaning of frames at 60 per second.
        float elapsed = Time.timeSinceMillis(shotStart) / 1000f, need = wait / 60f;
        // the dialog resets itself to its first page while opening, so pick the category a moment later
        if(pendingDialog != null && elapsed >= 0.25f){
            openSettings(pendingDialog);
            pendingDialog = null;
            if(pendingFold != null){
                fold(pendingFold);
                pendingFold = null;
            }
            // (a preview asked for in the same shot: once the settings are open, as when the pointer comes onto it)
            if(pendingPreview != null){
                showPreview(pendingPreview);
                pendingPreview = null;
            }
        }
        if(fpsShot){
            long now = Time.nanos();
            if(lastFrameNanos != 0L){
                float ms = (now - lastFrameNanos) / 1e6f;
                if(ms > worstFrame){
                    worstFrame = ms;
                    worstAt = elapsed;
                }
            }
            lastFrameNanos = now;
        }
        if(elapsed >= 0.5f){
            if(fpsFrames == 0){
                fpsStart = Time.nanos();
                fpsCpu = java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
            }
            fpsFrames++;
        }
        if(profiler != null && profiler.isEnabled()){
            if(glShot && elapsed >= 0.5f){
                glFrames++;
                glDraws += profiler.getDrawCalls();
                glBinds += profiler.getTextureBindings();
                glSwitches += profiler.getShaderSwitches();
                glCalls += profiler.getCalls();
            }
            profiler.reset();
        }
        // pdfx=N: every N ticks a point defence shoots down a shot, as PointDefenseTurret does it (beam, hit, spark):
        // from left of the view centre at a target up and to the right, turning round
        if(powerAll) for(var b : mindustry.gen.Groups.build){
            // (a sandbox power source next to each point defence: the power graph sets the status anew every frame)
            // (and next to anything else that runs on power: repair turrets...)
            if((b instanceof mindustry.world.blocks.defense.turrets.PointDefenseTurret.PointDefenseBuild || b.block.consumesPower && b.block != Blocks.powerSource) && !poweredPd.contains(b.pos())){
                poweredPd.add(b.pos());
                int below = b.tileY() - b.block.size / 2 - 1;
                var t = Vars.world.tile(b.tileX(), below);
                if(t != null && t.build == null) put(b.tileX(), below, Blocks.powerSource, b.team);
            }
            if(b instanceof mindustry.world.blocks.defense.turrets.PointDefenseTurret.PointDefenseBuild p && Core.graphics.getFrameId() % 120 == 0)
                Log.info("[mstest] segment at @,@: efficiency @, enabled @, target @, enemy bullets @", p.tileX(), p.tileY(), p.efficiency, p.enabled, p.target, mindustry.gen.Groups.bullet.count(bb -> bb.team != p.team));
        }
        hurtUnits.each(u -> { if(u.isValid()){ u.health = Math.min(u.health, u.maxHealth * 0.25f); u.vel.setZero(); } });
        if(hurtBlocks) mindustry.gen.Groups.build.each(b -> { if(b.team == Vars.player.team() && !(b instanceof mindustry.world.blocks.storage.CoreBlock.CoreBuild) && !(b instanceof mindustry.world.blocks.units.RepairTurret.RepairPointBuild)) b.health = Math.min(b.health, b.maxHealth * 0.3f); });
        if(pdEvery > 0f && Time.time - lastPd >= pdEvery){
            lastPd = Time.time;
            float sx = camX - 60f, sy = camY - 20f, ang = 20f + (pdShots++ % 5) * 12f;
            var target = new arc.math.geom.Vec2(sx + Angles.trnsx(ang, 110f), sy + Angles.trnsy(ang, 110f));
            Fx.pointBeam.at(sx, sy, ang, Color.white, target);
            Fx.pointHit.at(target.x, target.y, Color.white);
            Fx.sparkShoot.at(sx, sy, ang, Color.white);
        }
        if(fx && Time.timeSinceMillis(lastFx) >= 200){
            lastFx = Time.millis();
            // glowing effects inside the bloom layer range, to compare bloom strengths
            for(int i = -1; i <= 1; i++){
                Fx.titanExplosion.at(camX + i * 90f, camY, Pal.accent);
                Fx.shockwave.at(camX + i * 90f, camY + 60f);
            }
        }
        // band=true: hold the shot until the drifting sun band of the glint is over the camera centre.
        // Same formula as in mshaders-post.frag (a band every 170 units along the diagonal, 0.22 periods per second).
        if(bandShot && elapsed >= need && elapsed < need + 15f){
            float at = ((camX + camY) * 0.7071f / 170f - Time.globalTime / 60f * 0.22f) % 1f;
            if(at < 0f) at += 1f;
            if(Math.abs(at - 0.25f) > 0.02f) return;
        }
        // flicker=true: before the shot, compare 8 frames in a row. Nothing in the test scene moves except the water
        // animation, so a large change from one frame to the next is flicker.
        if(pendingSprites != null){
            String names = pendingSprites;
            pendingSprites = null;
            spriteFb(names);
        }
        if(flickerShot && elapsed >= need && flickerFrames < flickerCount){
            if(flickerSet != null && flickerFrames > 0 && flickerFrames % 5 == 0 && flickerFrames / 5 < flickerSet.length) Core.settings.put(flickerSet[0], Integer.parseInt(flickerSet[flickerFrames / 5]));
            int w = Core.graphics.getWidth(), h = Core.graphics.getHeight();
            byte[] px = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
            // dumpframes=N: the first N frames of the comparison saved as pictures (to look at a frame that blinks)
            int dump = Core.settings.getInt("mshaders-test-dumpframes", 0);
            if(flickerFrames < dump){
                Pixmap shot = new Pixmap(w, h);
                java.nio.ByteBuffer buf = shot.getPixels();
                buf.clear();
                buf.put(px);
                buf.position(0);
                PixmapIO.writePng(new Fi(outDir).child("frame-" + flickerFrames + ".png"), shot);
                shot.dispose();
            }
            if(lastFrame != null && lastFrame.length == px.length){
                long sum = 0;
                int big = 0;
                for(int i = 0; i < px.length; i += 4){
                    int d = Math.abs((px[i] & 0xff) - (lastFrame[i] & 0xff)) + Math.abs((px[i + 1] & 0xff) - (lastFrame[i + 1] & 0xff)) + Math.abs((px[i + 2] & 0xff) - (lastFrame[i + 2] & 0xff));
                    sum += d;
                    if(d > 3 * 12) big++;
                }
                flickerMean = Math.max(flickerMean, sum / (float)(px.length / 4 * 3));
                flickerMax = Math.max(flickerMax, big / (float)(px.length / 4));
                // frames where many pixels jump: their number and how many
                if(big * 1000L / (px.length / 4) >= 5) flickerSpikes.append(" #").append(flickerFrames).append(":").append(big * 1000L / (px.length / 4)).append("/1000");
            }
            {
                // each frame's mean brightness: a whole-screen flash shows as one frame far off the others
                long all = 0;
                for(int i = 0; i < px.length; i += 4) all += (px[i] & 0xff) + (px[i + 1] & 0xff) + (px[i + 2] & 0xff);
                float luma = all / (float)(px.length / 4 * 3);
                flickerLumas.append(flickerFrames == 0 ? "" : " ").append(Strings.fixed(luma, 2));
                flickerLumaSeq.add(luma);
                flickerFrameIds.add(Core.graphics.getFrameId());
            }
            lastFrame = px;
            flickerFrames++;
            if(flickerFrames < flickerCount) return;
            line("  frame-to-frame change over 8 frames in a row: largest mean difference " + Strings.fixed(flickerMean, 3)
                + " (of 255), largest share of pixels changing by more than 12: " + Strings.fixed(flickerMax * 100f, 2) + "%");
            line("  mean brightness of those frames: " + flickerLumas);
            line("  frames with many pixels jumping:" + (flickerSpikes.length() == 0 ? " none" : flickerSpikes.toString()));
            // One frame (or two) brighter or darker than the frames around it, then back: a blink of the whole picture
            // or of a large part of it (falling snow changes many pixels a little, the mean hardly).
            StringBuilder blips = new StringBuilder();
            for(int i = 2; i < flickerLumaSeq.size - 2; i++){
                float around = (flickerLumaSeq.get(i - 2) + flickerLumaSeq.get(i + 2)) / 2f;
                float off = flickerLumaSeq.get(i) - around;
                if(Math.abs(off) >= 0.3f && Math.abs(flickerLumaSeq.get(i - 2) - flickerLumaSeq.get(i + 2)) < 0.3f) blips.append(" #").append(i).append("(frame ").append(flickerFrameIds.get(i)).append("):").append(Strings.fixed(off, 2));
            }
            line("  frames off the brightness of the frames around them:" + (blips.length() == 0 ? " none" : blips.toString()));
            flickerLumaSeq.clear();
            flickerFrameIds.clear();
            flickerSpikes.setLength(0);
            flickerLumas.setLength(0);
        }
        if(elapsed >= need){
            if(fpsShot && fpsFrames > 1){
                float seconds = Time.timeSinceNanos(fpsStart) / 1e9f;
                line("  frame rate: " + Strings.fixed((fpsFrames - 1) / seconds, 0) + " fps (" + (fpsFrames - 1) + " frames in " + Strings.fixed(seconds, 2) + " s) at "
                    + Core.graphics.getWidth() + "x" + Core.graphics.getHeight() + ", vsync and fps cap off");
                // (the game's own thread alone: hardly moved by whatever else the computer is busy with)
                line("  processor time: " + Strings.fixed((java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - fpsCpu) / 1e6f / (fpsFrames - 1), 3) + " ms a frame on the game's thread");
                line("  slowest frame: " + Strings.fixed(worstFrame, 1) + " ms, " + Strings.fixed(worstAt, 2) + " s into the shot (units now " + mindustry.gen.Groups.unit.size() + ")");
            }
            if(glShot && glFrames > 0){
                line("  a frame: " + glDraws / glFrames + " draw calls, " + glBinds / glFrames + " texture bindings, " + glSwitches / glFrames + " shader switches, "
                    + glCalls / glFrames + " calls in all (mean of " + glFrames + " frames)");
            }
            capture(shots.get(index)[0]);
            nextShot();
        }
    }

    void nextShot(){
        index++;
        if(index >= shots.size){
            finish("done");
            return;
        }
        String[] shot = shots.get(index);
        Vars.disableUI = true;
        fx = false;
        lamp = false;
        fpsShot = false;
        fpsFrames = 0;
        worstFrame = 0f;
        lastFrameNanos = 0L;
        glShot = false;
        glFrames = glDraws = glBinds = glSwitches = glCalls = 0;
        if(profiler != null && profiler.isEnabled()) profiler.disable();
        shotStart = Time.millis();
        bandShot = false;
        beam = false;
        flash = false;
        many = 0;
        flickerShot = false;
        flickerFrames = 0;
        flickerMean = flickerMax = 0f;
        lastFrame = null;
        if(Core.scene.getDialog() != null) Core.scene.getDialog().hide();
        line("");
        line("shot " + shot[0] + ": " + shot[1]);
        for(String kv : shot[1].split(",")){
            if(!kv.contains("=")) continue;
            String k = kv.substring(0, kv.indexOf('=')).trim(), v = kv.substring(kv.indexOf('=') + 1).trim();
            switch(k){
                case "ui" -> Vars.disableUI = !Boolean.parseBoolean(v);
                case "fx" -> fx = Boolean.parseBoolean(v);
                // clearfx=true: the effects on screen removed (a crawling unit's dust hides it)
                case "clearfx" -> {
                    var gone = new arc.struct.Seq<mindustry.gen.Drawc>();
                    for(var d : mindustry.gen.Groups.draw) if(d instanceof mindustry.gen.EffectState) gone.add(d);
                    gone.each(mindustry.gen.Drawc::remove);
                    line("  effects removed: " + gone.size);
                }
                case "pdfx" -> pdEvery = Float.parseFloat(v);
                case "hurt" -> {
                    String[] names = v.split("[+]");
                    for(int i = 0; i < names.length; i++){
                        var type = Vars.content.unit(names[i]);
                        if(type == null){ line("  no unit " + names[i]); continue; }
                        float ux = camX - 30f + i * 26f, uy = camY - 34f + (i % 2) * 16f;
                        var u = type.spawn(Vars.player.team(), ux, uy);
                        u.health = u.maxHealth * 0.25f;
                        hurtUnits.add(u);
                        line("  hurt " + names[i] + " at " + (int)ux + "," + (int)uy);
                    }
                }
                case "hurtblocks" -> hurtBlocks = Boolean.parseBoolean(v);
                case "repairlist" -> {
                    // who heals with a beam: blocks (repair point / turret) and unit weapons (RepairBeamWeapon)
                    var out = new StringBuilder();
                    for(var b : Vars.content.blocks()) if(b instanceof mindustry.world.blocks.units.RepairTurret r) out.append(r.name).append(" (len ").append(r.length).append(" range ").append(r.repairRadius).append(" width ").append(r.beamWidth).append(" color ").append(r.laserColor).append("), ");
                    for(var u : Vars.content.units()) u.weapons.each(w -> { if(w instanceof mindustry.type.weapons.RepairBeamWeapon r) out.append(u.name).append("/").append(w.name).append(" (x ").append(w.x).append(" y ").append(w.y).append(" shootY ").append(w.shootY).append(" width ").append(r.beamWidth).append(" color ").append(r.laserColor).append(" heal ").append(r.healColor).append("), "); });
                    line("  repair beams: " + out);
                }
                case "bulletsizes" -> {
                    // every turret's and unit's drawn shot: width x height (which are big enough to show cut in two)
                    var out = new StringBuilder();
                    for(var b : Vars.content.blocks()){
                        if(b instanceof mindustry.world.blocks.defense.turrets.ItemTurret t) t.ammoTypes.each((item, bt) -> { if(bt instanceof mindustry.entities.bullet.BasicBulletType bb) out.append(t.name).append("/").append(item.name).append(" ").append(bb.width).append("x").append(bb.height).append(", "); });
                    }
                    for(var u : Vars.content.units()) u.weapons.each(w -> { if(w.bullet instanceof mindustry.entities.bullet.BasicBulletType bb) out.append(u.name).append(" ").append(bb.width).append("x").append(bb.height).append(", "); });
                    line("  bullet sizes: " + out);
                }
                case "players" -> {
                    // who this game knows as players (the player list), and the ids the client takes for removed
                    var out = new StringBuilder();
                    for(var p : mindustry.gen.Groups.player) out.append(p.name).append("#").append(p.id).append(p == Vars.player ? "(me)" : "").append(" unit ").append(p.unit() == null ? "-" : p.unit().type.name + "#" + p.unit().id).append(", ");
                    String removed = "-";
                    try{
                        var f = mindustry.core.NetClient.class.getDeclaredField("removed");
                        f.setAccessible(true);
                        removed = f.get(Vars.netClient).toString();
                    }catch(Throwable t){
                        removed = t.toString();
                    }
                    line("  players: " + mindustry.gen.Groups.player.size() + " - " + out + " removed ids: " + removed);
                }
                case "smalltree" -> {
                    // our team's unit tree made with a small world's size, as the menu scene left it (RTS dead in multiplayer)
                    var data = Vars.player.team().data();
                    data.unitTree = new arc.math.geom.QuadTree<>(new arc.math.geom.Rect(-250f, -250f, 1460f, 884f));
                    line("  unit tree set small: " + data.unitTree.bounds);
                }
                case "treeinfo" -> {
                    var data = Vars.player.team().data();
                    var wb = Vars.world.getQuadBounds(new arc.math.geom.Rect());
                    line("  unit tree: " + (data.unitTree == null ? "none" : data.unitTree.bounds.toString()) + ", world " + wb + ", units " + data.units.size);
                }
                case "powerall" -> powerAll = Boolean.parseBoolean(v);
                case "charge" -> {
                    // (batteries are not in Groups.build: they do not update)
                    // charge=0+30+100: the batteries of the map from left to right filled that far, in percent (the last number for the rest)
                    String[] a = v.split("[+]");
                    var cells = new arc.struct.Seq<mindustry.gen.Building>();
                    for(var b : Vars.state.teams.get(Vars.player.team()).buildings) if(b.block instanceof mindustry.world.blocks.power.Battery) cells.add(b);
                    cells.sort(b -> b.x);
                    for(int i = 0; i < cells.size; i++) cells.get(i).power.status = Integer.parseInt(a[Math.min(i, a.length - 1)]) / 100f;
                    line("  charged " + cells.size + " batteries: " + v);
                }
                case "lamp" -> lamp = Boolean.parseBoolean(v);
                case "fps" -> fpsShot = Boolean.parseBoolean(v);
                case "gl" -> {
                    glShot = Boolean.parseBoolean(v);
                    if(glShot){
                        if(profiler == null) profiler = new arc.profiling.GLProfiler(Core.graphics);
                        profiler.enable();
                    }
                }
                case "band" -> bandShot = Boolean.parseBoolean(v);
                case "beam" -> beam = Boolean.parseBoolean(v);
                case "laser" -> laser = Boolean.parseBoolean(v);
                case "host" -> {
                    // host=PORT: this game is hosted on the LAN (a second test game joins it: join=)
                    try{
                        Vars.net.host(Integer.parseInt(v));
                        line("  hosting on port " + v + ", server " + Vars.net.server());
                    }catch(Throwable t){
                        line("  could not host: " + t);
                    }
                    if(!rtsHooked){
                        rtsHooked = true;
                        // every command the game carries out (InputHandler.commandUnits fires this as it runs)
                        Events.run(Trigger.unitCommandPosition, () -> {
                            rtsGot++;
                            int n = 0, at = 0;
                            for(var u : mindustry.gen.Groups.unit){
                                if(u.controller() instanceof mindustry.ai.types.CommandAI ai){
                                    n++;
                                    if(ai.targetPos != null) at++;
                                }
                            }
                            line("  [" + Time.millis() + "] got command #" + rtsGot + " (" + (Vars.net.server() ? "server" : Vars.net.client() ? "client" : "local") + "): command AIs " + n + ", with a target " + at);
                        });
                    }
                }
                case "army" -> {
                    // army=TYPE@N: N units of that type for the default team, around the camera
                    String[] a = v.split("@");
                    var type = Vars.content.unit(a[0]);
                    int n = a.length > 1 ? Integer.parseInt(a[1]) : 10;
                    // (army=TYPE@N@TX@TY: at that tile instead)
                    float ax = a.length > 3 ? Float.parseFloat(a[2]) * Vars.tilesize : camX, ay = a.length > 3 ? Float.parseFloat(a[3]) * Vars.tilesize : camY;
                    for(int i = 0; i < n && type != null; i++) type.spawn(Vars.state.rules.defaultTeam, ax + (i % 5) * 12f - 24f, ay + (i / 5) * 12f - 12f);
                    line("  army: " + n + " " + a[0] + " for " + Vars.state.rules.defaultTeam + " at " + (int)(camX / 8) + "," + (int)(camY / 8));
                }
                case "beamfx" -> {
                    // beamfx=DIR@K@LEN@WIDTH: a heavy laser beam (corvus) held from the first test lamp, the share K of its life gone; "off": none
                    try{
                        Class<?> c = Class.forName("mshaders.ShotFx", true, Vars.mods.mainLoader());
                        var field = c.getDeclaredField("holdBeam");
                        field.setAccessible(true);
                        if(v.equals("off") || lampPos == null) field.set(null, null);
                        else{
                            String[] p = v.split("@");
                            field.set(null, new float[]{lampPos[0], lampPos[1], Float.parseFloat(p[0]), Float.parseFloat(p[1]),
                                p.length > 2 ? Float.parseFloat(p[2]) : 200f, p.length > 3 ? Float.parseFloat(p[3]) : 75f});
                        }
                        line("  beamfx " + v + (lampPos == null ? " (no test lamp: blocks=true first)" : ""));
                    }catch(Throwable e){
                        line("  beamfx: " + e);
                    }
                }
                case "shotfx", "chargefx" -> {
                    // shotfx=DIR@BIG@K[@ring]: a big shot (ShotFx) held at the first test lamp, firing towards DIR degrees, BIG 0..1, the share K of its life gone; "ring": a black hole letting go
                    // chargefx=DIR@C@REACH[@HOLE]: a charge held there, C 0..1 full, HOLE 0..1 a black hole (corvus); "off" for either: none
                    try{
                        Class<?> c = Class.forName("mshaders.ShotFx", true, Vars.mods.mainLoader());
                        var field = c.getDeclaredField(k.equals("shotfx") ? "hold" : "holdCharge");
                        field.setAccessible(true);
                        if(v.equals("off") || lampPos == null) field.set(null, null);
                        else{
                            String[] p = v.split("@");
                            float d = Float.parseFloat(p[0]), b = Float.parseFloat(p[1]), q = p.length > 2 ? Float.parseFloat(p[2]) : (k.equals("shotfx") ? 0.2f : 24f);
                            field.set(null, k.equals("shotfx") ? new float[]{lampPos[0], lampPos[1], d, b, q, p.length > 3 && p[3].equals("ring") ? 1f : 0f} : new float[]{lampPos[0], lampPos[1], d, b, q, p.length > 3 ? Float.parseFloat(p[3]) : 0f});
                        }
                        line("  " + k + " " + v + (lampPos == null ? " (no test lamp: blocks=true first)" : ""));
                    }catch(Throwable e){
                        line("  " + k + ": " + e);
                    }
                }
                case "killall" -> {
                    // killall=true: every unit of the player's team in the world dies now (a whole army blowing up at once)
                    int killed = 0;
                    for(var u : mindustry.gen.Groups.unit.copy(new arc.struct.Seq<>())){
                        if(u.team == Vars.player.team() && u != Vars.player.unit()){
                            u.kill();
                            killed++;
                        }
                    }
                    line("  killed " + killed + " units");
                }
                case "unitcap" -> {
                    // unitcap=N: the team unit limit (per type) set to N, not counting cores (big armies: type.spawn checks no limit, but units over it are removed)
                    Vars.state.rules.unitCapVariable = false;
                    Vars.state.rules.unitCap = Integer.parseInt(v);
                    line("  unit cap " + v);
                }
                case "join" -> {
                    // join=IP@PORT: this game joins a hosted one, as the join dialog does
                    String[] a = v.split("@");
                    // (the dialog refuses to join with no name: a test profile may have none)
                    if(Vars.player.name == null || Vars.player.name.trim().isEmpty()) Vars.player.name = "tester";
                    Vars.ui.join.connect(a[0], Integer.parseInt(a[1]));
                    line("  joining " + v);
                }
                case "rts" -> {
                    // rts=TICKS@COUNT: every TICKS ticks, all of our team's units that can be commanded are selected and
                    // sent to a point (two points by turns) the way a right click in command mode does (commandTap)
                    String[] a = v.split("@");
                    rtsEvery = Float.parseFloat(a[0]);
                    rtsLeft = a.length > 1 ? Integer.parseInt(a[1]) : 20;
                    rtsLast = Time.time;
                    if(!rtsDriven){
                        rtsDriven = true;
                        Events.run(Trigger.update, this::rtsStep);
                    }
                }
                case "burn" -> {
                    // burn=N: N tiles around the middle of the view kept burning (Fires.create again now and then)
                    burn = Integer.parseInt(v);
                    Vars.state.rules.fire = true;
                }
                case "preset" -> {
                    // preset=NAME: a preset of the mod (ShaderMod.preset(String)), and what it left each setting at
                    try{
                        Class<?> c = Class.forName("mshaders.ShaderMod", true, Vars.mods.mainLoader());
                        var m = c.getDeclaredMethod("preset", String.class);
                        m.setAccessible(true);
                        m.invoke(null, v);
                        var all = c.getDeclaredMethod("allKeys");
                        all.setAccessible(true);
                        StringBuilder on = new StringBuilder(), off = new StringBuilder();
                        for(Object pk : (Iterable<?>)all.invoke(null)){
                            String key = (String)pk;
                            Object val = Core.settings.has(key) ? Core.settings.get(key, null) : Core.settings.getDefault(key);
                            if(val instanceof Boolean bo) (bo ? on : off).append(key.replace("mshaders-", "")).append(' ');
                        }
                        line("  preset " + v + ": on " + on);
                        line("  preset " + v + ": off " + off);
                    }catch(Throwable t){
                        line("  preset " + v + " failed: " + t);
                    }
                }
                case "puddle" -> {
                    // puddle=LIQUID@AMOUNT@DX@DY: a puddle of that liquid that many tiles from the camera
                    String[] a = v.split("@");
                    var liquid = Vars.content.liquid(a[0]);
                    var tile = Vars.world.tileWorld(camX + Float.parseFloat(a[2]) * Vars.tilesize, camY + Float.parseFloat(a[3]) * Vars.tilesize);
                    if(liquid != null && tile != null) mindustry.entities.Puddles.deposit(tile, liquid, Float.parseFloat(a[1]));
                    line("  puddle " + v + (liquid == null || tile == null ? " (not made)" : ""));
                }
                case "bolts" -> {
                    String[] a = v.split("@");
                    bolts = Integer.parseInt(a[0]);
                    boltEvery = a.length > 1 ? Float.parseFloat(a[1]) : 20f;
                }
                case "flamespin" -> flameSpin = Float.parseFloat(v);
                case "fire" -> {
                    // fire=N[@ANGLE]: ammo N (-2 = whatever liquid it holds now), aimed at that angle (else where its head points)
                    String[] a = v.split("@");
                    fire = a[0].equals("false") ? -1 : a[0].equals("true") ? 0 : Integer.parseInt(a[0]);
                    fireAim = a.length > 1 ? Float.parseFloat(a[1]) : Float.NaN;
                    fireFrom = Time.time;
                    fireReported = false;
                }
                case "flame" -> {
                    // flame=true, or flame=N: that ammo of the turret (0 = its first)
                    flame = !v.equals("false");
                    flameAmmo = v.equals("true") || v.equals("false") ? 0 : Integer.parseInt(v);
                    flameShot = null;
                }
                case "flash" -> flash = Boolean.parseBoolean(v);
                case "boom" -> {
                    // boom=true: the explosion of a thorium reactor (the effect alone, nothing is destroyed), four tiles right of the first test lamp
                    if(lampPos != null && Boolean.parseBoolean(v)) Fx.reactorExplosion.at(lampPos[0] + 32f, lampPos[1]);
                }
                case "many" -> many = Integer.parseInt(v);
                case "basemany" -> baseMany = Integer.parseInt(v);
                case "flickerset" -> flickerSet = v.equals("false") ? null : v.split(":");
                case "edgeshots" -> edgeShots = Integer.parseInt(v);
                case "manyspread" -> manySpread = Float.parseFloat(v);
                case "illuminator" -> placeIlluminator();
                case "lampconfig" -> {
                    // lampconfig=true: open the config of the illuminator (illuminator=true), as a tap on it does
                    if(lampPos != null){
                        var b = Vars.world.build((int)(lampPos[0] / Vars.tilesize), (int)(lampPos[1] / Vars.tilesize));
                        if(b != null){
                            Vars.control.input.config.showConfig(b);
                            line("  config of " + b.block.name + " shown: " + Vars.control.input.config.isShown());
                        }
                    }
                }
                case "lampcolor" -> {
                    // colour of that illuminator, RRGGBB (the same setting a player changes by tapping the lamp)
                    var lampBuild = lampPos == null ? null : Vars.world.build((int)(lampPos[0] / Vars.tilesize), (int)(lampPos[1] / Vars.tilesize));
                    if(lampBuild != null && lampBuild.block == Blocks.illuminator) lampBuild.configureAny(Color.valueOf(v).rgba());
                    else line("  no illuminator to colour");
                }
                case "tick" -> Vars.state.tick = Double.parseDouble(v);
                case "flicker" -> flickerShot = Boolean.parseBoolean(v);
                case "flickern" -> flickerCount = Integer.parseInt(v);
                case "dark" -> {
                    // the map rule that turns on the game's own lighting (dark maps); test profile only
                    // dark=true / false, or dark=0.95: how dark (the share of light the darkness takes away; true = 0.78)
                    boolean number = !v.equals("true") && !v.equals("false");
                    Vars.state.rules.lighting = number || Boolean.parseBoolean(v);
                    Vars.state.rules.ambientLight.set(0.02f, 0.02f, 0.06f, number ? Float.parseFloat(v) : 0.78f);
                }
                case "fog" -> Vars.state.rules.fog = Vars.state.rules.staticFog = Boolean.parseBoolean(v);
                // haze=false: the map without the red haze of a scorching planet (the game draws it while this bit is set)
                case "haze" -> Vars.state.rules.env = Boolean.parseBoolean(v) ? Vars.state.rules.env | mindustry.world.meta.Env.scorching : Vars.state.rules.env & ~mindustry.world.meta.Env.scorching;
                case "icons" -> {
                    // icons=BLOCK+BLOCK: each block's generated icon layers, and a turret's drawer parts
                    for(String name : v.split("[+]")){
                        var block = Vars.content.block(name);
                        if(block == null){ line("  no such block: " + name); continue; }
                        var sb = new StringBuilder("  " + name + ": ");
                        for(var r : block.getGeneratedIcons()) sb.append(r instanceof arc.graphics.g2d.TextureAtlas.AtlasRegion a ? a.name : String.valueOf(r)).append(' ').append(r.width).append('x').append(r.height).append(", ");
                        if(block instanceof mindustry.world.blocks.defense.turrets.Turret t && t.drawer instanceof mindustry.world.draw.DrawTurret dt){
                            sb.append(" | parts ").append(dt.parts.size).append(':');
                            for(var p : dt.parts) sb.append(' ').append(p.getClass().getSimpleName()).append(p instanceof mindustry.entities.part.RegionPart rp ? "(" + rp.suffix + ", mirror " + rp.mirror + ", regions " + (rp.regions == null ? 0 : rp.regions.length) + ")" : "");
                            sb.append(" | preview ").append(dt.preview != null && dt.preview.found()).append(" base ").append(dt.base != null && dt.base.found());
                        }
                        line(sb.toString());
                    }
                }
                case "factory" -> {
                    // factory=BLOCK@DX:DY@FRACTION: a unit factory DX,DY tiles from the core, making its first unit, that
                    // far along (it is not powered or fed: only how it looks part made)
                    String[] a = v.split("@");
                    var core = Vars.player.team().core();
                    var block = Vars.content.block(a[0]);
                    if(core == null || !(block instanceof mindustry.world.blocks.units.UnitFactory uf)){
                        line("  no core or no such unit factory: " + a[0]);
                    }else{
                        int tx = core.tileX() + Integer.parseInt(a[1].split(":")[0]), ty = core.tileY() + Integer.parseInt(a[1].split(":")[1]);
                        for(int dx = -2; dx <= block.size + 1; dx++) for(int dy = -2; dy <= block.size + 1; dy++){
                            var t = Vars.world.tile(tx + dx - 1, ty + dy - 1);
                            if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
                        }
                        var t = Vars.world.tile(tx, ty);
                        if(t != null && t.build == null) t.setBlock(block, Vars.player.team(), 1);
                        if(t != null && t.build instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild b){
                            // (a fourth part picks the plan: factory=BLOCK@DX:DY@FRACTION@PLAN)
                            b.currentPlan = a.length > 3 ? Integer.parseInt(a[3]) : 0;
                            b.progress = uf.plans.get(b.currentPlan).time * Float.parseFloat(a.length > 2 ? a[2] : "0.5");
                            b.speedScl = 1f;
                            line("  " + a[0] + " at " + tx + "," + ty + " making " + uf.plans.get(b.currentPlan).unit.name + ", " + b.fraction());
                        }else line("  could not place " + a[0]);
                    }
                }
                case "recon" -> {
                    // recon=BLOCK@DX:DY@FRACTION@UNIT: a reconstructor DX,DY tiles from the core, upgrading a UNIT put in
                    // it, that far along (not powered: only how it looks part done)
                    String[] a = v.split("@");
                    var core = Vars.player.team().core();
                    var block = Vars.content.block(a[0]);
                    var type = a.length > 3 ? Vars.content.unit(a[3]) : null;
                    if(core == null || !(block instanceof mindustry.world.blocks.units.Reconstructor rc) || type == null){
                        line("  no core, no such reconstructor or unit: " + v);
                    }else{
                        int tx = core.tileX() + Integer.parseInt(a[1].split(":")[0]), ty = core.tileY() + Integer.parseInt(a[1].split(":")[1]);
                        for(int dx = -3; dx <= block.size + 2; dx++) for(int dy = -3; dy <= block.size + 2; dy++){
                            var t = Vars.world.tile(tx + dx - 1, ty + dy - 1);
                            if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
                        }
                        var t = Vars.world.tile(tx, ty);
                        if(t != null && t.build == null) t.setBlock(block, Vars.player.team(), 1);
                        if(t != null && t.build instanceof mindustry.world.blocks.units.Reconstructor.ReconstructorBuild b){
                            b.payload = new mindustry.world.blocks.payloads.UnitPayload(type.create(b.team));
                            b.payVector.setZero();
                            b.payRotation = b.rotdeg();
                            b.progress = rc.constructTime * Float.parseFloat(a[2]);
                            b.speedScl = 1f;
                            reconPlaced = b;
                            reconFraction = Float.parseFloat(a[2]);
                            line("  " + a[0] + " at " + tx + "," + ty + " upgrading " + type.name + " -> " + b.upgrade(type) + ", constructing " + b.constructing() + ", " + b.progress / rc.constructTime);
                        }else line("  could not place " + a[0]);
                    }
                }
                // reconhold=true: every update put the reconstructor placed by recon= back at its asked share, working
                // full speed (speedScl 1), so the shots show it as it looks while it runs (unpowered, its speed falls to
                // 0: a cold band, a dim blueprint)
                case "reconhold" -> reconHold = Boolean.parseBoolean(v);
                // pod=BLOCK@DX:DY@FRACTION: a launch pad DX,DY tiles from the core ("none": no pad - the plain launchpod
                // is drawn) with the pod it sends up already in the air, that far along its flight; held there every update
                // landpod=DX:DY@FRACTION: a landing pad DX,DY tiles from the core with a pod coming down onto it, that far
                // along (0 = high above, 1 = landed); held there every update
                case "landpod" -> {
                    String[] a = v.split("@");
                    var core = Vars.player.team().core();
                    if(core == null){
                        line("  no core");
                    }else{
                        int tx = core.tileX() + Integer.parseInt(a[0].split(":")[0]), ty = core.tileY() + Integer.parseInt(a[0].split(":")[1]);
                        var t = Vars.world.tile(tx, ty);
                        if(t != null && t.build == null) t.setBlock(Blocks.landingPad, Vars.player.team(), 0);
                        if(t != null && t.build instanceof mindustry.world.blocks.campaign.LandingPad.LandingPadBuild pad){
                            pad.arriving = mindustry.content.Items.copper;
                            landFraction = Float.parseFloat(a[1]);
                            pad.arrivingTimer = landFraction;
                            landHeld = pad;
                            line("  landing pad at " + tx + "," + ty + ", pod " + landFraction + " of the way down, sprite " + ((mindustry.world.blocks.campaign.LandingPad)pad.block).podRegion);
                        }else line("  could not place a landing pad there");
                    }
                }
                case "pod" -> {
                    String[] a = v.split("@");
                    var core = Vars.player.team().core();
                    var block = a[0].equals("none") ? null : Vars.content.block(a[0]);
                    if(core == null){
                        line("  no core");
                    }else{
                        int tx = core.tileX() + Integer.parseInt(a[1].split(":")[0]), ty = core.tileY() + Integer.parseInt(a[1].split(":")[1]);
                        var t = Vars.world.tile(tx, ty);
                        if(block != null && t != null && t.build == null) t.setBlock(block, Vars.player.team(), 0);
                        // (the pod of an earlier shot away: one pod in the picture)
                        if(podHeld != null && podHeld.isAdded()) podHeld.remove();
                        if(t != null){
                            var pod = mindustry.gen.LaunchPayload.create();
                            pod.set(t.build != null ? t.build : t);
                            pod.lifetime(120f);
                            pod.team(Vars.player.team());
                            podFraction = Float.parseFloat(a[2]);
                            pod.time(120f * podFraction);
                            pod.add();
                            podHeld = pod;
                            line("  pod over " + (t.build == null ? "nothing" : t.build.block.name) + " at " + tx + "," + ty + ", " + podFraction + " along");
                        }else line("  no tile there");
                    }
                }
                case "buildat" -> {
                    // buildat=BLOCK@DX:DY: the player's unit builds that block DX,DY tiles from the core (the unit put
                    // 4 tiles below it, the core filled with every item); buildat=break@DX:DY breaks what stands there
                    String[] a = v.split("@");
                    var core = Vars.player.team().core();
                    var unit = Vars.player.unit();
                    if(core == null || unit == null){
                        line("  no core or unit to build with");
                    }else{
                        // (not the sandbox: there everything is built at once)
                        Vars.state.rules.infiniteResources = false;
                        Vars.state.rules.instantBuild = false;
                        Vars.state.rules.teams.get(unit.team).infiniteResources = false;
                        Vars.state.rules.teams.get(unit.team).cheat = false;
                        for(var item : Vars.content.items()) core.items.set(item, Math.max(core.items.get(item), Math.min(core.storageCapacity, 4000)));
                        int tx = core.tileX() + Integer.parseInt(a[1].split(":")[0]), ty = core.tileY() + Integer.parseInt(a[1].split(":")[1]);
                        unit.set(tx * Vars.tilesize, (ty - 4) * Vars.tilesize);
                        unit.rotation = 90f;
                        var plan = a[0].equals("break") ? new mindustry.entities.units.BuildPlan(tx, ty) : new mindustry.entities.units.BuildPlan(tx, ty, a.length > 2 ? Integer.parseInt(a[2]) : 0, Vars.content.block(a[0]));
                        lastBuildX = tx; lastBuildY = ty;
                        unit.clearBuilding();
                        unit.updateBuilding = true;
                        unit.addBuild(plan);
                        line("  " + unit.type.name + " " + (plan.breaking ? "breaks" : "builds " + a[0]) + " at " + tx + "," + ty + ", can build " + unit.canBuild() + ", valid " + (plan.breaking ? mindustry.world.Build.validBreak(unit.team, tx, ty) : mindustry.world.Build.validPlace(plan.block, unit.team, tx, ty, 0)));
                    }
                }
                case "buildspeed" -> Vars.state.rules.buildSpeedMultiplier = Float.parseFloat(v);
                case "buildinfo" -> {
                    var unit = Vars.player.unit();
                    var plan = unit == null ? null : unit.buildPlan();
                    var b = plan == null ? null : Vars.world.build(plan.x, plan.y);
                    var at = Vars.world.tile(lastBuildX, lastBuildY);
                    line("  at the spot: " + (at == null ? "-" : at.block().name + (at.build == null ? "" : " (" + at.build.getClass().getSimpleName() + ")")));
                    line("  building " + (unit != null && unit.activelyBuilding()) + ", plan " + (plan == null ? "-" : plan.x + "," + plan.y + (plan.breaking ? " break" : " " + plan.block.name))
                        + ", progress " + (b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild cb ? cb.progress : -1f) + ", beams drawn " + staticField("mshaders.Builds", "drawn"));
                }
                case "coreland" -> {
                    // coreland=land|launch: the player's core comes down (as at the start of a sector) or goes up (the
                    // launch animation alone, Renderer.showLaunch: no sector is left)
                    var core = Vars.player.team().core();
                    if(core == null) line("  no core");
                    else{
                        if(v.equals("launch")) Vars.renderer.showLaunch(core); else Vars.renderer.showLanding(core);
                        line("  core " + v + ": land time " + Vars.renderer.getLandTime() + ", launching " + Vars.renderer.isLaunching());
                    }
                }
                case "landtime" -> {
                    // landtime=T: hold the landing/launch at that moment (Renderer.landTime, counts down)
                    holdLand = Float.parseFloat(v);
                    Vars.renderer.landTime = holdLand;
                }
                case "atcore" -> {
                    var core = Vars.player.team().core();
                    if(core != null){
                        camX = core.x + Float.parseFloat(v.split(":")[0]) * Vars.tilesize;
                        camY = core.y + Float.parseFloat(v.split(":")[1]) * Vars.tilesize;
                        camSet = true;
                    }
                }
                // view=x:y: the view (and with it where field, blocks ... are put) at that tile of the map, the same
                // in every run - the place the camera picks for itself differs from run to run
                case "view" -> {
                    viewX = Integer.parseInt(v.split(":")[0]);
                    viewY = Integer.parseInt(v.split(":")[1]);
                    camX = (viewX + viewW / 2f) * Vars.tilesize;
                    camY = (viewY + viewH / 2f) * Vars.tilesize;
                    camSet = true;
                }
                case "blocks" -> placeBlocks();
                case "pave" -> pave(v);
                case "churn" -> churn = Boolean.parseBoolean(v);
                case "construct" -> construct = Boolean.parseBoolean(v);
                case "brokenicon" -> {
                    // brokenicon=BLOCK: that block has a missing icon, as a careless content mod's
                    try{
                        var field = mindustry.world.Block.class.getDeclaredField("generatedIcons");
                        field.setAccessible(true);
                        field.set(Vars.content.block(v), new TextureRegion[]{null});
                        line("  icon of " + v + " taken away: " + (Vars.content.block(v).getGeneratedIcons()[0] == null));
                    }catch(Exception e){
                        line("  brokenicon: " + e);
                    }
                }
                case "hot" -> hot = Boolean.parseBoolean(v);
                case "smoke" -> smoke = Boolean.parseBoolean(v);
                case "hitwalls" -> hitWalls = Boolean.parseBoolean(v);
                case "warmcrafters" -> warmCrafters = Float.parseFloat(v);
                case "lake" -> {
                    // lake=true: deep water all over the view (for units on water)
                    int cx = (int)(camX / Vars.tilesize), cy = (int)(camY / Vars.tilesize);
                    for(int dx = -30; dx <= 30; dx++) for(int dy = -18; dy <= 18; dy++){
                        var t = Vars.world.tile(cx + dx, cy + dy);
                        if(t == null) continue;
                        if(t.block() != Blocks.air) t.setAir();
                        t.setFloor(Blocks.deepwater.asFloor());
                    }
                    Vars.renderer.blocks.floor.reload();
                }
                case "walkers" -> {
                    // walkers=TYPE+TYPE..: units of those types that walk round in circles beside the middle of the view
                    walkers.clear();
                    String[] types = v.split("[+]");
                    for(int i = 0; i < types.length; i++){
                        var type = Vars.content.unit(types[i]);
                        if(type != null) walkers.add(type.spawn(Vars.player.team(), camX, camY));
                    }
                    walkStart = Time.time;
                }
                case "belts" -> {
                    // belts=true: a running conveyor line (titanium) and below it one held stopped (switched off), left of the middle
                    int cx = (int)(camX / Vars.tilesize) - 10, cy = (int)(camY / Vars.tilesize);
                    stoppedBelts.clear();
                    for(int dx = 0; dx < 8; dx++) for(int row = 0; row < 2; row++){
                        var t = Vars.world.tile(cx + dx, cy + row * 3);
                        if(t == null) continue;
                        if(t.block() != Blocks.air) t.setAir();
                        t.setBlock(Blocks.titaniumConveyor, Vars.player.team(), 0);
                        if(row == 1 && t.build != null) stoppedBelts.add(t.build);
                    }
                }
                case "smelters" -> {
                    // smelters=true: four silicon smelters side by side, a little right of the middle
                    int cx = (int)(camX / Vars.tilesize) + 6, cy = (int)(camY / Vars.tilesize);
                    for(int dx = -2; dx <= 4; dx++) for(int dy = -2; dy <= 4; dy++){
                        var t = Vars.world.tile(cx + dx, cy + dy);
                        if(t != null && t.block() != Blocks.air) t.setAir();
                    }
                    for(int i = 0; i < 2; i++) for(int j = 0; j < 2; j++) Vars.world.tile(cx + i * 2, cy + j * 2).setBlock(Blocks.siliconSmelter, Vars.player.team(), 0);
                }
                case "beams" -> {
                    beams = Boolean.parseBoolean(v);
                    beamWalls = false;
                }
                case "pools" -> {
                    // pools=true: three round pools beside the middle of the view - slag, tar, cryofluid
                    mindustry.world.Block[] kinds = {Blocks.slag, Blocks.tar, Blocks.cryofluid};
                    int mx = (int)(camX / Vars.tilesize), my = (int)(camY / Vars.tilesize);
                    for(int pk = 0; pk < 3; pk++){
                        int cx = mx - 14 + pk * 14, cy = my;
                        for(int dx = -6; dx <= 6; dx++){
                            for(int dy = -6; dy <= 6; dy++){
                                if(dx * dx + dy * dy > 30) continue;
                                var t = Vars.world.tile(cx + dx, cy + dy);
                                if(t == null) continue;
                                if(t.build != null || t.block() != Blocks.air) t.setAir();
                                t.setFloor(kinds[pk].asFloor());
                            }
                        }
                    }
                    Vars.renderer.blocks.floor.reload();
                    line("  pools of slag, tar and cryofluid");
                }
                case "ownhere" -> {
                    // ownhere=DX:DY: the player's unit is put that far (world units) from the middle of the view
                    String[] p = v.split(":");
                    if(Vars.player.unit() != null) Vars.player.unit().set(camX + Float.parseFloat(p[0]), camY + Float.parseFloat(p[1]));
                }
                case "weather" -> {
                    // weather=NAME: the game's own weather of that name starts (rain, snowing, sandstorm, ...), at full strength
                    for(mindustry.type.Weather w : Vars.content.<mindustry.type.Weather>getBy(mindustry.ctype.ContentType.weather)){
                        if(w.name.equals(v)){
                            mindustry.gen.WeatherState st = w.create(1f, 60f * 600f);
                            st.opacity(1f);
                            line("  weather " + v + " started");
                        }
                    }
                }
                case "wind" -> {
                    // wind=DEG: every weather going on blows that way (two runs to be compared)
                    for(var st : mindustry.gen.Groups.weather) st.windVector.set(1f, 0f).rotate(Float.parseFloat(v));
                }
                case "shore" -> placeShore();
                case "belt" -> placeBelt();
                case "sortrow" -> placeSortRow();
                case "blockrow" -> placeBlockRow(v);
                case "dumpweather" -> {
                    // dumpweather=NAME: every field of that weather, to the report
                    for(mindustry.type.Weather w : Vars.content.<mindustry.type.Weather>getBy(mindustry.ctype.ContentType.weather)){
                        if(!w.name.equals(v)) continue;
                        StringBuilder sb = new StringBuilder("  " + v + " (" + w.getClass().getName() + "):");
                        for(Class<?> c = w.getClass(); c != null && c != Object.class; c = c.getSuperclass()){
                            for(java.lang.reflect.Field f : c.getDeclaredFields()){
                                if(java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                                try{
                                    f.setAccessible(true);
                                    Object val = f.get(w);
                                    if(val instanceof Number || val instanceof Boolean || val instanceof String || val instanceof Color) sb.append(' ').append(f.getName()).append('=').append(val);
                                }catch(Throwable ignored){}
                            }
                        }
                        line(sb.toString());
                        line("  minScale " + Vars.renderer.minScale() + ", maxScale " + Vars.renderer.maxScale() + ", scale now " + Vars.renderer.getDisplayScale() + ", camera " + Core.camera.width + "x" + Core.camera.height);
                    }
                }
                case "loadsave" -> {
                    // loadsave=PATH@X@Y: a save played (not as a sector), the camera on that tile
                    String[] a = v.split("@");
                    mindustry.io.SaveIO.load(Core.files.absolute(a[0]));
                    Vars.state.rules.sector = null;
                    Vars.state.set(mindustry.core.GameState.State.playing);
                    if(a.length > 2){
                        Core.camera.position.set(Float.parseFloat(a[1]) * Vars.tilesize, Float.parseFloat(a[2]) * Vars.tilesize);
                        Vars.player.set(Core.camera.position);
                    }
                    if(a.length > 3 && a[3].equals("clear")){
                        for(var w : mindustry.gen.Groups.weather.copy(new Seq<>())) w.remove();
                    }
                    StringBuilder ws = new StringBuilder();
                    for(var w : mindustry.gen.Groups.weather) ws.append(w.weather.name).append(" ").append(w.intensity).append("/").append(w.opacity).append("; ");
                    line("  loaded " + a[0] + " weather: " + ws + " rules weather " + Vars.state.rules.weather.size);
                }
                case "camblock" -> {
                    // camblock=NAME[@N]: the camera held on the N-th building of that block (0 = first), and where each is
                    String[] a = v.split("@");
                    int want = a.length > 1 ? Integer.parseInt(a[1]) : 0, seen = 0;
                    for(var b : mindustry.gen.Groups.build){
                        if(!b.block.name.equals(a[0])) continue;
                        line("  " + a[0] + " #" + seen + " at tile " + b.tileX() + "," + b.tileY() + " rotation " + b.rotation);
                        if(seen++ == want){
                            camX = b.x;
                            camY = b.y;
                            camSet = true;
                        }
                    }
                    if(seen == 0) line("  no " + a[0] + " in this map");
                }
                case "floorhere" -> {
                    // floorhere=NAME@R: that floor on every tile within R tiles of the camera (buildings kept)
                    String[] a = v.split("@");
                    var floor = Vars.content.block(a[0]);
                    int r = a.length > 1 ? Integer.parseInt(a[1]) : 15;
                    int cx = (int)((camSet ? camX : Core.camera.position.x) / Vars.tilesize), cy = (int)((camSet ? camY : Core.camera.position.y) / Vars.tilesize);
                    if(floor == null || !floor.isFloor()){
                        line("  not a floor: " + a[0]);
                    }else{
                        for(int x = cx - r; x <= cx + r; x++) for(int y = cy - r; y <= cy + r; y++){
                            var t = Vars.world.tile(x, y);
                            if(t == null) continue;
                            if(t.build == null && t.block() != Blocks.air) t.setAir();
                            t.setFloor(floor.asFloor());
                            t.setOverlay(Blocks.air);
                        }
                        Vars.renderer.blocks.floor.reload();
                        line("  floor " + a[0] + " around " + cx + "," + cy + " r " + r);
                    }
                }
                case "orehere" -> {
                    // orehere=NAME@R: that ore on every free tile within R tiles of the camera (as floorhere)
                    String[] a = v.split("@");
                    var ore = Vars.content.block(a[0]);
                    int r = a.length > 1 ? Integer.parseInt(a[1]) : 6;
                    int cx = (int)((camSet ? camX : Core.camera.position.x) / Vars.tilesize), cy = (int)((camSet ? camY : Core.camera.position.y) / Vars.tilesize);
                    if(ore == null || !ore.isOverlay()){
                        line("  not an ore: " + a[0]);
                    }else{
                        for(int x = cx - r; x <= cx + r; x++) for(int y = cy - r; y <= cy + r; y++){
                            var t = Vars.world.tile(x, y);
                            if(t != null && t.build == null) t.setOverlay(ore);
                        }
                        Vars.renderer.blocks.floor.reload();
                        line("  ore " + a[0] + " around " + cx + "," + cy + " r " + r);
                    }
                }
                case "resave" -> {
                    // resave=IN@OUT: a campaign save (copied into the test profile) written again with no sector, for a
                    // scene behind the menu - loaded as a sector, the game would take it for that sector of the campaign
                    String[] a = v.split("@");
                    try{
                        mindustry.io.SaveIO.load(Core.files.absolute(a[0]));
                        String had = Vars.state.rules.sector == null ? "none" : Vars.state.rules.sector.planet.name + "-" + Vars.state.rules.sector.id;
                        Vars.state.rules.sector = null;
                        int mine = 0;
                        for(var b : mindustry.gen.Groups.build) if(b.team == Vars.state.rules.defaultTeam) mine++;
                        mindustry.io.SaveIO.write(Core.files.absolute(a[1]));
                        line("  resaved " + a[0] + " (sector " + had + ", map " + Vars.world.width() + "x" + Vars.world.height() + ", buildings " + mindustry.gen.Groups.build.size() + ", own " + mine + ", weather " + Vars.state.rules.weather.size + ", lighting " + Vars.state.rules.lighting + ") -> " + a[1]);
                    }catch(Throwable t){
                        line("  could not resave " + a[0] + ": " + t);
                    }
                }
                case "put" -> {
                    // put=name@dx@dy[@rotation]: one block (or boulder) that many tiles from where blockrow starts (row 9 above the test buildings)
                    String[] a = v.split("@");
                    var block = Vars.content.block(a[0]);
                    var t = block == null ? null : Vars.world.tile(baseX + Integer.parseInt(a[1]), baseY + 9 + Integer.parseInt(a[2]));
                    if(t != null){
                        t.setBlock(block, Vars.player.team(), a.length > 3 ? Integer.parseInt(a[3]) : 0);
                        line("  put " + a[0] + " at " + t.x + "," + t.y);
                    }else line("  could not put " + v);
                }
                case "texpages" -> {
                    // texpages=true: the sizes of the textures blocks' icons are on, and which blocks are not on duo's page
                    var duoTex = mindustry.content.Blocks.duo.region.texture;
                    line("  duo page " + duoTex.width + "x" + duoTex.height);
                    int other = 0;
                    for(var bl : Vars.content.blocks()){
                        if(bl.fullIcon == null || bl.fullIcon.texture == null || bl.fullIcon.texture == duoTex) continue;
                        if(other++ < 40) line("  other page: " + bl.name + " " + bl.fullIcon.texture.width + "x" + bl.fullIcon.texture.height);
                    }
                    line("  blocks on another page: " + other);
                }
                case "partsinfo" -> {
                    // partsinfo=BLOCK: how that turret is drawn - its regions and its parts (class, under, layer, name)
                    var bl = Vars.content.block(v);
                    if(bl instanceof mindustry.world.blocks.defense.turrets.Turret tu && tu.drawer instanceof mindustry.world.draw.DrawTurret dt){
                        line("  " + v + ": region " + tu.region + " base " + dt.base + " layer " + dt.turretLayer + " parts " + dt.parts.size);
                        for(int pi = 0; pi < dt.parts.size; pi++){
                            var part = dt.parts.get(pi);
                            try{
                                String s = "    part " + part.getClass().getName() + " under=" + part.under;
                                if(part instanceof mindustry.entities.part.RegionPart rp) s += " suffix=" + rp.suffix + " layer=" + rp.layer + " layerOffset=" + rp.layerOffset + " mirror=" + rp.mirror;
                                line(s);
                            }catch(Throwable t){ line("    part ? " + t); }
                        }
                    }else line("  " + v + ": no DrawTurret");
                }
                case "heatturrets" -> {
                    // heatturrets=H: every turret of ours as hot as if under fire (HitHeat.warm)
                    int n = 0;
                    try{
                        var m = Vars.mods.mainLoader().loadClass("mshaders.HitHeat").getMethod("warm", int.class, float.class);
                        for(var bd : Vars.state.teams.get(Vars.player.team()).buildings){
                            if(bd instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild){ m.invoke(null, bd.pos(), Float.parseFloat(v)); n++; }
                        }
                    }catch(Throwable t){ line("  no heat: " + t); }
                    line("  heated " + n + " turret(s)");
                }
                case "fillliquid" -> {
                    // fillliquid=NAME: every building of ours that holds liquids is filled with it
                    var liq = Vars.content.liquid(v);
                    int n = 0;
                    if(liq != null) for(var bd : Vars.state.teams.get(Vars.player.team()).buildings){
                        if(bd.liquids == null || !bd.block.hasLiquids) continue;
                        bd.liquids.clear();
                        bd.liquids.add(liq, bd.block.liquidCapacity);
                        n++;
                    }
                    line("  filled " + n + " building(s) with " + v);
                }
                case "iconscan" -> {
                    // iconscan=true: blocks whose icon (fullIcon) is solid where the picture drawn in the world (region) is clear
                    int listed = 0, same = 0, sized = 0, tried = 0, failed = 0;
                    for(var bl : Vars.content.blocks()){
                        if(!bl.hasBuilding() || bl.fullIcon == null || bl.region == null || !bl.region.found()) continue;
                        if(bl.fullIcon == bl.region){ same++; continue; }
                        if(bl.fullIcon.width != bl.region.width || bl.fullIcon.height != bl.region.height){ sized++; continue; }
                        tried++;
                        try{
                            byte[] pi = regionPixels(bl.fullIcon), pr = regionPixels(bl.region);
                            int extra = 0, total = 0;
                            for(int px = 3; px < pi.length && px < pr.length; px += 4){
                                boolean i = (pi[px] & 0xff) > 127, r = (pr[px] & 0xff) > 127;
                                if(i) total++;
                                if(i && !r) extra++;
                            }
                            if(extra > total / 20){ line("  icon>region " + bl.name + " " + extra + "/" + total); listed++; }
                        }catch(Throwable t){ if(failed++ == 0) line("  iconscan error: " + t); }
                    }
                    line("  iconscan: " + listed + " listed, " + tried + " tried, " + same + " same, " + sized + " other size, " + failed + " failed");
                }
                case "fillbelt" -> {
                    // fillbelt=ITEM: every conveyor gets a load of that item (put a wall at the end and they clog)
                    // (fillbelt=ITEM@N: N of them on each, 4 by default)
                    String[] fa = v.split("@");
                    var item = Vars.content.item(fa[0]);
                    int many = fa.length > 1 ? Integer.parseInt(fa[1]) : 4;
                    int n = 0;
                    if(item != null) for(var bd : Vars.state.teams.get(Vars.player.team()).buildings){
                        if(bd instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild cb){
                            for(int q = 0; q < many; q++) if(cb.acceptStack(item, 1, null) > 0) cb.handleStack(item, 1, null);
                            n++;
                        }else if(bd instanceof mindustry.world.blocks.distribution.Duct.DuctBuild db){
                            // a duct: one item in it
                            if(db.current == null){ db.items.add(item, 1); db.current = item; }
                            n++;
                        }else if(bd instanceof mindustry.world.blocks.distribution.StackConveyor.StackConveyorBuild sb){
                            // a plastanium conveyor: one bundle on it, standing where it is
                            sb.items.add(item, 10);
                            sb.lastItem = item;
                            if(sb.link == -1) sb.link = sb.tile.pos();
                            n++;
                        }
                    }
                    line("  filled " + n + " conveyor(s) with " + v);
                }
                case "drill" -> placeDrill();
                case "peekdrill" -> {
                    // peekdrill=true (after drill=true): three ores under the drill and none on one tile, and the cursor on it
                    var d = Vars.world.build(baseX + 1, baseY);
                    if(d != null){
                        mindustry.world.Block[] ores = {Blocks.oreCopper, Blocks.oreLead, Blocks.oreCopper, Blocks.air};
                        int oreAt = 0;
                        for(var t : d.tile.getLinkedTiles(new arc.struct.Seq<>())) t.setOverlay(ores[oreAt++ % 4]);
                        Vars.renderer.blocks.floor.reload();
                        try{
                            Class<?> c = Vars.mods.mainLoader().loadClass("mshaders.OrePeek");
                            c.getField("testX").setFloat(null, d.x);
                            c.getField("testY").setFloat(null, d.y);
                        }catch(Throwable t){
                            line("  no peek: " + t);
                        }
                        camX = d.x;
                        camY = d.y;
                        camSet = true;
                    }
                }
                case "peektop" -> {
                    // peektop=DX:DY: the cursor taken to be DX,DY tiles from the core (TopPeek: a factory's or
                    // reconstructor's top goes see-through under it); peektop=off: the real cursor again
                    var core = Vars.player.team().core();
                    float hx = Float.NaN, hy = Float.NaN;
                    if(!v.equals("off") && core != null){
                        hx = (core.tileX() + Float.parseFloat(v.split(":")[0])) * Vars.tilesize;
                        hy = (core.tileY() + Float.parseFloat(v.split(":")[1])) * Vars.tilesize;
                    }
                    try{
                        Class<?> c = Vars.mods.mainLoader().loadClass("mshaders.TopPeek");
                        c.getField("testX").setFloat(null, hx);
                        c.getField("testY").setFloat(null, hy);
                        var at = Float.isNaN(hx) ? null : Vars.world.buildWorld(hx, hy);
                        line("  cursor at " + hx + "," + hy + (at == null ? "" : " over " + at.block.name));
                    }catch(Throwable t){
                        line("  no top peek: " + t);
                    }
                }
                case "drillbelt" -> placeDrillBelt();
                case "row" -> placeRow();
                case "cluster" -> placeCluster();
                case "walls" -> placeWalls();
                case "drivers" -> placeDrivers();
                case "turrets" -> placeTurrets(v);
                case "glassrig" -> placeGlass();
                case "glassspin" -> glassSpin = Float.parseFloat(v);
                case "warm" -> turretWarm = Float.parseFloat(v);
                case "aim" -> driverAim = Float.parseFloat(v);
                case "recoil" -> driverRecoil = Float.parseFloat(v);
                case "joins" -> placeJoins();
                case "camcore" -> {
                    // camcore=DX:DY: the camera DX,DY tiles from the core, as unitat counts (cam counts from the test
                    // blocks, which do not stand at the same place in every run)
                    var core = Vars.player.team().core();
                    if(core != null){
                        camX = (core.tileX() + Float.parseFloat(v.split(":")[0])) * Vars.tilesize;
                        camY = (core.tileY() + Float.parseFloat(v.split(":")[1])) * Vars.tilesize;
                        camSet = true;
                    }
                }
                case "cam" -> {
                    camX = (baseX + Float.parseFloat(v.split(":")[0]) + 0.5f) * Vars.tilesize;
                    camY = (baseY + Float.parseFloat(v.split(":")[1]) + 0.5f) * Vars.tilesize;
                    camSet = true;
                }
                case "walkspin" -> walkSpin = Float.parseFloat(v);
                case "pan" -> {
                    panX = Float.parseFloat(v.split(":")[0]);
                    panY = Float.parseFloat(v.split(":")[1]);
                }
                case "field" -> placeField();
                case "fieldof" -> placeFieldOf(v);
                case "wallshapes" -> placeWallShapes(v);
                case "fill" -> fillBelts();
                case "joincam" -> {
                    camX = (joinX + 6 * Integer.parseInt(v) + 0.5f) * Vars.tilesize;
                    camY = (joinY + 0.5f) * Vars.tilesize;
                }
                case "time" -> holdTime = Float.parseFloat(v);
                case "door" -> placeDoor();
                case "dooropen" -> {
                    // the same call the game makes when a player taps the door
                    var doorBuild = baseW == 0 ? null : Vars.world.build(baseX + 14, baseY + 3);
                    if(doorBuild != null && doorBuild.block == Blocks.door) doorBuild.configureAny(Boolean.parseBoolean(v));
                    else line("  no door to open");
                }
                case "paint" -> paintFloors(v);
                case "ore" -> paintOre(v);
                case "blockpayload" -> {
                    // blockpayload=BLOCK[@UNIT]: a building of that block carried by a quad (or that unit) held in the air,
                    // 7 tiles left of the middle of the view (TopPeek: a carried factory keeps its top while one of its kind is hovered)
                    String[] bpa = v.split("@");
                    var block = Vars.content.block(bpa[0]);
                    var carrierType = bpa.length > 1 ? Vars.content.unit(bpa[1]) : UnitTypes.quad;
                    if(carrierType == null) carrierType = UnitTypes.quad;
                    if(block == null){
                        line("  no such block: " + v);
                        continue;
                    }
                    var team = Vars.player.team();
                    float cx = camSet ? camX : Core.camera.position.x, cy = camSet ? camY : Core.camera.position.y;
                    var carrier = carrierType.spawn(team, cx - 7 * Vars.tilesize, cy);
                    carrier.controller(new mindustry.entities.units.AIController(){
                        @Override
                        public void updateMovement(){
                            unit.vel.setZero();
                        }

                        @Override
                        public void updateTargeting(){
                        }
                    });
                    if(carrier instanceof mindustry.gen.Payloadc carries) carries.addPayload(new mindustry.world.blocks.payloads.BuildPayload(block, team));
                    else line("  " + carrierType.name + " carries nothing");
                    line("  " + block.name + " carried by a " + carrierType.name + " at " + (int)(carrier.x / Vars.tilesize) + "," + (int)(carrier.y / Vars.tilesize));
                    // and one on a payload conveyor 4 tiles below the middle of the view (the quad draws its load under itself)
                    int tx = (int)(cx / Vars.tilesize), ty = (int)(cy / Vars.tilesize) - 4;
                    var t = Vars.world.tile(tx, ty);
                    if(t != null) t.setBlock(Blocks.payloadConveyor, team, 0);
                    if(Vars.world.build(tx, ty) instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild pc){
                        pc.handlePayload(pc, new mindustry.world.blocks.payloads.BuildPayload(block, team));
                        line("  " + block.name + " on a payload conveyor at " + tx + "," + ty);
                    }
                }
                case "payloads" -> {
                    // payloads=UNIT: that unit carried as payload two ways, left and right of the middle of the view - by a
                    // mega held in the air, and on a payload conveyor (the end of a short line, where it stops)
                    var type = Vars.content.unit(v);
                    if(type == null){
                        line("  no such unit: " + v);
                        continue;
                    }
                    var team = Vars.player.team();
                    // (where the camera is set to go - atcore, cam - else where it is)
                    float cx = camSet ? camX : Core.camera.position.x, cy = camSet ? camY : Core.camera.position.y;
                    // (a quad: the mega is no carrier in this version)
                    var mega = UnitTypes.quad.spawn(team, cx - 7 * Vars.tilesize, cy);
                    mega.controller(new mindustry.entities.units.AIController(){
                        @Override
                        public void updateMovement(){
                            unit.vel.setZero();
                        }

                        @Override
                        public void updateTargeting(){
                        }
                    });
                    ((mindustry.gen.Payloadc)mega).addPayload(new mindustry.world.blocks.payloads.UnitPayload(type.create(team)));
                    int tx = (int)(cx / Vars.tilesize) + 3, ty = (int)(cy / Vars.tilesize);
                    // (one conveyor alone: the payload goes to its end and stays, there being nothing to pass it to)
                    var t = Vars.world.tile(tx, ty);
                    if(t != null) t.setBlock(Blocks.payloadConveyor, team, 0);
                    var first = Vars.world.build(tx, ty);
                    if(first instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild pc){
                        pc.handlePayload(pc, new mindustry.world.blocks.payloads.UnitPayload(type.create(team)));
                    }
                    line("  payloads: " + type.name + " on a mega and on a payload conveyor");
                }
                case "payline" -> {
                    // payline=UNIT@N@ROT@FRAC: N payload conveyors in a line from the middle of the view, facing ROT (0
                    // right, 1 up ...), a UNIT put on the first one FRAC of the way along it (it then rides on, to the
                    // next conveyor - the maker's picture: a unit going from one conveyor onto the next)
                    String[] a = v.split("@");
                    var type = Vars.content.unit(a[0]);
                    int n = Integer.parseInt(a[1]), rot = Integer.parseInt(a[2]);
                    float frac = a.length > 3 ? Float.parseFloat(a[3]) : 0f;
                    var team = Vars.player.team();
                    float cx = camSet ? camX : Core.camera.position.x, cy = camSet ? camY : Core.camera.position.y;
                    int tx = (int)(cx / Vars.tilesize), ty = (int)(cy / Vars.tilesize);
                    int dx = rot == 0 ? 3 : rot == 2 ? -3 : 0, dy = rot == 1 ? 3 : rot == 3 ? -3 : 0;
                    for(int i = 0; i < n; i++){
                        for(int ox = -1; ox <= 1; ox++) for(int oy = -1; oy <= 1; oy++){
                            var c = Vars.world.tile(tx + dx * i + ox, ty + dy * i + oy);
                            if(c != null && c.build == null && c.block() != Blocks.air) c.setAir();
                        }
                        var t = Vars.world.tile(tx + dx * i, ty + dy * i);
                        if(t != null) t.setBlock(Blocks.payloadConveyor, team, rot);
                    }
                    // (or a building of that block, if there is no such unit)
                    var lineBlock = type == null ? Vars.content.block(a[0]) : null;
                    if((type != null || lineBlock != null) && Vars.world.build(tx, ty) instanceof mindustry.world.blocks.payloads.PayloadConveyor.PayloadConveyorBuild pc){
                        pc.handlePayload(pc, type != null ? new mindustry.world.blocks.payloads.UnitPayload(type.create(team)) : new mindustry.world.blocks.payloads.BuildPayload(lineBlock, team));
                        // (how far along it: PayloadConveyor's progress counts up to moveTime)
                        pc.progress = ((mindustry.world.blocks.payloads.PayloadConveyor)pc.block).moveTime * frac;
                    }
                    line("  payline: " + n + " conveyors facing " + rot + ", " + a[0] + " on the first");
                }
                case "payin" -> {
                    // payin=HOLDER@BLOCK[@loaded]: a payload block (loader, unloader, constructor, assembler, mass driver...)
                    // in the middle of the view, holding a building of BLOCK (the team cheats: it may be anything)
                    String[] a = v.split("@");
                    var holder = Vars.content.block(a[0]);
                    var held = a.length > 1 ? Vars.content.block(a[1]) : null;
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    float cx = camSet ? camX : Core.camera.position.x, cy = camSet ? camY : Core.camera.position.y;
                    int tx = (int)(cx / Vars.tilesize), ty = (int)(cy / Vars.tilesize);
                    var t = holder == null ? null : Vars.world.tile(tx, ty);
                    if(t == null || held == null){
                        line("  could not put " + v);
                        continue;
                    }
                    t.setBlock(holder, team, 0);
                    var b = Vars.world.build(tx, ty);
                    var payload = new mindustry.world.blocks.payloads.BuildPayload(held, team);
                    if(b instanceof mindustry.world.blocks.payloads.PayloadBlock.PayloadBlockBuild<?> pb){
                        @SuppressWarnings("unchecked")
                        var raw = (mindustry.world.blocks.payloads.PayloadBlock.PayloadBlockBuild<mindustry.world.blocks.payloads.Payload>)pb;
                        raw.payload = payload;
                        raw.payVector.setZero();
                        raw.payRotation = 0f;
                        payload.set(b.x, b.y, 0f);
                        if(b instanceof mindustry.world.blocks.payloads.PayloadMassDriver.PayloadDriverBuild pd && a.length > 2){
                            pd.loaded = true;
                            pd.effectDelayTimer = 0f;
                        }
                        line("  payin: " + held.name + " in a " + holder.name + " at " + tx + "," + ty);
                    }else line("  " + holder.name + " holds no payloads");
                }
                case "accel" -> {
                    // accel=DX:DY@P[@HEAT]: an interplanetary accelerator DX,DY tiles from the core, its core built that far (P,
                    // 1 = done: the core sits printed over it); accel=launch@F: the last one placed launching, held F of
                    // the way (past 0.65 the core is in the air)
                    String[] a = v.split("@");
                    if(a[0].equals("launch")){
                        if(accelPlaced == null || !accelPlaced.isValid()) line("  no accelerator placed");
                        else{
                            Vars.renderer.showLaunch(accelPlaced);
                            holdLand = accelPlaced.launchDuration() * (1f - Float.parseFloat(a[1]));
                            Vars.renderer.landTime = holdLand;
                            // (beginLaunch puts a picture over the screen that turns white once the launch would be over)
                            Core.scene.getElements().each(e -> e instanceof arc.scene.ui.Image && e.getActions().size > 0, arc.scene.Element::remove);
                            line("  accel launching, land time " + holdLand);
                        }
                        continue;
                    }
                    var core = Vars.player.team().core();
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    var t = core == null ? null : Vars.world.tile(core.tile.x + Integer.parseInt(a[0].split(":")[0]), core.tile.y + Integer.parseInt(a[0].split(":")[1]));
                    if(t == null){
                        line("  could not put accelerator");
                        continue;
                    }
                    t.setBlock(Blocks.interplanetaryAccelerator, team, 0);
                    if(Vars.world.build(t.x, t.y) instanceof mindustry.world.blocks.campaign.Accelerator.AcceleratorBuild acc){
                        acc.progress = a.length > 1 ? Float.parseFloat(a[1]) : 1f;
                        // (accel=DX:DY@P@HEAT: how warm it is - unpowered it cools to 0)
                        acc.heat = a.length > 2 ? Float.parseFloat(a[2]) : 1f;
                        accelPlaced = acc;
                        line("  accelerator at " + t.x + "," + t.y + ", core " + acc.progress);
                    }
                }
                case "contentlist" -> {
                    // contentlist=PATH[@erekir]: the Serpulo (or Erekir) buildings and units (shown, not hidden) to a text file, one a line:
                    // block NAME CATEGORY SIZE / unit NAME KIND - for the sheet of what has no normal map yet
                    boolean onErekir = v.endsWith("@erekir");
                    var serpulo = onErekir ? mindustry.content.Planets.erekir : mindustry.content.Planets.serpulo;
                    var out = new StringBuilder();
                    for(var b : Vars.content.blocks()){
                        if(!b.hasBuilding() || b.isHidden() || !b.isOnPlanet(serpulo) || !b.isVisible()) continue;
                        out.append("block ").append(b.name).append(' ').append(b.category).append(' ').append(b.size).append('\n');
                    }
                    for(var u : Vars.content.units()){
                        if(u.isHidden() || !u.isOnPlanet(serpulo)) continue;
                        out.append("unit ").append(u.name).append(' ').append(u.constructor.get().getClass().getSimpleName()).append('\n');
                    }
                    Core.files.absolute(onErekir ? v.substring(0, v.length() - 7) : v).writeString(out.toString());
                    line("  content list written to " + v);
                }
                case "freeze" -> freeze = Boolean.parseBoolean(v);
                case "jam" -> {
                    // jam=true: every unit factory of the team makes its first unit at once (the team cheats: no power,
                    // no items needed) - a factory whose front is blocked holds the finished unit (the maker: "when
                    // something blocks the front of a unit factory it looks like that")
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    int n = 0;
                    for(var b : Vars.state.teams.get(team).buildings){
                        if(b instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild f){
                            f.currentPlan = 0;
                            f.progress = 1e6f;
                            n++;
                        }
                    }
                    line("  jam: " + n + " factories");
                }
                case "unitat" -> {
                    // unitat=UNIT@DX:DY@ROT: a unit of ours standing DX,DY tiles from the core, facing ROT degrees (to
                    // set beside something drawn the same way: a unit put together in a factory)
                    String[] a = v.split("@");
                    var core = Vars.player.team().core();
                    var type = Vars.content.unit(a[0]);
                    if(core != null && type != null){
                        float ux = (core.tileX() + Float.parseFloat(a[1].split(":")[0])) * Vars.tilesize, uy = (core.tileY() + Float.parseFloat(a[1].split(":")[1])) * Vars.tilesize;
                        var u = type.spawn(Vars.player.team(), ux, uy);
                        u.rotation = a.length > 2 ? Float.parseFloat(a[2]) : 90f;
                        if(u instanceof mindustry.gen.Mechc m) m.baseRotation(u.rotation);
                        lastUnit = u;
                        line("  " + a[0] + " standing at " + ux + "," + uy);
                    }
                }
                case "unitwarm" -> {
                    // unitwarm=0..1: the weapons of all units as far into their shot (warm, reloading, kicked back, aimed a
                    // little aside) - to see their moving parts moved (give it after unitat, with freeze=true)
                    float w = Float.parseFloat(v);
                    for(var u : mindustry.gen.Groups.unit){
                        for(var m : u.mounts){
                            m.warmup = m.smoothReload = m.recoil = w;
                            m.reload = m.weapon.reload * w;
                            if(m.recoils != null) java.util.Arrays.fill(m.recoils, w);
                            if(m.weapon.rotate) m.rotation = 25f * w;
                        }
                    }
                }
                case "drive" -> {
                    // drive=SHOOT: every unit of ours but the player's goes round in a circle at its own speed, its weapons
                    // aimed at a point that goes round it the other way, and fires all the time if SHOOT is true
                    boolean fire = Boolean.parseBoolean(v);
                    int driven = 0;
                    for(var u : mindustry.gen.Groups.unit){
                        if(u.team != Vars.player.team() || u == Vars.player.unit()) continue;
                        float from = u.rotation;
                        u.controller(new mindustry.entities.units.AIController(){
                            float t;
                            @Override
                            public void updateUnit(){
                                t += Time.delta;
                                float way = from + t * 1.2f, aim = from - t * 0.8f;
                                float ax = unit.x + Angles.trnsx(aim, 90f), ay = unit.y + Angles.trnsy(aim, 90f);
                                unit.movePref(new arc.math.geom.Vec2().trns(way, unit.speed()));
                                if(!unit.type.omniMovement || unit.type.flying) unit.lookAt(way);
                                else unit.lookAt(ax, ay);
                                unit.health = unit.maxHealth;
                                unit.isShooting = fire;
                                for(var m : unit.mounts){
                                    m.aimX = ax;
                                    m.aimY = ay;
                                    m.rotate = true;
                                    m.shoot = fire;
                                }
                            }
                        });
                        driven++;
                    }
                    line("  drive: " + driven + " units, firing " + fire);
                }
                case "partpass" -> {
                    // partpass=false/true: the shader mod without / with the shading of units' moving parts and of weapons on
                    // a layer of their own, switched while the game runs (what they cost, on the very same scene)
                    boolean on = Boolean.parseBoolean(v);
                    try{
                        Class<?> c = Class.forName("mshaders.Surfaces", true, Vars.mods.mainLoader());
                        var live = c.getDeclaredField("live");
                        live.setAccessible(true);
                        ObjectMap<?, ?> looks = Reflect.get(c, live.get(null), "looks");
                        for(Object look : looks.values()){
                            if(!partsKept.containsKey(look)) partsKept.put(look, new Object[]{Reflect.get(look, "parts"), new FloatSeq(Reflect.<FloatSeq>get(look, "far"))});
                            Object[] kept = partsKept.get(look);
                            Reflect.set(look, "parts", on ? kept[0] : null);
                            FloatSeq far = Reflect.get(look, "far");
                            far.clear();
                            if(on) far.addAll((FloatSeq)kept[1]);
                        }
                        line("  moving parts shaded: " + on + " (" + looks.size + " kinds of unit)");
                    }catch(Exception e){
                        fail(Strings.getStackTrace(e));
                    }
                }
                case "holdnow" -> {
                    // holdnow=true: paused at once, before another update: this shot shows the very moment of the one before
                    // it (what differs between the two was late or early in the moving picture)
                    freeze = true;
                    Vars.state.set(State.paused);
                }
                case "noability" -> {
                    // noability=true: the units there lose their abilities (navanax: its ball of light hides the gun under it)
                    for(var u : mindustry.gen.Groups.unit) u.abilities = new mindustry.entities.abilities.Ability[0];
                }
                case "unit" -> {
                    var type = Vars.content.unit(v);
                    if(unitPos != null && type != null) lastUnit = type.spawn(Vars.player.team(), unitPos[0], unitPos[1]);
                }
                case "hover" -> {
                    // a unit right over the smelter (things above a block must not take the block's shading)
                    var hoverType = Vars.content.unit(v);
                    if(hoverPos != null && hoverType != null) lastUnit = hoverType.spawn(Vars.player.team(), hoverPos[0], hoverPos[1]);
                }
                case "crowdbelow" -> crowdBelow = Float.parseFloat(v);
                case "enemyright" -> enemyRight = Float.parseFloat(v);
                case "crowd" -> spawnCrowd(v);
                case "face" -> face = Float.parseFloat(v);
                case "facestep" -> faceStep = Float.parseFloat(v);
                case "stride" -> stride = Float.parseFloat(v);
                case "close" -> arc.util.Timer.schedule(() -> {
                    // close=SECONDS: closes the dialog that is open, that long after the shot began
                    if(Core.scene.getDialog() != null) Core.scene.getDialog().hide();
                }, Float.parseFloat(v));
                case "open" -> {
                    try{
                        Object made = Vars.mods.mainLoader().loadClass(v).getDeclaredConstructor().newInstance();
                        ((arc.scene.ui.Dialog)made).show();
                        line("  opened " + v);
                    }catch(Throwable t){
                        line("  could not open " + v + ": " + t);
                    }
                }
                case "kit" -> {
                    for(String sprite : v.split("[+]")){
                        try{
                            var region = Core.atlas.find(sprite);
                            if(!region.found()){
                                line("  sprite " + sprite + ": not in atlas");
                                continue;
                            }
                            Pixmap p = Core.atlas.getPixmap(region).crop();
                            PixmapIO.writePng(new Fi(outDir).child(sprite + ".png"), p);
                            Pixmap flat = new Pixmap(p.width, p.height);
                            ObjectIntMap<Integer> used = new ObjectIntMap<>();
                            for(int x = 0; x < p.width; x++){
                                for(int y = 0; y < p.height; y++){
                                    if((p.get(x, y) & 0xff) < 128) continue;
                                    flat.set(x, y, 0x8080ffff);
                                    used.increment(p.get(x, y), 0, 1);
                                }
                            }
                            PixmapIO.writePng(new Fi(outDir).child(sprite + "-flat.png"), flat);
                            java.util.List<Integer> top = new java.util.ArrayList<>();
                            for(var e : used.entries()) top.add(e.key);
                            top.sort((c1, c2) -> used.get(c2, 0) - used.get(c1, 0));
                            StringBuilder colours = new StringBuilder();
                            for(int i = 0; i < Math.min(5, top.size()); i++) colours.append(String.format(" #%06x", top.get(i) >>> 8));
                            line("  sprite " + sprite + " " + p.width + "x" + p.height + ", " + top.size() + " colours, most used:" + colours);
                            flat.dispose();
                            p.dispose();
                        }catch(Throwable t){
                            line("  sprite " + sprite + ": " + t);
                        }
                    }
                }
                case "onwalls" -> ontoWalls();
                case "click" -> {
                    // a moment later: a dialog opened by the same shot has built itself by then. click=NAME@SECONDS
                    // presses it that long after the shot began (several presses in one shot, one after another).
                    String target = v.contains("@") ? v.substring(0, v.indexOf('@')) : v;
                    float after = v.contains("@") ? Float.parseFloat(v.substring(v.indexOf('@') + 1)) : 0.3f;
                    String wanted = target.replace('_', ' ');
                    arc.util.Timer.schedule(() -> {
                        arc.scene.Element hit = Core.scene.root.find(target);
                        if(hit == null) hit = Core.scene.root.find(e -> e instanceof arc.scene.ui.TextButton b && b.getText().toString().contains(wanted));
                        if(hit instanceof arc.scene.ui.Button b){
                            b.fireClick();
                            line("  pressed the button '" + (b instanceof arc.scene.ui.TextButton t && !t.getText().toString().isEmpty() ? target : target) + "'");
                        }else{
                            line("  no button with the name or text '" + wanted + "'");
                        }
                    }, after);
                }
                case "savefile" -> {
                    String[] ends = v.split(">", 2);
                    new Fi(ends[0]).copyTo(new Fi(ends[1]));
                    line("  copied " + new Fi(ends[0]).name() + " to " + ends[1]);
                }
                // removefile=path: a picture taken out of a watched folder while the game runs. Only inside the
                // system's folder for temporary files: the pictures of the mod itself are never deleted by a test.
                case "removefile" -> {
                    java.io.File gone = new java.io.File(v).getAbsoluteFile().toPath().normalize().toFile();
                    java.io.File temp = new java.io.File(System.getProperty("java.io.tmpdir")).getAbsoluteFile().toPath().normalize().toFile();
                    if(!gone.toPath().startsWith(temp.toPath())) line("  NOT removed (not in the temporary folder): " + v);
                    else line("  removed " + gone.getName() + ": " + gone.delete());
                }
                case "landing" -> {
                    var core = Vars.player.team().core();
                    if(v.equals("off") || core == null){
                        if(core == null) line("  no core to land");
                        if(!Float.isNaN(landing)) arc.util.Reflect.set(mindustry.core.Renderer.class, Vars.renderer, "landTime", 0.001f);
                        landing = Float.NaN;
                    }else{
                        if(Float.isNaN(landing)) Vars.renderer.showLanding(core);
                        landing = Float.parseFloat(v);
                        camSet = false;
                    }
                }
                case "spin" -> spin = Float.parseFloat(v);
                case "shields" -> placeShields();
                case "erekirshields" -> {
                    // erekirshields=true: a large shield projector, and a column of shielded walls beside it (the team cheats, so all is powered)
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    int mx = (int)(camX / Vars.tilesize), my = (int)(camY / Vars.tilesize);
                    for(int dx = -16; dx <= 16; dx++){
                        for(int dy = -12; dy <= 12; dy++){
                            var t = Vars.world.tile(mx + dx, my + dy);
                            if(t != null && t.block() != Blocks.air) t.setAir();
                        }
                    }
                    // the large shield far to the left, out of the way of the others (shields that overlap merge into one shape)
                    var big = Vars.world.tile(mx - 60, my);
                    if(big != null) big.setBlock(Blocks.largeShieldProjector, team, 0);
                    for(int dy = -6; dy <= 6; dy += 2) Vars.world.tile(mx + 2, my + dy).setBlock(Blocks.shieldedWall, team, 0);
                    Vars.world.tile(mx + 40, my).setBlock(Blocks.forceProjector, team, 0);
                    line("  large shield projector, shielded walls, a force projector");
                }
                case "zoomf" -> {
                    // zoomf=F: any zoom, fractions too (0.5 = as far out as the game lets a player go)
                    Vars.renderer.minZoom = Math.min(Vars.renderer.minZoom, Float.parseFloat(v));
                    Vars.renderer.setScale(Scl.scl(Float.parseFloat(v)));
                }
                case "center" -> {
                    // center=X:Y: the camera on that share of the map (0.5:0.5 = its middle)
                    camX = Vars.world.unitWidth() * Float.parseFloat(v.split(":")[0]);
                    camY = Vars.world.unitHeight() * Float.parseFloat(v.split(":")[1]);
                    camSet = true;
                    line("  camera at " + (int)(camX / 8) + "," + (int)(camY / 8) + " of " + Vars.world.width() + "x" + Vars.world.height());
                }
                case "swarm" -> {
                    // swarm=TYPE:N: N units of that kind, half the player's team and half the enemy's, scattered over
                    // the view - they fight on their own (many units, many shots)
                    String[] p = v.split(":");
                    var type = Vars.content.unit(p[0]);
                    int n = Integer.parseInt(p[1]);
                    float w = Core.camera.width * 0.45f, h = Core.camera.height * 0.45f;
                    for(int i = 0; type != null && i < n; i++){
                        var team = i % 2 == 0 ? Vars.player.team() : mindustry.game.Team.crux;
                        float side = i % 2 == 0 ? -1f : 1f;
                        type.spawn(team, camX + side * Mathf.random(0.1f, 1f) * w, camY + Mathf.range(h));
                    }
                    Vars.state.rules.waves = false;
                    line("  swarm of " + n + " " + p[0] + " (units now " + mindustry.gen.Groups.unit.size() + ")");
                }
                case "barrage" -> barrage = Integer.parseInt(v);
                case "layers" -> {
                    layersShot = Boolean.parseBoolean(v);
                    if(layersShot) layerTimer.start();
                }
                case "pulses" -> {
                    // pulses=true: a mender and an overdrive projector (no power needed) among some walls, the camera between them
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    int bx = (int)(camX / Vars.tilesize), by = (int)(camY / Vars.tilesize);
                    for(int dx = -12; dx <= 12; dx++) for(int dy = -8; dy <= 8; dy++){
                        var tt = Vars.world.tile(bx + dx, by + dy);
                        if(tt != null && tt.build == null && tt.block() != Blocks.air) tt.setAir();
                    }
                    var m = Vars.world.tile(bx - 6, by);
                    if(m != null) m.setBlock(Blocks.mendProjector, team, 0);
                    var o = Vars.world.tile(bx + 7, by);
                    if(o != null) o.setBlock(Blocks.overdriveProjector, team, 0);
                    for(int i = -3; i <= 3; i += 2){
                        var w1 = Vars.world.tile(bx - 6 + i, by + 4);
                        if(w1 != null && w1.build == null) w1.setBlock(Blocks.titaniumWall, team, 0);
                        var w2 = Vars.world.tile(bx + 7 + i, by - 4);
                        if(w2 != null && w2.build == null) w2.setBlock(Blocks.titaniumWall, team, 0);
                    }
                    pulseX = (bx - 6) * Vars.tilesize + 4f;
                    pulseY = by * Vars.tilesize + 4f;
                    camSet = true;
                    line("  mend projector and overdrive projector near " + bx + "," + by);
                }
                case "menders" -> {
                    // menders=true (after pulses=true): twelve menders packed in a block of 4 x 3 above the mend projector
                    var team = Vars.player.team();
                    int mx = (int)(pulseX / Vars.tilesize), my = (int)(pulseY / Vars.tilesize) + 6;
                    for(int i = 0; i < 4; i++) for(int j = 0; j < 3; j++){
                        var tt = Vars.world.tile(mx - 2 + i, my + j);
                        if(tt != null){
                            if(tt.build == null && tt.block() != Blocks.air) tt.setAir();
                            if(tt.build == null) tt.setBlock(Blocks.mender, team, 0);
                        }
                    }
                    camX = pulseX;
                    camY = pulseY + 48f;
                    line("  twelve menders at " + mx + "," + my);
                }
                case "menderrow" -> {
                    // menderrow=N (after pulses=true): N menders in a row, left to right, below the mend projector
                    var team = Vars.player.team();
                    int mx = (int)(pulseX / Vars.tilesize) - 2, my = (int)(pulseY / Vars.tilesize) - 6;
                    for(int i = 0; i < Integer.parseInt(v); i++){
                        var tt = Vars.world.tile(mx + i, my);
                        if(tt != null){
                            if(tt.build == null && tt.block() != Blocks.air) tt.setAir();
                            if(tt.build == null) tt.setBlock(Blocks.mender, team, 0);
                        }
                    }
                    camX = pulseX + Integer.parseInt(v) * 4f;
                    camY = pulseY - 48f;
                    line("  a row of " + v + " menders at " + mx + "," + my);
                }
                case "statuses" -> statusRow = v.split("[+]");
                case "grid" -> {
                    // grid=true: a combustion generator line feeding a few power nodes and a ground factory making daggers
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    int bx = (int)(camX / Vars.tilesize), by = (int)(camY / Vars.tilesize);
                    for(int dx = -14; dx <= 14; dx++) for(int dy = -9; dy <= 9; dy++){
                        var tt = Vars.world.tile(bx + dx, by + dy);
                        if(tt != null && tt.build == null && tt.block() != Blocks.air) tt.setAir();
                    }
                    int[][] at = {{-12, 4}, {-6, 6}, {0, 4}, {6, 6}};
                    var ft = Vars.world.tile(bx + 6, by + 1);
                    if(ft != null) ft.setBlock(Blocks.groundFactory, team, 0);
                    var gen = Vars.world.tile(bx - 12, by + 1);
                    if(gen != null) gen.setBlock(Blocks.largeSolarPanel, team, 0);
                    mindustry.gen.Building prev = null, first = null;
                    for(int[] a : at){
                        var nt = Vars.world.tile(bx + a[0], by + a[1]);
                        if(nt == null) continue;
                        nt.setBlock(Blocks.powerNode, team, 0);
                        if(prev != null && nt.build != null) prev.configureAny(nt.build.pos());
                        if(first == null) first = nt.build;
                        prev = nt.build;
                    }
                    // the nodes link to what they power (a generator takes no links of its own)
                    if(first != null && gen != null && gen.build != null) first.configureAny(gen.build.pos());
                    if(prev != null && ft != null && ft.build != null) prev.configureAny(ft.build.pos());
                    if(ft != null && ft.build instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild fb){
                        fb.configureAny(0);
                        fb.items.add(Items.silicon, 100);
                        fb.items.add(Items.lead, 100);
                    }
                    camSet = true;
                    line("  power nodes and a ground factory near " + bx + "," + by);
                }
                case "place" -> {
                    // place=BLOCK: the player is placing that block (as if picked from the menu); the cursor is held on the camera's middle
                    Vars.control.input.block = Vars.content.block(v);
                    holdCursor = true;
                    try{
                        Class<?> c = Vars.mods.mainLoader().loadClass("mshaders.Cutaway");
                        c.getField("testX").setFloat(null, camX);
                        c.getField("testY").setFloat(null, camY);
                    }catch(Throwable t){
                        line("  no cursor: " + t);
                    }
                }
                case "menderl" -> {
                    // menderl=true (after pulses=true): an L of menders, 10 across and 6 up, below the mend projector
                    var team = Vars.player.team();
                    int mx = (int)(pulseX / Vars.tilesize) - 2, my = (int)(pulseY / Vars.tilesize) - 12;
                    for(int i = 0; i < 16; i++){
                        var tt = i < 10 ? Vars.world.tile(mx + i, my) : Vars.world.tile(mx + 9, my + i - 9);
                        if(tt != null){
                            if(tt.build == null && tt.block() != Blocks.air) tt.setAir();
                            if(tt.build == null) tt.setBlock(Blocks.mender, team, 0);
                        }
                    }
                    camX = (mx + 5) * Vars.tilesize;
                    camY = (my + 3) * Vars.tilesize;
                    line("  an L of menders at " + mx + "," + my);
                }
                case "groupwave" -> {
                    // groupwave=AGE (after menderl= or menders=, time=): the wave of the group of menders nearest the camera, AGE ticks ago
                    float now = holdTime >= 0f ? holdTime : Time.time;
                    try{
                        Object r = Vars.mods.mainLoader().loadClass("mshaders.Pulses").getMethod("testGroup", float.class, float.class, float.class)
                            .invoke(null, camX, camY, now - Float.parseFloat(v));
                        line("  group wave: " + r);
                    }catch(Throwable t){
                        line("  no wave: " + t);
                    }
                }
                case "rowwave" -> {
                    // rowwave=AGE (after menderrow=16, time=): that row's wave AGE ticks after it went out
                    float now = holdTime >= 0f ? holdTime : Time.time;
                    float y0 = ((int)(pulseY / Vars.tilesize) - 6) * Vars.tilesize, x0 = ((int)(pulseX / Vars.tilesize) - 2) * Vars.tilesize;
                    try{
                        Vars.mods.mainLoader().loadClass("mshaders.Pulses").getMethod("testLine", float.class, float.class, float.class, float.class, float.class, float.class)
                            .invoke(null, x0, y0, x0 + 15 * Vars.tilesize, y0, 40f, now - Float.parseFloat(v));
                    }catch(Throwable t){
                        line("  no wave: " + t);
                    }
                }
                case "odwave" -> {
                    // odwave=AGE (after time=): the overdrive projector's faint wave AGE ticks after it went out
                    float now = holdTime >= 0f ? holdTime : Time.time;
                    try{
                        Vars.mods.mainLoader().loadClass("mshaders.Pulses").getMethod("testOverdrive", float.class, float.class, float.class, float.class)
                            .invoke(null, pulseX + 13 * Vars.tilesize, pulseY, 80f, now - Float.parseFloat(v));
                    }catch(Throwable t){
                        line("  no wave: " + t);
                    }
                }
                case "wave" -> {
                    // wave=AGE (after time=): the mend projector's wave AGE ticks after it healed
                    float now = holdTime >= 0f ? holdTime : Time.time;
                    try{
                        Vars.mods.mainLoader().loadClass("mshaders.Pulses").getMethod("testWave", float.class, float.class, float.class, float.class)
                            .invoke(null, pulseX, pulseY, 85f, now - Float.parseFloat(v));
                    }catch(Throwable t){
                        line("  no wave: " + t);
                    }
                }
                case "bigshield" -> {
                    // bigshield=true: Erekir's large shield projector (round) in the middle of the view, no power needed
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    int bx = (int)(camX / Vars.tilesize), by = (int)(camY / Vars.tilesize);
                    for(int dx = -3; dx <= 3; dx++) for(int dy = -3; dy <= 3; dy++){
                        var tt = Vars.world.tile(bx + dx, by + dy);
                        if(tt != null && tt.build == null && tt.block() != Blocks.air) tt.setAir();
                    }
                    var tt = Vars.world.tile(bx, by);
                    if(tt != null) tt.setBlock(Blocks.largeShieldProjector, team, 0);
                    camSet = true;
                    line("  large shield projector at " + bx + "," + by);
                }
                case "shieldgrid" -> {
                    // shieldgrid=COLSxROWS@SPACING: a grid of force projectors around the camera's middle, SPACING tiles
                    // apart (more shields in view than the shield shader keeps)
                    String[] a = v.split("@");
                    String[] cr = a[0].split("x");
                    int cols = Integer.parseInt(cr[0]), rows = Integer.parseInt(cr[1]), gap = a.length > 1 ? Integer.parseInt(a[1]) : 6;
                    var team = Vars.player.team();
                    Vars.state.rules.teams.get(team).cheat = true;
                    int cx = (int)(camX / Vars.tilesize), cy = (int)(camY / Vars.tilesize);
                    for(int i = 0; i < cols; i++){
                        for(int j = 0; j < rows; j++){
                            int x = cx + (int)((i - (cols - 1) / 2f) * gap), y = cy + (int)((j - (rows - 1) / 2f) * gap);
                            for(int dx = -1; dx <= 1; dx++) for(int dy = -1; dy <= 1; dy++){
                                var t = Vars.world.tile(x + dx, y + dy);
                                if(t != null && t.block() != Blocks.air) t.setAir();
                            }
                            var t = Vars.world.tile(x, y);
                            if(t != null) t.setBlock(Blocks.forceProjector, team, 0);
                        }
                    }
                    line("  shield grid " + cols + "x" + rows + " gap " + gap);
                }
                case "shields2" -> {
                    // a second force projector 7 tiles right of the first: two shields that merge
                    placeShields();
                    var t2 = Vars.world.tile((int)(shieldX / Vars.tilesize) + 7, (int)(shieldY / Vars.tilesize));
                    if(t2 != null){
                        if(t2.build == null && t2.block() != Blocks.air) t2.setAir();
                        t2.setBlock(Blocks.forceProjector, Vars.player.team(), 0);
                    }
                    if(shieldUnit != null) shieldUnit.kill();
                    shieldUnit = null;
                    camX = shieldX + 28f;
                }
                case "pelt" -> pelt = Float.parseFloat(v);
                case "shell" -> {
                    // shell=DX:DY (camera middle + that): a ripple's graphite shell, fired from 200 units to the left,
                    // timed to come down there (the shells a turret fires)
                    String[] p = v.split(":");
                    float tx = camX + Float.parseFloat(p[0]), ty = camY + Float.parseFloat(p[1]), fx = tx - 200f, fy = ty - 30f;
                    var shellType = ((mindustry.world.blocks.defense.turrets.ItemTurret)Blocks.ripple).ammoTypes.get(Items.graphite);
                    float dist = Mathf.dst(fx, fy, tx, ty);
                    shellType.create(null, mindustry.game.Team.crux, fx, fy, Angles.angle(fx, fy, tx, ty), -1f, 1f, dist / (shellType.speed * shellType.lifetime), null);
                }
                case "blast" -> {
                    // blast=DX:DY:REACH:AGE (after time=): an explosion that far from the camera's middle, AGE ticks ago
                    String[] p = v.split(":");
                    float now = holdTime >= 0f ? holdTime : Time.time;
                    try{
                        Vars.mods.mainLoader().loadClass("mshaders.Blasts").getMethod("testBlast", float.class, float.class, float.class, float.class)
                            .invoke(null, camX + Float.parseFloat(p[0]), camY + Float.parseFloat(p[1]), now - Float.parseFloat(p[3]), Float.parseFloat(p[2]));
                    }catch(Throwable t){
                        line("  no blast: " + t);
                    }
                }
                case "shieldhurt" -> shieldHurt = Float.parseFloat(v);
                case "shieldbreak" -> {
                    // breaks both shields now (and stops holding them up); shieldback=true lets them come back
                    shieldHold = false;
                    var b = Vars.world.buildWorld(shieldX, shieldY);
                    if(b instanceof mindustry.world.blocks.defense.ForceProjector.ForceBuild force) force.buildup = 1e6f;
                    if(shieldUnit != null && shieldUnit.isValid()) shieldUnit.shield = 0f;
                }
                case "shieldback" -> {
                    shieldHold = true;
                    var b = Vars.world.buildWorld(shieldX, shieldY);
                    if(b instanceof mindustry.world.blocks.defense.ForceProjector.ForceBuild force) force.buildup = 0f;
                }
                case "ring" -> {
                    // ring=DX:DY:AGE (after shields= and time=): a shot stopped that far from the projector, AGE ticks ago
                    String[] p = v.split(":");
                    float now = holdTime >= 0f ? holdTime : Time.time;
                    try{
                        Vars.mods.mainLoader().loadClass("mshaders.Shields").getMethod("testHit", float.class, float.class, float.class)
                            .invoke(null, shieldX + Float.parseFloat(p[0]), shieldY + Float.parseFloat(p[1]), now - Float.parseFloat(p[2]));
                    }catch(Throwable t){
                        line("  no ring: " + t);
                    }
                }
                case "swerve" -> {
                    swerve = Float.parseFloat(v.split(":")[0]);
                    swerveStop = v.contains(":") ? Float.parseFloat(v.split(":")[1]) : 6f;
                    // the clock runs again; the turn begins half a second from now
                    holdTime = -1f;
                    swerveFrom = Float.MAX_VALUE;
                    swerveArmed = true;
                }
                case "fly" -> {
                    flyForward = Float.parseFloat(v.split(":")[0]);
                    flySide = v.contains(":") ? Float.parseFloat(v.split(":")[1]) : 0f;
                }
                case "unitkit" -> unitKit(v);
                case "heldshot" -> heldShot = Float.parseFloat(v);
                // heldat=dx:dy: the held shot that far (world units) from the first test lamp, to move it across a block
                case "heldat" -> {
                    heldDx = Float.parseFloat(v.split(":")[0]);
                    heldDy = Float.parseFloat(v.split(":")[1]);
                }
                case "physlog" -> {
                    // physlog=true: the game's unit physics (Vars.unitPhysics): units with a body, units waiting for one
                    // (and of those, how many are no longer in the world), bodies in all, and bodies of no unit known
                    try{
                        var pp = Vars.unitPhysics;
                        var fWorlds = pp.getClass().getDeclaredField("physics");
                        var fRefs = pp.getClass().getDeclaredField("refs");
                        var fPending = pp.getClass().getDeclaredField("pendingAdds");
                        fWorlds.setAccessible(true);
                        fRefs.setAccessible(true);
                        fPending.setAccessible(true);
                        Object[] worlds = (Object[])fWorlds.get(pp);
                        Seq<?> refs = (Seq<?>)fRefs.get(pp), pending = (Seq<?>)fPending.get(pp);
                        var refClass = Class.forName("mindustry.async.PhysicsProcess$PhysicRef");
                        var fEntity = refClass.getDeclaredField("entity");
                        var fBody = refClass.getDeclaredField("body");
                        fEntity.setAccessible(true);
                        fBody.setAccessible(true);
                        var known = new java.util.IdentityHashMap<Object, Boolean>();
                        for(Object r : refs) known.put(fBody.get(r), true);
                        int gone = 0;
                        for(Object r : pending){
                            var u = (mindustry.gen.Unit)fEntity.get(r);
                            if(u == null || mindustry.gen.Groups.unit.getByID(u.id) != u) gone++;
                        }
                        int bodies = 0, ghosts = 0;
                        if(worlds != null){
                            var fBodies = Class.forName("mindustry.async.PhysicsProcess$PhysicsWorld").getDeclaredField("bodies");
                            fBodies.setAccessible(true);
                            for(Object w : worlds){
                                if(w == null) continue;
                                for(Object b : (Seq<?>)fBodies.get(w)){
                                    bodies++;
                                    if(!known.containsKey(b)) ghosts++;
                                }
                            }
                        }
                        line("  unit physics: units in the world " + mindustry.gen.Groups.unit.size() + ", with a body " + refs.size + ", waiting " + pending.size + " (gone " + gone + "), bodies " + bodies + " (of no unit: " + ghosts + ")");
                    }catch(Throwable t){
                        line("  unit physics: " + t);
                    }
                }
                case "foe" -> {
                    // foe=name@X@Y@N: N units of the other team at that tile (scattered over a few tiles), left to their own AI
                    String[] a = v.split("@");
                    var foe = Vars.content.unit(a[0]);
                    int count = a.length > 3 ? Integer.parseInt(a[3]) : 1;
                    for(int i = 0; foe != null && i < count; i++){
                        foe.spawn(Team.crux, (Float.parseFloat(a[1]) + (i % 4) * 2f) * Vars.tilesize, (Float.parseFloat(a[2]) + (i / 4) * 2f) * Vars.tilesize);
                    }
                    line("  foes: " + (foe == null ? "no such unit " + a[0] : count + " " + foe.name));
                }
                case "enemy" -> {
                    // enemy=name: a unit of the other team held to the right of the row, for the row to shoot at; nothing in the row dies
                    var foe = Vars.content.unit(v);
                    if(foe != null && lampPos != null){
                        float ex = lampPos[0] + enemyRight, ey = lampPos[1] - crowdBelow;
                        crowd.add(foe.spawn(Team.crux, ex, ey));
                        crowdAt.add(ex, ey);
                    }
                }
                // ammo=true: every item turret of the player's team gets its first kind of ammunition, so it fires at what comes near
                case "ammo" -> {
                    int fed = 0;
                    for(var build : mindustry.gen.Groups.build){
                        if(build.team != Vars.player.team() || !(build.block instanceof mindustry.world.blocks.defense.turrets.ItemTurret turret)) continue;
                        var item = turret.ammoTypes.keys().toSeq().first();
                        for(int i = 0; i < 30 && build.acceptItem(build, item); i++) build.handleItem(build, item);
                        fed++;
                    }
                    line("  ammunition given to " + fed + " turret(s)");
                }
                case "pin" -> pinAt = new float[]{(baseX + Float.parseFloat(v.split(":")[0]) + 0.5f) * Vars.tilesize, (baseY + Float.parseFloat(v.split(":")[1]) + 0.5f) * Vars.tilesize};
                case "sprites" -> dumpSprites(v);
                case "spritefiles" -> spriteFiles();
                case "spritefb" -> pendingSprites = v;
                case "mem" -> {
                    // mem=true: memory in use now, after a collection (Java heap, and native memory the engine counts)
                    System.gc();
                    var rt = Runtime.getRuntime();
                    String ws = "?";
                    try{
                        var pr = new ProcessBuilder("powershell", "-NoProfile", "-Command", "(Get-Process -Id " + ProcessHandle.current().pid() + ").WorkingSet64; (Get-Process -Id " + ProcessHandle.current().pid() + ").PrivateMemorySize64").redirectErrorStream(true).start();
                        String[] out = new String(pr.getInputStream().readAllBytes()).trim().split("[\\r\\n ]+");
                        ws = Long.parseLong(out[0]) / 1048576 + " MB working set, " + Long.parseLong(out[1]) / 1048576 + " MB private";
                    }catch(Throwable t){
                        ws = t.toString();
                    }
                    line("  memory: java heap " + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " MB; process " + ws);
                }
                case "turretlist" -> listTurrets();
                case "weaponlist" -> listWeapons();
                case "bulletinfo" -> bulletInfo(v);
                case "pdlist" -> pointDefenceList();
                case "unitcolors" -> unitColors();
                case "zoom" -> {
                    // closer than the game lets a player go (for looking at single pixels of a sprite)
                    if(Integer.parseInt(v) > Vars.renderer.maxZoomInGame) Vars.renderer.maxZoom = Vars.renderer.maxZoomInGame = Integer.parseInt(v);
                    Vars.renderer.setScale(Scl.scl(Integer.parseInt(v)));
                }
                case "sector" -> {
                    // sector=NAME: play that sector preset of the campaign (a sector save of the test profile's own)
                    var preset = Vars.content.sectors().find(p -> p.name.equals(v));
                    if(preset == null){
                        line("  no sector preset " + v);
                    }else{
                        Vars.control.playSector(preset.sector);
                        line("  playing sector " + preset.sector.planet.name + "-" + preset.sector.id + ": " + Vars.state.isCampaign());
                    }
                }
                case "savesector" -> {
                    // savesector=true: save the sector being played, as the game does when it is left
                    if(Vars.state.rules.sector == null) line("  not in a sector");
                    else{
                        var s = Vars.state.rules.sector;
                        Vars.control.saves.saveSector(s);
                        line("  saved sector " + s.planet.name + "-" + s.id + " to " + s.save.file.name() + ", has base " + s.hasBase());
                    }
                }
                case "sectorcheck" -> {
                    // sectorcheck=true: what the game keeps of each sector with a save (to see that the menu changed none of it)
                    for(var planet : Vars.content.planets()){
                        for(var s : planet.sectors){
                            if(!s.hasSave()) continue;
                            var f = s.save.file;
                            String sum;
                            try{
                                var md = java.security.MessageDigest.getInstance("SHA-256");
                                byte[] d = md.digest(f.readBytes());
                                sum = String.format("%064x", new java.math.BigInteger(1, d)).substring(0, 16);
                            }catch(Throwable t){ sum = t.toString(); }
                            line("  sector " + planet.name + "-" + s.id + ": file " + f.name() + " modified " + f.lastModified() + " sha " + sum
                                + ", info: wave " + s.info.wave + ", minutes captured " + s.info.minutesCaptured + ", json " + Integer.toHexString(mindustry.io.JsonIO.write(s.info).hashCode()) + ", now sector " + Vars.state.rules.sector);
                        }
                    }
                }
                case "menu" -> {
                    // menu=true: out of the game to the main menu (as "quit"), for the menu's background
                    Vars.logic.reset();
                    line("  to the menu: " + Vars.state.getState());
                }
                case "loadfrag" -> {
                    // loadfrag=true: the loading screen up as a Steam invite shows it ("connecting"), before anything
                    // connects; false: down again. Then where the world stands.
                    if(Boolean.parseBoolean(v)) Vars.ui.loadfrag.show("@connecting"); else Vars.ui.loadfrag.hide();
                    line("  loading screen " + (Boolean.parseBoolean(v) ? "up" : "down") + ", world " + Vars.world.width() + "x" + Vars.world.height() + ", units " + mindustry.gen.Groups.unit.size());
                }
                case "worldinfo" -> line("  world " + Vars.world.width() + "x" + Vars.world.height() + ", units " + mindustry.gen.Groups.unit.size() + ", state " + Vars.state.getState() + ", loading screen " + Vars.ui.loadfrag.shown());
                case "preview" -> {
                    if(pendingDialog != null){
                        pendingPreview = v;
                        continue;
                    }
                    showPreview(v);
                }
                case "previewold" -> {
                    // preview=SETTING: the settings preview panel shows that setting's pictures (as when it is hovered)
                    try{
                        var m = Vars.mods.mainLoader().loadClass("mshaders.Preview").getDeclaredMethod("show", String.class);
                        m.setAccessible(true);
                        m.invoke(null, v);
                        line("  preview " + v);
                    }catch(Throwable t){ line("  no preview: " + t); }
                }
                // audiolog=1: when the shot is taken, the volumes the sound and music buses really have (the test
                // cannot hear)
                case "audiolog" -> audioAtShot = true;
                case "fold" -> {
                    // fold=ID: opens or closes the mod's settings section with that id (its header button pressed:
                    // the page is built once, so the setting alone does not show it) - once the settings are open
                    if(pendingDialog != null) pendingFold = v;
                    else fold(v);
                }
                case "dialog" -> {
                    Vars.ui.settings.show();
                    pendingDialog = v;
                }
                default -> {
                    if(v.equals("true") || v.equals("false")) Core.settings.put(k, Boolean.parseBoolean(v));
                    else Core.settings.put(k, Integer.parseInt(v));
                }
            }
        }
    }

    /** Opens the settings dialog on a category ("last" or its button text); visible(int) is private, hence reflection. */
    void openSettings(String name){
        try{
            SettingsMenuDialog dialog = Vars.ui.settings;
            // dialog=dev: the game's own developer options (page 3)
            if(name.equals("dev")){
                Method page = SettingsMenuDialog.class.getDeclaredMethod("visible", int.class);
                page.setAccessible(true);
                page.invoke(dialog, 3);
                line("  developer options shown with " + dialog.dev.getSettings().map(s -> s.name));
                return;
            }
            int i = name.equals("last") ? dialog.getCategories().size - 1 : dialog.getCategories().indexOf(c -> c.name.equalsIgnoreCase(name));
            if(i < 0){
                line("  settings category not found: " + name);
                return;
            }
            Method m = SettingsMenuDialog.class.getDeclaredMethod("visible", int.class);
            m.setAccessible(true);
            m.invoke(dialog, 4 + i); // pages 0-3 are the built-in game, graphics, sound, dev tables (SettingsMenuDialog.visible)
            line("  settings category shown with " + dialog.getCategories().get(i).table.getSettings().map(s -> s.name));
        }catch(Throwable t){
            line("  could not open settings: " + t);
        }
    }

    /** Looks for the screen-sized window of tiles that is closest to 55% open water with as few walls as possible. */
    void pickCamera(){
        int ww = Vars.world.width(), wh = Vars.world.height();
        int vw = Math.min(ww, (int)(Core.graphics.getWidth() / Vars.renderer.getScale() / Vars.tilesize) + 1);
        int vh = Math.min(wh, (int)(Core.graphics.getHeight() / Vars.renderer.getScale() / Vars.tilesize) + 1);
        // sum = open water tiles, walls = tiles covered by a wall (drawn dark, whatever the floor under them is)
        int[][] sum = new int[ww + 1][wh + 1], walls = new int[ww + 1][wh + 1];
        for(int x = 0; x < ww; x++){
            for(int y = 0; y < wh; y++){
                var tile = Vars.world.tile(x, y);
                int wall = tile.block() != Blocks.air ? 1 : 0;
                boolean wanted = findFloor.isEmpty() ? tile.floor().cacheLayer == CacheLayer.water : tile.floor().name.equals(findFloor);
                int water = wall == 0 && wanted ? 1 : 0;
                sum[x + 1][y + 1] = water + sum[x][y + 1] + sum[x + 1][y] - sum[x][y];
                walls[x + 1][y + 1] = wall + walls[x][y + 1] + walls[x + 1][y] - walls[x][y];
            }
        }
        float best = Float.MAX_VALUE;
        int bx = 0, by = 0;
        for(int x = 0; x + vw <= ww; x++){
            for(int y = 0; y + vh <= wh; y++){
                float frac = (sum[x + vw][y + vh] - sum[x][y + vh] - sum[x + vw][y] + sum[x][y]) / (float)(vw * vh);
                float wallFrac = (walls[x + vw][y + vh] - walls[x][y + vh] - walls[x + vw][y] + walls[x][y]) / (float)(vw * vh);
                float score = Math.abs(frac - 0.55f) + wallFrac * 2f;
                if(score < best){
                    best = score;
                    bx = x;
                    by = y;
                }
            }
        }
        viewX = bx;
        viewY = by;
        viewW = vw;
        viewH = vh;
        camX = (bx + vw / 2f) * Vars.tilesize;
        camY = (by + vh / 2f) * Vars.tilesize;
        camSet = true;
        line("map " + mapName + " " + ww + "x" + wh + ", camera at tile " + (bx + vw / 2) + "," + (by + vh / 2) + ", view " + vw + "x" + vh + " tiles");
    }

    /** Puts a few buildings of different sizes on open land inside the view and centres the camera on them (sandbox, test profile). */
    /**
     * pave=WxH/block/block/...: the ground around the view centre, W by H tiles, cleared and laid full of those blocks in
     * bands (each band as tall as its block, the blocks taken in turn) - a dense base, for timing what is drawn per block.
     */
    void pave(String v){
        String[] parts = v.split("/");
        String[] wh = parts[0].split("x");
        int w = Integer.parseInt(wh[0]), h = Integer.parseInt(wh[1]);
        int cx = (int)(camX / Vars.tilesize), cy = (int)(camY / Vars.tilesize);
        int x0 = cx - w / 2, y0 = cy - h / 2;
        var team = Vars.player.team();
        Vars.state.rules.teams.get(team).cheat = true;
        for(int dx = 0; dx < w; dx++) for(int dy = 0; dy < h; dy++){
            var t = Vars.world.tile(x0 + dx, y0 + dy);
            if(t == null) continue;
            if(t.block() != Blocks.air) t.setAir();
            if(t.floor().isDeep()) t.setFloor(Blocks.darksand.asFloor());
        }
        int y = y0, k = 0, placed = 0;
        while(y < y0 + h){
            var block = Vars.content.block(parts[1 + k % (parts.length - 1)]);
            k++;
            if(block == null) continue;
            int s = block.size;
            if(y + s > y0 + h) break;
            for(int x = x0; x + s <= x0 + w; x += s){
                var t = Vars.world.tile(x + (s - 1) / 2, y + (s - 1) / 2);
                if(t != null){
                    t.setBlock(block, team);
                    placed++;
                }
            }
            y += s;
        }
        Log.info("[mstest] paved @x@ with @ blocks", w, h, placed);
    }

    void placeBlocks(){
        int w = 16, h = 7;
        for(int x = viewX; x + w <= viewX + viewW; x++){
            search:
            for(int y = viewY; y + h <= viewY + viewH; y++){
                for(int dx = 0; dx < w; dx++){
                    for(int dy = 0; dy < h; dy++){
                        var t = Vars.world.tile(x + dx, y + dy);
                        // boulders are scattered differently on every load: they are cleared below; map walls are not
                        if(t == null || t.block().isStatic() || t.build != null || t.floor().isLiquid) continue search;
                    }
                }
                for(int dx = 0; dx < w; dx++){
                    for(int dy = 0; dy < h; dy++){
                        var t = Vars.world.tile(x + dx, y + dy);
                        if(t.block() != Blocks.air) t.setAir();
                    }
                }
                var team = Vars.player.team();
                Vars.world.tile(x + 1, y + 3).setBlock(Blocks.copperWall, team);
                for(int i = 3; i <= 5; i++) Vars.world.tile(x + i, y + 5).setBlock(Blocks.copperWall, team);
                Vars.world.tile(x + 4, y + 2).setBlock(Blocks.titaniumWallLarge, team);
                Vars.world.tile(x + 9, y + 3).setBlock(Blocks.siliconSmelter, team);
                Vars.world.tile(x + 13, y + 2).setBlock(Blocks.duo, team);
                Vars.world.tile(x + 13, y + 5).setBlock(Blocks.thoriumWall, team);
                camX = (x + w / 2f) * Vars.tilesize;
                camY = (y + h / 2f) * Vars.tilesize;
                // one lamp in the gap between the 2x2 wall and the smelter, one right of the smelter
                lampPos = new float[]{(x + 7.1f) * Vars.tilesize, (y + 3.6f) * Vars.tilesize, (x + 12.2f) * Vars.tilesize, (y + 4f) * Vars.tilesize};
                unitPos = new float[]{(x + 7f) * Vars.tilesize, (y + 0.8f) * Vars.tilesize};
                // the middle of the 2x2 smelter
                hoverPos = new float[]{(x + 9.5f) * Vars.tilesize, (y + 3.5f) * Vars.tilesize};
                baseX = x;
                baseY = y;
                baseW = w;
                baseShore = false;
                line("  placed test blocks at tile " + x + "," + y + " (1x1 walls, 2x2 wall, 2x2 smelter, duo)");
                return;
            }
        }
        line("  no open land of " + w + "x" + h + " tiles in view, no blocks placed");
    }

    /** Puts buildings on the last row of land directly north of open water (for the reflection) and looks at that shore. */
    void placeShore(){
        int w = 11, land = 3, water = 4;
        for(int y = water; y + land < Vars.world.height(); y++){
            search:
            for(int x = 0; x + w <= Vars.world.width(); x++){
                for(int dx = 0; dx < w; dx++){
                    for(int dy = -water; dy < land; dy++){
                        var t = Vars.world.tile(x + dx, y + dy);
                        boolean wet = t.floor().isLiquid && t.floor().cacheLayer == CacheLayer.water;
                        // boulders are scattered differently on every load: they are cleared below; map walls are not
                        if(t.block().isStatic() || t.build != null || wet != (dy < 0)) continue search;
                    }
                }
                for(int dx = 0; dx < w; dx++){
                    for(int dy = -water; dy < land; dy++){
                        var t = Vars.world.tile(x + dx, y + dy);
                        if(t.block() != Blocks.air) t.setAir();
                    }
                }
                var team = Vars.player.team();
                Vars.world.tile(x + 1, y).setBlock(Blocks.copperWall, team);
                Vars.world.tile(x + 3, y).setBlock(Blocks.titaniumWallLarge, team);
                Vars.world.tile(x + 6, y).setBlock(Blocks.siliconSmelter, team);
                Vars.world.tile(x + 9, y).setBlock(Blocks.duo, team);
                camX = (x + w / 2f) * Vars.tilesize;
                camY = (y - 0.5f) * Vars.tilesize;
                lampPos = new float[]{(x + 5.6f) * Vars.tilesize, (y + 0.4f) * Vars.tilesize, (x + 8.6f) * Vars.tilesize, (y - 1.2f) * Vars.tilesize};
                unitPos = new float[]{(x + 2.5f) * Vars.tilesize, (y - 1.6f) * Vars.tilesize};
                beamPos = new float[]{(x - 2f) * Vars.tilesize, (y - 3.2f) * Vars.tilesize, (x + 13f) * Vars.tilesize, (y - 1.4f) * Vars.tilesize};
                baseX = x;
                baseY = y;
                baseW = w;
                baseShore = true;
                line("  placed shore blocks at tile " + x + "," + y + " (water to the south)");
                return;
            }
        }
        line("  no straight shore with water to the south found, no blocks placed");
    }

    /**
     * Flat things next to the test buildings (after blocks=true or shore=true): conveyor rows, sorters, and two power nodes
     * joined by a laser. None of them stands up from the ground, so none of them should show as a mirror image.
     */
    void placeBelt(){
        if(baseW == 0) return;
        var team = Vars.player.team();
        int x = baseX, y = baseY;
        if(baseShore){
            // row y is the last row of land; water is south of it
            for(int dx = 0; dx < baseW; dx++){
                put(x + dx, y + 2, dx % 4 == 3 ? Blocks.sorter : Blocks.conveyor, team);
                put(x + dx, y, Blocks.conveyor, team);
            }
            put(x + 2, y - 2, Blocks.powerNode, team);
            put(x + 8, y - 3, Blocks.powerNode, team);
            link(x + 2, y - 2, x + 8, y - 3);
        }else{
            for(int dx = 0; dx < baseW; dx++){
                put(x + dx, y + 6, Blocks.conveyor, team);
                put(x + dx, y + 4, dx % 4 == 3 ? Blocks.sorter : Blocks.conveyor, team);
            }
            // five tiles apart: inside the node's laser range, so the laser is really drawn
            put(x + 10, y, Blocks.powerNode, team);
            put(x + 15, y, Blocks.powerNode, team);
            link(x + 10, y, x + 15, y);
        }
        line("  placed conveyors, sorters and two linked power nodes");
    }

    /**
     * blockrow=a+b+c: those blocks in a row, two tiles between them, nine tiles above the test buildings (after
     * blocks=true) - any blocks side by side, to compare their shadows. The camera moves to the middle of the row.
     */
    void placeBlockRow(String names){
        if(baseW == 0 || baseShore) return;
        var team = Vars.player.team();
        int x = baseX, placed = 0;
        for(String name : names.split("[+]")){
            var block = Vars.content.block(name);
            if(block == null){
                line("  no such block: " + name);
                continue;
            }
            int size = block.size;
            for(int dx = -2; dx < size + 2; dx++){
                for(int dy = -3; dy < size + 3; dy++){
                    var t = Vars.world.tile(x + dx, baseY + 9 + dy);
                    if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
                }
            }
            // setBlock takes the tile the block is centred on
            var t = Vars.world.tile(x - block.sizeOffset, baseY + 9 - block.sizeOffset);
            if(t != null && t.build == null) t.setBlock(block, team, 0);
            x += size + 2;
            placed++;
        }
        camX = (baseX + (x - baseX - 2) / 2f - 0.5f) * Vars.tilesize;
        camY = (baseY + 10) * Vars.tilesize;
        line("  placed a row of " + placed + " blocks: " + names);
    }

    /**
     * sortrow=true: a row with one of each box a conveyor line runs through, a tile apart, eight tiles above the test
     * buildings (after blocks=true): conveyor, junction, sorter, inverted sorter, overflow gate, underflow gate, router,
     * distributor - to compare how long their shadows are. The camera moves there.
     */
    void placeSortRow(){
        if(baseW == 0 || baseShore) return;
        var team = Vars.player.team();
        mindustry.world.Block[] row = {Blocks.conveyor, Blocks.junction, Blocks.sorter, Blocks.invertedSorter, Blocks.overflowGate, Blocks.underflowGate, Blocks.router, Blocks.distributor};
        for(int dx = -1; dx < row.length * 2 + 2; dx++){
            for(int dy = -2; dy <= 2; dy++){
                var t = Vars.world.tile(baseX + dx, baseY + 9 + dy);
                if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
            }
        }
        for(int i = 0; i < row.length; i++) put(baseX + i * 2, baseY + 9, row[i], team);
        camX = (baseX + row.length - 0.5f) * Vars.tilesize;
        camY = (baseY + 9) * Vars.tilesize;
        line("  placed a row: conveyor, junction, sorter, inverted sorter, overflow gate, underflow gate, router, distributor");
    }

    /**
     * paint=a+b+c: repaints the view (and a margin around it) in vertical strips of those floors, left to right, and
     * clears walls, boulders and ores from it - any floor can be looked at on any map, several side by side.
     */
    void paintFloors(String names){
        String[] list = names.split("[+]");
        int margin = 12, x0 = viewX - margin, w = viewW + margin * 2;
        for(int x = x0; x < x0 + w; x++){
            int strip = Mathf.clamp((x - viewX) * list.length / Math.max(viewW, 1), 0, list.length - 1);
            var floor = Vars.content.block(list[strip]);
            if(floor == null || !floor.isFloor()){
                line("  not a floor: " + list[strip]);
                return;
            }
            for(int y = viewY - margin; y < viewY + viewH + margin; y++){
                var t = Vars.world.tile(x, y);
                if(t == null) continue;
                if(t.build == null && t.block() != Blocks.air) t.setAir();
                t.setFloor(floor.asFloor());
                t.setOverlay(Blocks.air);
            }
        }
        Vars.renderer.blocks.floor.reload();
        line("  painted the view in strips: " + names);
    }

    void placeShields(){
        if(baseW == 0) return;
        var team = Vars.player.team();
        Vars.state.rules.teams.get(team).cheat = true;
        int x = baseX + 4, y = baseY + 10;
        for(int dx = -12; dx < 14; dx++){
            for(int dy = -10; dy < 10; dy++){
                var t = Vars.world.tile(x + dx, y + dy);
                if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
            }
        }
        var t = Vars.world.tile(x, y);
        if(t != null) t.setBlock(Blocks.forceProjector, team, 0);
        shieldX = x * Vars.tilesize;
        shieldY = y * Vars.tilesize;
        shieldUnit = mindustry.content.UnitTypes.quasar.spawn(team, shieldX + 150f, shieldY);
        camX = shieldX + 75f;
        camY = shieldY;
        camSet = true;
        line("  force projector at tile " + x + "," + y + " and a quasar beside it");
    }

    void holdShields(){
        if(!shieldHold){
            if(shieldUnit != null && shieldUnit.isValid()){
                shieldUnit.set(shieldX + 150f, shieldY);
                shieldUnit.vel.setZero();
                shieldUnit.health = shieldUnit.maxHealth;
            }
            return;
        }
        if(shieldUnit != null && shieldUnit.isValid()){
            shieldUnit.set(shieldX + 150f, shieldY);
            shieldUnit.vel.setZero();
            shieldUnit.rotation = 90f;
            shieldUnit.shield = 400f * (1f - shieldHurt);
            shieldUnit.health = shieldUnit.maxHealth;
        }
        var b = Vars.world.buildWorld(shieldX, shieldY);
        if(b != null) b.health = b.maxHealth;
        if(b instanceof mindustry.world.blocks.defense.ForceProjector.ForceBuild force) force.buildup = ((mindustry.world.blocks.defense.ForceProjector)force.block).shieldHealth * shieldHurt;
        if(pelt > 0f && Time.time - lastPelt >= pelt){
            lastPelt = Time.time;
            var shot = mindustry.content.UnitTypes.dagger.weapons.first().bullet;
            float sy = shieldY + Mathf.range(40f);
            shot.create(null, mindustry.game.Team.crux, shieldX + 260f, sy, Angles.angle(shieldX + 260f, sy, shieldX, shieldY));
            if(shieldUnit != null && shieldUnit.isValid()){
                float uy = shieldY + Mathf.range(20f);
                shot.create(null, mindustry.game.Team.crux, shieldX + 260f, uy + 60f, Angles.angle(shieldX + 260f, uy + 60f, shieldX + 150f, shieldY));
            }
        }
    }

    /**
     * ore=NAME (after paint=): that ore in a band six tiles high across the middle of the view, over every strip - the
     * same ore on several floors, side by side.
     */
    void paintOre(String name){
        var ore = Vars.content.block(name);
        if(ore == null || !ore.isOverlay()){
            line("  not an ore: " + name);
            return;
        }
        int mid = viewY + viewH / 2;
        for(int x = viewX - 12; x < viewX + viewW + 12; x++){
            for(int y = mid - 3; y < mid + 3; y++){
                var t = Vars.world.tile(x, y);
                if(t != null) t.setOverlay(ore);
            }
        }
        Vars.renderer.blocks.floor.reload();
        line("  ore " + name + " across the middle of the view");
    }

    /**
     * Six silicon smelters side by side, touching, a few tiles north of the test buildings (after blocks=true): a wall
     * of blocks. No light and no shadow may get through between two blocks that touch.
     */
    void placeRow(){
        if(baseW == 0 || baseShore) return;
        var team = Vars.player.team();
        for(int i = 0; i < 6; i++){
            int tx = baseX + 2 + i * 2, ty = baseY + 9;
            for(int dx = 0; dx < 2; dx++){
                for(int dy = 0; dy < 2; dy++){
                    var t = Vars.world.tile(tx + dx, ty + dy);
                    if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
                }
            }
            var origin = Vars.world.tile(tx, ty);
            if(origin != null && origin.build == null) origin.setBlock(Blocks.siliconSmelter, team, 0);
        }
        line("  placed a row of six smelters");
    }

    /**
     * A short wall with a door in it, right of the second test lamp (after blocks=true): shut, it must stop light and
     * cast a wall's shadow; open, light must pass and the shadow shrink to almost nothing.
     */
    void placeDoor(){
        if(baseW == 0 || baseShore) return;
        var team = Vars.player.team();
        put(baseX + 14, baseY + 2, Blocks.copperWall, team);
        put(baseX + 14, baseY + 3, Blocks.door, team);
        put(baseX + 14, baseY + 4, Blocks.copperWall, team);
        put(baseX + 14, baseY + 5, Blocks.copperWall, team);
        line("  placed a wall with a door");
    }

    /**
     * A core with a container touching it on each of its four sides, a few tiles north of the test buildings (after
     * blocks=true), and a conveyor and a boulder in the shadow of it: what touches the core must not shut its light in.
     */
    void placeCluster(){
        if(baseW == 0 || baseShore) return;
        var team = Vars.player.team();
        int cx = baseX + 8, cy = baseY + 11;
        for(int dx = -5; dx <= 5; dx++){
            for(int dy = -5; dy <= 5; dy++){
                var t = Vars.world.tile(cx + dx, cy + dy);
                if(t != null && t.build == null && t.block() != Blocks.air) t.setAir();
            }
        }
        Vars.world.tile(cx, cy).setBlock(Blocks.coreShard, team, 0);
        Vars.world.tile(cx - 3, cy).setBlock(Blocks.container, team, 0);
        Vars.world.tile(cx + 2, cy).setBlock(Blocks.container, team, 0);
        Vars.world.tile(cx, cy + 2).setBlock(Blocks.container, team, 0);
        Vars.world.tile(cx, cy - 3).setBlock(Blocks.container, team, 0);
        for(int i = 0; i < 4; i++) put(cx - 5 + i, cy - 4, Blocks.conveyor, team);
        Vars.world.tile(cx - 4, cy - 2).setBlock(Blocks.boulder);
        line("  placed a core with four containers touching it");
    }

    /** A mechanical drill on copper ore in the lower left of the test buildings (after blocks=true): it mines, so its rotator turns. */
    void placeDrill(){
        if(baseW == 0 || baseShore) return;
        for(int dx = 0; dx < 2; dx++){
            for(int dy = 0; dy < 2; dy++){
                var t = Vars.world.tile(baseX + 1 + dx, baseY + dy);
                if(t != null) t.setOverlay(Blocks.oreCopper);
            }
        }
        put(baseX + 1, baseY, Blocks.mechanicalDrill, Vars.player.team());
        Vars.renderer.blocks.floor.reload();
        line("  placed a mechanical drill on copper ore");
    }

    /**
     * Four conveyors that are each fed from both sides and from nothing behind (the game's conveyor shape 4), pointing
     * right, up, left and down, in a row above the test buildings (after blocks=true). The camera moves to the row.
     */
    void placeJoins(){
        if(baseW == 0 || baseShore) return;
        var team = Vars.player.team();
        joinX = baseX - 1;
        joinY = baseY + 11;
        for(int dx = -3; dx <= 21; dx++){
            for(int dy = -3; dy <= 3; dy++){
                var t = Vars.world.tile(joinX + dx, joinY + dy);
                if(t != null && t.build == null && t.block() != Blocks.air && !t.block().isStatic()) t.setAir();
            }
        }
        int missing = 0;
        for(int i = 0; i < 4; i++){
            int cx = joinX + 6 * i, cy = joinY, left = (i + 1) % 4, right = (i + 3) % 4;
            int[][] parts = {
                {0, 0, i}, {arc.math.geom.Geometry.d4x(i), arc.math.geom.Geometry.d4y(i), i}, {arc.math.geom.Geometry.d4x(i) * 2, arc.math.geom.Geometry.d4y(i) * 2, i},
                {arc.math.geom.Geometry.d4x(left), arc.math.geom.Geometry.d4y(left), right}, {arc.math.geom.Geometry.d4x(left) * 2, arc.math.geom.Geometry.d4y(left) * 2, right},
                {arc.math.geom.Geometry.d4x(right), arc.math.geom.Geometry.d4y(right), left}, {arc.math.geom.Geometry.d4x(right) * 2, arc.math.geom.Geometry.d4y(right) * 2, left}
            };
            for(int[] p : parts){
                var t = Vars.world.tile(cx + p[0], cy + p[1]);
                if(t != null && t.build == null && !t.block().isStatic()) t.setBlock(Blocks.conveyor, team, p[2]);
                else missing++;
            }
        }
        camX = (joinX + 9.5f) * Vars.tilesize;
        camY = (joinY + 0.5f) * Vars.tilesize;
        lampPos = new float[]{(joinX + 7.5f) * Vars.tilesize, (joinY + 2f) * Vars.tilesize, (joinX + 14.5f) * Vars.tilesize, (joinY - 1.5f) * Vars.tilesize};
        StringBuilder shapes = new StringBuilder();
        for(int i = 0; i < 4; i++){
            if(Vars.world.build(joinX + 6 * i, joinY) instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild b){
                b.onProximityUpdate();
                shapes.append(" ").append(b.blendbits).append(b.blendsclx < 0 ? "x" : "").append(b.blendscly < 0 ? "y" : "");
            }
        }
        line("  placed four conveyor joins at tile " + joinX + "," + joinY + " (shapes:" + shapes + ", tiles not free: " + missing + ")");
    }

    /** wallshapes=a+b: walls of one kind touching each other in a few shapes, a band for each kind. */
    void placeWallShapes(String names){
        if(baseW == 0) return;
        var team = Vars.player.team();
        // the shapes, in steps of one wall: where each wall of a shape stands
        int[][][] shapes = {
            {{0, 0}},
            {{0, 0}, {1, 0}, {2, 0}, {3, 0}},
            {{0, 0}, {0, 1}, {0, 2}},
            {{0, 0}, {1, 0}, {2, 0}, {0, 1}, {0, 2}},
            {{0, 0}, {1, 0}, {0, 1}, {1, 1}},
            {{0, 2}, {1, 2}, {2, 2}, {1, 1}, {1, 0}},
        };
        int band = baseY + 10, placed = 0;
        boolean first = true;
        for(String name : names.split("[+]")){
            mindustry.world.Block block = Vars.content.block(name);
            if(block == null){
                line("  no block named " + name);
                continue;
            }
            int s = block.size, x = baseX - 4;
            // room
            for(int cx = x - 2; cx < x + 30 * s; cx++){
                for(int cy = band - 2; cy < band + 3 * s + 2; cy++){
                    var t = Vars.world.tile(cx, cy);
                    if(t != null && t.build == null && t.block() != Blocks.air && !t.block().isStatic()) t.setAir();
                }
            }
            if(s > 1){
                // first of all: a large wall under the seam of two others, half a wall along - these must not join
                int[][] off = {{x, band + s}, {x + s, band + s}, {x + s / 2, band}};
                for(int[] at : off){
                    var t = Vars.world.tile(at[0], at[1]);
                    if(t != null && t.build == null && !t.block().isStatic() && !t.floor().isLiquid){
                        t.setBlock(block, team, 0);
                        placed++;
                    }
                }
                x += 3 * s;
            }
            for(int[][] shape : shapes){
                int wide = 0;
                for(int[] at : shape){
                    var t = Vars.world.tile(x + at[0] * s, band + at[1] * s);
                    if(t != null && t.build == null && !t.block().isStatic() && !t.floor().isLiquid){
                        t.setBlock(block, team, 0);
                        placed++;
                    }
                    wide = Math.max(wide, at[0] + 1);
                }
                x += (wide + 1) * s + (s > 1 ? 0 : 1);
            }
            if(first){
                camX = (baseX - 4 + (x - (baseX - 4)) / 2f) * Vars.tilesize;
                camY = (band + 1.5f * s) * Vars.tilesize;
                first = false;
            }
            band += 3 * s + 3;
        }
        line("  placed " + placed + " walls in shapes (" + names + ")");
    }

    /** fieldof=a+b: those blocks over the whole view, taking turns, each on the next free square of its size. */
    void placeFieldOf(String names){
        var team = Vars.player.team();
        Seq<mindustry.world.Block> kinds = new Seq<>();
        int step = 1;
        for(String name : names.split("[+]")){
            mindustry.world.Block block = Vars.content.block(name);
            if(block == null){
                line("  no block named " + name);
                continue;
            }
            kinds.add(block);
            step = Math.max(step, block.size);
        }
        if(kinds.isEmpty()) return;
        int placed = 0;
        for(int x = viewX - 2; x < viewX + viewW + 2; x += step){
            for(int y = viewY - 2; y < viewY + viewH + 2; y += step){
                var t = Vars.world.tile(x, y);
                if(t == null) continue;
                mindustry.world.Block block = kinds.get(placed % kinds.size);
                boolean free = true;
                for(int dx = 0; dx < block.size && free; dx++){
                    for(int dy = 0; dy < block.size && free; dy++){
                        var o = Vars.world.tile(x + dx + block.sizeOffset, y + dy + block.sizeOffset);
                        free = o != null && o.build == null && !o.block().isStatic() && !o.floor().isLiquid;
                    }
                }
                if(!free) continue;
                t.setBlock(block, team, 0);
                placed++;
            }
        }
        line("  placed a field of " + placed + " blocks (" + names + ")");
    }

    /** Conveyors over the whole view: every row a belt, alternately running right and left, every sixth column running up through them. */
    void placeField(){
        var team = Vars.player.team();
        int placed = 0;
        for(int x = viewX - 2; x < viewX + viewW + 2; x++){
            for(int y = viewY - 2; y < viewY + viewH + 2; y++){
                var t = Vars.world.tile(x, y);
                if(t == null || t.build != null || t.block().isStatic() || t.floor().isLiquid) continue;
                if(t.block() != Blocks.air) t.setAir();
                var kind = y % 3 == 0 ? Blocks.titaniumConveyor : y % 3 == 1 ? Blocks.conveyor : Blocks.armoredConveyor;
                t.setBlock(x % 6 == 0 ? Blocks.conveyor : kind, team, x % 6 == 0 ? 1 : y % 2 == 0 ? 0 : 2);
                placed++;
            }
        }
        line("  placed a field of " + placed + " conveyors");
    }

    void fillBelts(){
        int filled = 0;
        for(int x = viewX - 30; x < viewX + viewW + 30; x++){
            for(int y = viewY - 30; y < viewY + viewH + 30; y++){
                if(Vars.world.build(x, y) instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild b && b.tile.x == x && b.tile.y == y && b.len == 0){
                    b.handleStack(mindustry.content.Items.copper, 2, null);
                    filled++;
                }
            }
        }
        line("  put items on " + filled + " conveyors");
    }

    /** A conveyor running east just south of the drill (after drill=true), loaded; the camera moves there. */
    void placeDrillBelt(){
        if(baseW == 0 || baseShore) return;
        for(int x = baseX - 1; x <= baseX + 5; x++){
            var t = Vars.world.tile(x, baseY - 1);
            if(t != null && t.build == null && t.block() != Blocks.air && !t.block().isStatic()) t.setAir();
            if(t != null && t.build == null && !t.block().isStatic()) t.setBlock(Blocks.conveyor, Vars.player.team(), 0);
        }
        holdSide = true;
        camX = (baseX + 2f) * Vars.tilesize;
        camY = (baseY + 0.25f) * Vars.tilesize;
        line("  placed a conveyor south of the drill");
    }

    /** Every frame: one item on each of those conveyors, at the side of the belt next to the drill - where an item lies just after the drill has put it there. */
    void holdItemsAtDrill(){
        for(int x = baseX; x <= baseX + 3; x++){
            if(Vars.world.build(x, baseY - 1) instanceof mindustry.world.blocks.distribution.Conveyor.ConveyorBuild b){
                if(b.len == 0) b.handleStack(mindustry.content.Items.copper, 1, null);
                if(b.len > 0){
                    b.len = 1;
                    b.xs[0] = 1f;
                    b.ys[0] = 0.5f;
                }
            }
        }
    }

    /** The ten wall materials side by side above the test buildings (after blocks=true): 1x1 in the lower row, 2x2 in the upper. */
    void placeWalls(){
        if(baseW == 0 || baseShore) return;
        String[] kinds = {"copper", "titanium", "plastanium", "thorium", "phase", "surge", "beryllium", "tungsten", "reinforced-surge", "carbide"};
        int x0 = baseX - 2, y0 = baseY + 10, missing = 0;
        for(int dx = -2; dx <= 22; dx++){
            for(int dy = -2; dy <= 6; dy++){
                var t = Vars.world.tile(x0 + dx, y0 + dy);
                if(t != null && t.build == null && t.block() != Blocks.air && !t.block().isStatic()) t.setAir();
            }
        }
        for(int i = 0; i < kinds.length; i++){
            var small = Vars.world.tile(x0 + 5 + i, y0);
            var large = Vars.world.tile(x0 + i * 2, y0 + 2);
            if(small != null && small.build == null && !small.block().isStatic()) small.setBlock(Vars.content.block(kinds[i] + "-wall"), Vars.player.team(), 0); else missing++;
            if(large != null && large.build == null && !large.block().isStatic()) large.setBlock(Vars.content.block(kinds[i] + "-wall-large"), Vars.player.team(), 0); else missing++;
        }
        camX = (x0 + 10f) * Vars.tilesize;
        camY = (y0 + 2f) * Vars.tilesize;
        lampPos = new float[]{(x0 + 3f) * Vars.tilesize, (y0 + 0.5f) * Vars.tilesize, (x0 + 17f) * Vars.tilesize, (y0 + 0.5f) * Vars.tilesize};
        line("  placed the ten walls and their large versions at tile " + x0 + "," + y0 + " (not placed: " + missing + ")");
    }

    /** Three mass drivers in a row above the test buildings (after blocks=true), four tiles apart; the camera moves there. */
    void placeDrivers(){
        if(baseW == 0 || baseShore) return;
        driverX = baseX + 2;
        driverY = baseY + 12;
        for(int dx = -4; dx <= 14; dx++){
            for(int dy = -4; dy <= 4; dy++){
                var t = Vars.world.tile(driverX + dx, driverY + dy);
                if(t != null && t.build == null && t.block() != Blocks.air && !t.block().isStatic()) t.setAir();
            }
        }
        int placed = 0;
        for(int i = 0; i < 3; i++){
            put(driverX + i * 5, driverY, Blocks.massDriver, Vars.player.team());
            if(Vars.world.build(driverX + i * 5, driverY) instanceof mindustry.world.blocks.distribution.MassDriver.MassDriverBuild) placed++;
        }
        camX = (driverX + 5.5f) * Vars.tilesize;
        camY = (driverY + 0.5f) * Vars.tilesize;
        lampPos = new float[]{(driverX + 2.5f) * Vars.tilesize, (driverY + 3f) * Vars.tilesize, (driverX + 8f) * Vars.tilesize, (driverY - 2.5f) * Vars.tilesize};
        StringBuilder all = new StringBuilder();
        for(var b : mindustry.gen.Groups.build) if(b instanceof mindustry.world.blocks.distribution.MassDriver.MassDriverBuild) all.append(" ").append(b.tileX()).append(",").append(b.tileY()).append("(").append(b.team).append(")");
        line("  mass drivers on the map:" + all);
        line("  placed " + placed + " of 3 mass drivers at tile " + driverX + "," + driverY);
    }

    /** Every frame: the heads of those mass drivers held at driverAim, driverAim + 115 and driverAim + 230 degrees. */
    void holdDrivers(){
        for(int i = 0; i < 3; i++){
            if(Vars.world.build(driverX + i * 5, driverY) instanceof mindustry.world.blocks.distribution.MassDriver.MassDriverBuild b){
                b.rotation = driverAim + i * 115f;
                b.reloadCounter = driverRecoil;   // 1 = right after a shot: the head is pushed back by the block's knockback
            }
        }
    }

    /** The glass rig's turret heads (glassrig), swung and fired by glassspin. */
    final Seq<mindustry.world.blocks.defense.turrets.Turret.TurretBuild> glassHeads = new Seq<>();
    /** The glass rig's neighbours, each held with its head pushed back over the head beside it (before every frame). */
    final Seq<mindustry.world.blocks.defense.turrets.Turret.TurretBuild> glassNeighbours = new Seq<>();
    float glassSpin;

    /**
     * glassrig=true (after blocks=true): liquid behind glass (Glass.java). Four lines, each from a liquid source - water,
     * slag, cryofluid, oil - through conduits (straight, a bend up, on) into a liquid router, container or tank, and on
     * into a wave or tsunami. Above each line one conduit stands full and capped (still).
     */
    void placeGlass(){
        if(baseW == 0) return;
        int gx = baseX - 6, gy = baseY + 10;
        for(int dx = -2; dx <= 30; dx++){
            for(int dy = -3; dy <= 22; dy++){
                var t = Vars.world.tile(gx + dx, gy + dy);
                if(t == null) continue;
                if(t.build != null || (t.block() != Blocks.air && !t.block().isStatic())) t.setAir();
                if(t.floor().isDeep() || t.block().isStatic()){
                    t.setFloor((mindustry.world.blocks.environment.Floor)Blocks.stone);
                    t.setAir();
                }
            }
        }
        mindustry.type.Liquid[] liquids = {Liquids.water, Liquids.slag, Liquids.cryofluid, Liquids.oil};
        Block[] pipes = {Blocks.conduit, Blocks.pulseConduit, Blocks.platedConduit, Blocks.conduit};
        Block[] tanks = {Blocks.liquidRouter, Blocks.liquidContainer, Blocks.liquidTank, Blocks.liquidRouter};
        Block[] heads = {Blocks.wave, Blocks.tsunami, Blocks.wave, Blocks.tsunami};
        glassHeads.clear();
        glassNeighbours.clear();
        for(int i = 0; i < 4; i++){
            int y = gy + i * 5;
            var src = Vars.world.tile(gx, y);
            src.setBlock(Blocks.liquidSource, Vars.player.team(), 0);
            if(src.build != null) src.build.configureAny(liquids[i]);
            // straight on, then up a tile (two bends) and on again
            for(int x = 1; x <= 5; x++) Vars.world.tile(gx + x, y).setBlock(pipes[i], Vars.player.team(), 0);
            Vars.world.tile(gx + 6, y).setBlock(pipes[i], Vars.player.team(), 1);
            for(int x = 6; x <= 8; x++) Vars.world.tile(gx + x, y + 1).setBlock(pipes[i], Vars.player.team(), 0);
            // the tank: its left edge on the next tile (a block of even size has its own tile left of its middle)
            int size = tanks[i].size, left = gx + 9, ty = y + 1;
            int tx = left + (size - 1) / 2;
            Vars.world.tile(tx, ty).setBlock(tanks[i], Vars.player.team(), 0);
            int after = left + size;
            for(int x = after; x <= after + 1; x++) Vars.world.tile(x, ty).setBlock(pipes[i], Vars.player.team(), 0);
            int hl = after + 2, hx = hl + (heads[i].size - 1) / 2;
            Vars.world.tile(hx, ty).setBlock(heads[i], Vars.player.team(), 0);
            if(Vars.world.build(hx, ty) instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild tb) glassHeads.add(tb);
            // a neighbour whose head reaches over the head's window (a foreshadow right beside it, aimed at it - its head
            // is larger than its block): the window is to lie under the neighbour the game draws over it, not over all
            int nx = hl + heads[i].size + 1;
            Vars.world.tile(nx, ty).setBlock(Blocks.foreshadow, Vars.player.team(), 0);
            if(Vars.world.build(nx, ty) instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild nb) glassNeighbours.add(nb);
            // a still conduit, capped, below the line: full but going nowhere
            Vars.world.tile(gx + 2, y - 2).setBlock(pipes[i], Vars.player.team(), 0);
            var still = Vars.world.build(gx + 2, y - 2);
            if(still != null) still.liquids.add(liquids[i], still.block.liquidCapacity);
        }
        // a line of liquid bridges (the reinforced bridge conduit: windows with their arrows left out): right, right,
        // then up, up - water, from a source
        int by = gy + 20;
        var bs = Vars.world.tile(gx, by);
        bs.setBlock(Blocks.liquidSource, Vars.player.team(), 0);
        if(bs.build != null) bs.build.configureAny(Liquids.water);
        Vars.world.tile(gx + 1, by).setBlock(Blocks.reinforcedBridgeConduit, Vars.player.team(), 0);
        Vars.world.tile(gx + 4, by).setBlock(Blocks.reinforcedBridgeConduit, Vars.player.team(), 0);
        Vars.world.tile(gx + 5, by).setBlock(Blocks.reinforcedBridgeConduit, Vars.player.team(), 1);
        Vars.world.tile(gx + 5, by - 3).setBlock(Blocks.reinforcedBridgeConduit, Vars.player.team(), 3);
        Vars.world.tile(gx + 7, by + 2).setBlock(Blocks.reinforcedBridgeConduit, Vars.player.team(), 2);
        // (each filled at once: the ones facing down and left are not fed by the line)
        for(int[] p : new int[][]{{1, 0}, {4, 0}, {5, 0}, {5, -3}, {7, 2}}){
            var bb = Vars.world.build(gx + p[0], by + p[1]);
            if(bb != null && bb.liquids != null) bb.liquids.add(Liquids.water, bb.block.liquidCapacity * 0.8f);
        }
        camX = (gx + 13f) * Vars.tilesize;
        camY = (gy + 8f) * Vars.tilesize;
        camSet = true;
        line("  glass rig at tile " + gx + "," + gy + ", " + glassHeads.size + " turret head(s)");
    }

    /** One of each kind of block with a turning head, in a row above the test buildings (after blocks=true); the camera moves there. */
    void placeTurrets(String which){
        if(baseW == 0 || baseShore) return;
        mindustry.world.Block[] kinds = {Blocks.duo, Blocks.hail, Blocks.lancer, Blocks.ripple, Blocks.repairPoint, Blocks.parallax, Blocks.segment, Blocks.buildTower};
        turretStep = 4;
        turretTurn = 50f;
        if(!which.equals("true")){
            // turrets=a+b: those blocks instead, six tiles apart (room for the large ones), all aiming the same way
            String[] names = which.split("[+]");
            kinds = new mindustry.world.Block[names.length];
            for(int i = 0; i < names.length; i++) kinds[i] = Vars.content.block(names[i]);
            turretStep = 6;
            turretTurn = 0f;
        }
        turretX = baseX - 6;
        turretY = baseY + 12;
        turretCount = kinds.length;
        for(int dx = -3; dx <= kinds.length * turretStep + 2; dx++){
            for(int dy = -4; dy <= 4; dy++){
                var t = Vars.world.tile(turretX + dx, turretY + dy);
                if(t != null && t.build == null && t.block() != Blocks.air && !t.block().isStatic()) t.setAir();
            }
        }
        StringBuilder placed = new StringBuilder();
        for(int i = 0; i < kinds.length; i++){
            put(turretX + i * turretStep, turretY, kinds[i], Vars.player.team());
            var b = Vars.world.build(turretX + i * turretStep, turretY);
            placed.append(" ").append(kinds[i].name).append(b != null && b.block == kinds[i] ? "" : "(NOT placed)");
        }
        camX = (turretX + (kinds.length - 1) * turretStep / 2f + 0.5f) * Vars.tilesize;
        camY = (turretY + 0.5f) * Vars.tilesize;
        lampPos = new float[]{(turretX + 6f) * Vars.tilesize, (turretY + 3f) * Vars.tilesize, (turretX + 20f) * Vars.tilesize, (turretY - 2.5f) * Vars.tilesize};
        line("  placed at tile " + turretX + "," + turretY + ":" + placed);
    }

    /** Every frame: the heads of those blocks held at driverAim + 50 degrees per block, the turrets pushed back as right after a shot (recoil=1). */
    void holdTurrets(){
        for(int i = 0; i < turretCount; i++){
            var b = Vars.world.build(turretX + i * turretStep, turretY);
            float aim = driverAim + i * turretTurn;
            if(b instanceof mindustry.world.blocks.defense.turrets.BaseTurret.BaseTurretBuild t) t.rotation = aim;
            if(b instanceof mindustry.world.blocks.units.RepairTurret.RepairPointBuild t) t.rotation = aim;
            if(b instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild t){
                t.curRecoil = driverRecoil;
                if(!Float.isNaN(turretWarm)) t.shootWarmup = turretWarm;
                // a turret with barrels that recoil one by one (the duo): only the first is pushed back, so the two can be told apart
                if(t.curRecoils != null) for(int r = 0; r < t.curRecoils.length; r++) t.curRecoils[r] = r == 0 ? driverRecoil : 0f;
                // Turret.updateTile works this out too, but only while the game is running the building
                mindustry.world.blocks.defense.turrets.Turret block = (mindustry.world.blocks.defense.turrets.Turret)t.block;
                t.recoilOffset.trns(aim, -arc.math.Mathf.pow(driverRecoil, block.recoilPow) * block.recoil);
            }
        }
    }

    void put(int x, int y, mindustry.world.Block block, Team team){
        var t = Vars.world.tile(x, y);
        if(t != null && t.build == null && !t.block().isStatic()) t.setBlock(block, team, 0);
    }

    void link(int x1, int y1, int x2, int y2){
        var a = Vars.world.build(x1, y1);
        var b = Vars.world.tile(x2, y2);
        if(a != null && b != null && b.build != null) a.configureAny(b.pos());
    }

    /** A static field of one of the shader mod's classes (the test kit is built without them), as text. */
    static String staticField(String cls, String name){
        try{
            var f = Class.forName(cls, true, Vars.mods.mainLoader()).getDeclaredField(name);
            f.setAccessible(true);
            return String.valueOf(f.get(null));
        }catch(Throwable t){
            return "? (" + t + ")";
        }
    }

    /** A real lamp: the Illuminator block where the first test lamp would be, wired to a sandbox power source. */
    void placeIlluminator(){
        if(lampPos == null) return;
        int tx = (int)(lampPos[0] / Vars.tilesize), ty = (int)(lampPos[1] / Vars.tilesize);
        var team = Vars.player.team();
        Vars.world.tile(tx, ty).setBlock(Blocks.illuminator, team);
        Vars.world.tile(tx, ty + 2).setBlock(Blocks.powerSource, team);
        var source = Vars.world.build(tx, ty + 2);
        if(source != null) source.configureAny(Vars.world.tile(tx, ty).pos());
        // a row of conveyors right under the lamp: low blocks, the light must pass over them
        for(int dx = -2; dx <= 2; dx++){
            var t = Vars.world.tile(tx + dx, ty - 1);
            if(t != null && t.block() == Blocks.air) t.setBlock(Blocks.conveyor, team, 0);
        }
        line("  placed an illuminator at tile " + tx + "," + ty + " with a power source above it");
    }

    /** Test lamps: plain Drawf.light calls, the same call blocks and bullets use, with a dot to show where the lamp is. */
    void drawLamps(){
        // many=N: N weak lights of equal strength scattered over the view, reported before the buildings report theirs
        // (a busy base: power lasers, small lamps). The strong lights must still win a place among the lights that are drawn.
        // basemany=N: a light on the middle of each of up to N buildings in view, as a big lit base reports them (radius 8 tiles)
        if(baseMany > 0){
            int lit = 0;
            float hw = Core.camera.width / 2f, hh = Core.camera.height / 2f;
            // (tile by tile: walls and the like are not in Groups.build)
            int tx0 = (int)((Core.camera.position.x - hw) / 8f), tx1 = (int)((Core.camera.position.x + hw) / 8f), ty0 = (int)((Core.camera.position.y - hh) / 8f), ty1 = (int)((Core.camera.position.y + hh) / 8f);
            for(int ty = ty0; ty <= ty1 && lit < baseMany; ty++) for(int tx = tx0; tx <= tx1 && lit < baseMany; tx++){
                var b = Vars.world.build(tx, ty);
                if(b == null || b.tile.x != tx || b.tile.y != ty) continue;
                Drawf.light(b.x, b.y, 65f, Color.valueOf("ffd37f"), 0.5f);
                lit++;
            }
        }
        // edgeshots=N: 0 to N lights of shots just past the right edge of the view, another number every 12 frames: counted
        // among the lights in view but lighting nothing in it - with freeze=true whatever changes on screen is a false blink
        for(int i = 0, now = edgeShots == 0 ? 0 : (int)(Core.graphics.getFrameId() / 12 * 5 % (edgeShots + 1)); i < now; i++){
            Drawf.light(Core.camera.position.x + Core.camera.width / 2f + 70f, Core.camera.position.y + (i - now / 2f) * 20f + 3f, 20f, Color.valueOf("ffe08a"), 0.3f);
        }
        for(int i = 0; i < many; i++){
            float fx = Mathf.randomSeed(i * 2 + 1, -1f, 1f) * Core.camera.width * manySpread, fy = Mathf.randomSeed(i * 2 + 2, -1f, 1f) * Core.camera.height * manySpread;
            Drawf.light(camX + fx, camY + fy, 14f, Color.valueOf("ffd37f"), 0.5f);
        }
        if(burn > 0 && !Vars.state.isPaused() && Time.time - lastBurn >= 30f){
            lastBurn = Time.time;
            int cx = (int)(camX / Vars.tilesize), cy = (int)(camY / Vars.tilesize);
            for(int i = 0; i < burn; i++){
                int dx = (i % 5) - 2 + (i / 5) * 3 - 3, dy = (i / 5) - 1;
                mindustry.entities.Fires.create(Vars.world.tile(cx + dx, cy + dy));
            }
        }
        if(bolts > 0 && !Vars.state.isPaused() && Time.time - lastBolt >= boltEvery){
            // bolts=N@TICKS: N lightning bolts every TICKS ticks from left of the middle of the view, to the right (as an arc turret)
            lastBolt = Time.time;
            for(int i = 0; i < bolts; i++) mindustry.entities.Lightning.create(Vars.player.team(), mindustry.graphics.Pal.lancerLaser, 0f, camX - 60f, camY - 10f + i * 14f, Mathf.range(15f), 22);
        }
        if(laser){
            // laser=true: the continuous laser of the vela (green, with the orange light the game gives such lasers), held in place from left of the middle of the view
            if(laserShot == null || !laserShot.isAdded()){
                laserShot = UnitTypes.vela.weapons.first().bullet.create(Vars.player.unit(), Vars.player.team(), camX - 70f, camY - 30f, 25f);
            }
            if(laserShot != null && laserShot.time > 40f) laserShot.time = 40f;
        }
        if(fire != -1){
            // fire=N: every liquid turret is given its ammo liquid N (kept full) and fires on its own, by logic, at a
            // point the way its head was set (aim=) - a real continuous burst, as in a game
            Vars.state.rules.teams.get(Vars.player.team()).cheat = true;
            for(var b : mindustry.gen.Groups.build){
                if(!(b instanceof mindustry.world.blocks.defense.turrets.ContinuousLiquidTurret.ContinuousLiquidTurretBuild t) || !(b.block instanceof mindustry.world.blocks.defense.turrets.ContinuousLiquidTurret lt) || lt.ammoTypes.size == 0) continue;
                var keys = lt.ammoTypes.keys().toSeq();
                var liquid = fire == -2 ? t.liquids.current() : keys.get(Math.min(fire, keys.size - 1));
                if(fire != -2 && t.liquids.current() != liquid) t.liquids.clear();
                if(liquid != null) t.liquids.add(liquid, lt.liquidCapacity - t.liquids.get(liquid));
                if(Float.isNaN(fireAim)) fireAim = t.rotation;
                // (a save made while the player sat in the turret: the player is taken out, or it fires only when the player does)
                if(t.isControlled() && Vars.player.unit() == t.unit){
                    Vars.player.clearUnit();
                    line("  fire: the player was in " + b.block.name + " - taken out");
                }
                t.logicControlTime = 999f;
                t.logicShooting = true;
                // (flamespin=S: the aim swings to and fro, as a player's mouse moves it)
                float aimNow = fireAim + (flameSpin != 0f ? 25f * Mathf.sin(Time.time * 0.06f * flameSpin) : 0f);
                t.targetPos.set(t.x + Angles.trnsx(aimNow, lt.range * 0.8f), t.y + Angles.trnsy(aimNow, lt.range * 0.8f));
                if(!fireReported && Time.time > fireFrom + 60f){
                    fireReported = true;
                    line("  fire: " + b.block.name + " team " + t.team + " (player " + Vars.player.team() + ") liquid " + (liquid == null ? "none" : liquid.name) + " " + t.liquids.get(liquid)
                        + " ammo " + t.hasAmmo() + " shooting " + t.isShooting() + " efficiency " + t.efficiency + " enabled " + t.enabled + " rotation " + t.rotation + " bullets " + t.bullets.size + " paused " + Vars.state.isPaused());
                }
            }
        }
        if(flame){
            if(flameShot == null || !flameShot.isAdded()){
                for(var b : mindustry.gen.Groups.build){
                    if(b instanceof mindustry.world.blocks.defense.turrets.ContinuousLiquidTurret.ContinuousLiquidTurretBuild t && b.block instanceof mindustry.world.blocks.defense.turrets.ContinuousLiquidTurret lt && lt.ammoTypes.size > 0){
                        var types = lt.ammoTypes.values().toSeq();
                        var type = types.get(Math.min(flameAmmo, types.size - 1));
                        flameShot = type.create(t, t.team, t.x + Angles.trnsx(t.rotation, lt.shootY), t.y + Angles.trnsy(t.rotation, lt.shootY), t.rotation);
                        break;
                    }
                }
            }
            if(flameShot != null && flameShot.time > 30f) flameShot.time = 30f;
            // flamespin=S: the turret and its flame swing to and fro (S times the usual pace)
            if(flameShot != null && flameSpin != 0f && flameShot.owner instanceof mindustry.world.blocks.defense.turrets.Turret.TurretBuild ft){
                float rot = 225f + 35f * Mathf.sin(Time.time * 0.05f * flameSpin);
                ft.rotation = rot;
                flameShot.rotation(rot);
                flameShot.set(ft.x + Angles.trnsx(rot, ((mindustry.world.blocks.defense.turrets.Turret)ft.block).shootY), ft.y + Angles.trnsy(rot, ((mindustry.world.blocks.defense.turrets.Turret)ft.block).shootY));
            }
        }
        if(heldShot >= 0f && crowd.size > 0 && lampPos != null && crowd.first().type.weapons.size > 0){
            // heldshot=F: what a shot of that unit lights on its way, next to the test buildings and away from the unit's own glow
            if(shotHeld == null || !shotHeld.isAdded()){
                shotHeld = crowd.first().type.weapons.first().bullet.create(crowd.first(), crowd.first().team, lampPos[0], lampPos[1], 0f);
                // counted as fired by that unit itself (LightTap.firedAt tells by where a shot started), though it is held far from it
                if(shotHeld != null){
                    shotHeld.originX = crowd.first().x;
                    shotHeld.originY = crowd.first().y;
                }
            }
            if(shotHeld != null){
                shotHeld.set(lampPos[0] + heldDx, lampPos[1] + heldDy);
                shotHeld.time = Math.min(heldShot, 0.98f) * shotHeld.lifetime;
            }
        }
        if(beam && beamPos != null){
            // a still, glowing, see-through beam over the water (additive, in the bloom layers), like a laser shot frozen in place
            Draw.z(Layer.effect);
            Draw.blend(Blending.additive);
            Draw.color(Color.valueOf("ff9c40"));
            Lines.stroke(14f);
            Lines.line(beamPos[0], beamPos[1], beamPos[2], beamPos[3]);
            Draw.color(Color.white);
            Lines.stroke(6f);
            Lines.line(beamPos[0], beamPos[1], beamPos[2], beamPos[3]);
            Draw.blend();
            Draw.reset();
        }
        if(flash && lastUnit != null && lastUnit.isValid()){
            // a still muzzle flash next to the unit: additive, in the bloom layers, like a unit firing over water
            float fx0 = lastUnit.x + 9f, fy0 = lastUnit.y;
            Draw.z(Layer.effect);
            Draw.blend(Blending.additive);
            Draw.color(Color.valueOf("ffb040"));
            Fill.circle(fx0, fy0, 6f);
            Lines.stroke(5f);
            Lines.line(fx0, fy0, fx0 + 16f, fy0 + 3f);
            Draw.color(Color.white);
            Fill.circle(fx0, fy0, 3.5f);
            Draw.blend();
            Draw.reset();
        }
        if(!lamp || lampPos == null) return;
        Color[] colors = {Color.valueOf("ffb060"), Color.valueOf("70c8ff")};
        for(int i = 0; i < lampPos.length / 2; i++){
            float x = lampPos[i * 2], y = lampPos[i * 2 + 1];
            Drawf.light(x, y, 80f, colors[i % 2], 0.6f);
            Draw.z(Layer.effect);
            Draw.color(colors[i % 2]);
            Fill.circle(x, y, 1.6f);
            Draw.reset();
        }
    }

    boolean audioAtShot;

    void audioLog(){
        try{
            var vol = Class.forName("arc.audio.Soloud").getDeclaredMethod("idGetVolume", int.class);
            var valid = Class.forName("arc.audio.Soloud").getDeclaredMethod("idValid", int.class);
            var voices = Class.forName("arc.audio.Soloud").getDeclaredMethod("activeVoiceCount");
            vol.setAccessible(true);
            valid.setAccessible(true);
            voices.setAccessible(true);
            int s = Core.audio.soundBus.id, m = Core.audio.musicBus.id;
            line("  audio: sound bus " + s + " valid " + valid.invoke(null, s) + " volume " + vol.invoke(null, s)
                + ", music bus " + m + " valid " + valid.invoke(null, m) + " volume " + vol.invoke(null, m)
                + ", voices " + voices.invoke(null) + ", sfxVolume " + Core.audio.sfxVolume);
        }catch(Throwable t){ line("  audio: " + t); }
    }

    void capture(String name){
        if(audioAtShot){
            audioLog();
            audioAtShot = false;
        }
        if(layersShot){
            line(layerTimer.report());
            layersShot = false;
        }
        int w = Core.graphics.getWidth(), h = Core.graphics.getHeight();
        byte[] px = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
        long r = 0, g = 0, b = 0;
        for(int i = 0; i < px.length; i += 4){
            r += px[i] & 0xff;
            g += px[i + 1] & 0xff;
            b += px[i + 2] & 0xff;
            px[i + 3] = (byte)255;
        }
        Pixmap pixmap = new Pixmap(w, h);
        Buffers.copy(px, 0, pixmap.pixels, px.length);
        Fi file = new Fi(outDir).child(name + ".png");
        PixmapIO.writePng(file, pixmap);
        pixmap.dispose();
        long n = (long)w * h;
        shaderFacts("  at capture");
        line("  saved " + file.name() + " " + w + "x" + h + ", mean RGB " + r / n + "," + g / n + "," + b / n + ", bloom " + (Vars.renderer.bloom != null));
    }

    /** What the swapped shaders really are right now: the measured side of experiments 1, 2 and 4. */
    void shaderFacts(String when){
        String marker = "EXP1_MARKER";
        Fi treeFile = Vars.tree.get("shaders/water.frag");
        var layer = CacheLayer.water instanceof ShaderLayer s ? s : null;
        line(when + ": Shaders.water=" + Shaders.water.getClass().getName()
            + ", compiled source has " + marker + "=" + Shaders.water.getFragmentShaderSource().contains(marker)
            + ", tree shaders/water.frag has " + marker + "=" + treeFile.readString().contains(marker) + " (" + treeFile.getClass().getSimpleName() + ")"
            + ", CacheLayer.water.shader same object=" + (layer != null && layer.shader == Shaders.water)
            + ", Shaders.darkness=" + Shaders.darkness.getClass().getName()
            + ", Renderer.lights=" + Vars.renderer.lights.getClass().getName()
            + ", map lighting rule=" + Vars.state.rules.lighting
            + ", scene: " + System.getProperty("mshaders.status", "-"));
    }

    /**
     * Experiment 7 check: saves each named atlas sprite 8x enlarged and reports where its light and dark pixels sit.
     * For every opaque pixel in the outer ring (up to 5 px from the sprite edge, the outermost pixel excluded) the brightness
     * is averaged per compass direction seen from the sprite centre. Light from the upper right means NE is the brightest
     * and SW the darkest.
     */
    void dumpSprites(String names){
        String[] dirs = {"E", "NE", "N", "NW", "W", "SW", "S", "SE"};
        for(String name : names.split("[+]")){
            try{
                var region = Core.atlas.find(name);
                if(!region.found()){
                    line("  sprite " + name + ": not in atlas");
                    continue;
                }
                Pixmap p = Core.atlas.getPixmap(region).crop();
                int w = p.width, h = p.height;
                double[] sum = new double[8];
                int[] count = new int[8];
                ObjectIntMap<Integer> palette = new ObjectIntMap<>();
                for(int x = 0; x < w; x++){
                    for(int y = 0; y < h; y++){
                        int c = p.get(x, y);
                        if((c & 0xff) < 250) continue;
                        palette.increment(c, 0, 1);
                        int edge = Math.min(Math.min(x, w - 1 - x), Math.min(y, h - 1 - y));
                        if(edge < 1 || edge > 5) continue;
                        float lum = (0.299f * ((c >>> 24) & 0xff) + 0.587f * ((c >>> 16) & 0xff) + 0.114f * ((c >>> 8) & 0xff)) / 255f;
                        // pixmap rows grow downwards, so flip y to get compass directions
                        float angle = Mathf.angle(x + 0.5f - w / 2f, -(y + 0.5f - h / 2f));
                        int d = (int)((angle + 22.5f) / 45f) % 8;
                        sum[d] += lum;
                        count[d]++;
                    }
                }
                StringBuilder sb = new StringBuilder("  sprite " + name + " " + w + "x" + h + " ring brightness:");
                for(int d = 0; d < 8; d++) sb.append(' ').append(dirs[d]).append('=').append(count[d] == 0 ? "-" : Strings.fixed((float)(sum[d] / count[d]), 2));
                java.util.List<Integer> top = new java.util.ArrayList<>();
                for(var e : palette.entries()) top.add(e.key);
                top.sort((a, b) -> palette.get(b, 0) - palette.get(a, 0));
                sb.append("; ").append(top.size()).append(" colours, most used:");
                for(int i = 0; i < Math.min(6, top.size()); i++){
                    int c = top.get(i);
                    sb.append(' ').append(String.format("#%06x", c >>> 8)).append('x').append(palette.get(c, 0));
                }
                // transparency from the centre to the right edge, in tenths of the radius (for the soft light sprites)
                sb.append("; alpha centre to edge:");
                for(int i = 0; i <= 10; i++) sb.append(" ").append(Strings.fixed((p.get(Math.min(w / 2 + (w / 2 - 1) * i / 10, w - 1), h / 2) & 0xff) / 255f, 2));
                line(sb.toString());

                // the sprite itself, pixel for pixel (input for tools\HeightGen.java)
                PixmapIO.writePng(new Fi(outDir).child("sprite-" + name + "-1x.png"), p);

                int k = 8;
                Pixmap big = new Pixmap(w * k, h * k);
                for(int x = 0; x < w * k; x++){
                    for(int y = 0; y < h * k; y++){
                        big.set(x, y, p.get(x / k, y / k));
                    }
                }
                PixmapIO.writePng(new Fi(outDir).child("sprite-" + name + ".png"), big);
                big.dispose();
                p.dispose();
            }catch(Throwable t){
                line("  sprite " + name + ": " + t);
            }
        }
    }

    /**
     * turretlist=true: every block of the game that is drawn as a base with a head turning on it, and the sprites the game
     * puts it together from, with their sizes: the ones that carry the picture (base, body, parts) and the ones that are
     * only effects laid over it (heat, liquid, top). A list of what there is to draw for each of them.
     */
    void listTurrets(){
        for(mindustry.world.Block block : Vars.content.blocks()){
            if(block.minfo.mod != null) continue;
            if(block instanceof mindustry.world.blocks.defense.turrets.Turret turret && turret.drawer instanceof mindustry.world.draw.DrawTurret drawer){
                line("turret " + block.name + " size=" + block.size + " base=" + reg(drawer.base) + " body=" + reg(block.region) + " outline=" + reg(drawer.outline)
                    + " preview=" + reg(drawer.preview) + " | effects: heat=" + reg(drawer.heat) + " liquid=" + reg(drawer.liquid) + " top=" + reg(drawer.top));
                listParts(drawer.parts, 1);
            }else if(block instanceof mindustry.world.blocks.distribution.MassDriver b){
                line("head " + block.name + " size=" + block.size + " base=" + reg(b.baseRegion) + " body=" + reg(block.region));
            }else if(block instanceof mindustry.world.blocks.units.RepairTurret b){
                line("head " + block.name + " size=" + block.size + " base=" + reg(b.baseRegion) + " body=" + reg(block.region));
            }else if(block instanceof mindustry.world.blocks.defense.BuildTurret b){
                line("head " + block.name + " size=" + block.size + " base=" + reg(b.baseRegion) + " body=" + reg(block.region) + " | effects: glow=" + reg(b.glowRegion));
            }else if(block instanceof mindustry.world.blocks.defense.turrets.TractorBeamTurret b){
                line("head " + block.name + " size=" + block.size + " base=" + reg(b.baseRegion) + " body=" + reg(block.region));
            }else if(block instanceof mindustry.world.blocks.defense.turrets.PointDefenseTurret b){
                line("head " + block.name + " size=" + block.size + " base=" + reg(b.baseRegion) + " body=" + reg(block.region));
            }
        }
    }

    void listParts(Seq<mindustry.entities.part.DrawPart> parts, int depth){
        for(mindustry.entities.part.DrawPart drawn : parts){
            String pad = "  ".repeat(depth);
            if(!(drawn instanceof mindustry.entities.part.RegionPart part)){
                line(pad + "effect-part " + drawn.getClass().getSimpleName());
                continue;
            }
            StringBuilder sb = new StringBuilder(pad + (part.drawRegion ? "part" : "heat-only-part"));
            for(TextureRegion r : part.regions) sb.append(' ').append(reg(r));
            if(part.under) sb.append(" under");
            if(part.mirror) sb.append(" mirror");
            if(part.outline) sb.append(" outline");
            if(part.blending != Blending.normal) sb.append(" blended");
            if(part.color != null || part.mixColor != null) sb.append(" coloured");
            if(part.layer > 0 || part.layerOffset != 0f) sb.append(" layer=").append(part.layer).append('+').append(part.layerOffset);
            sb.append(" move=").append(part.moveX).append(',').append(part.moveY).append(" rot=").append(part.moveRot).append(" moves=").append(part.moves.size);
            if(part.growX != 0f || part.growY != 0f || part.xScl != 1f || part.yScl != 1f) sb.append(" scaled");
            sb.append(" | heat=").append(reg(part.heat));
            line(sb.toString());
            listParts(part.children, depth + 1);
        }
    }

    static String reg(TextureRegion r){
        return r instanceof TextureAtlas.AtlasRegion a && r.found() && a.name != null ? a.name + "(" + r.width + "x" + r.height + ")" : "-";
    }

    /**
     * unitkit=a+b: what there is to draw for those units. For each: the sprites the game puts it together from and
     * where; each sprite saved pixel for pixel, and its shape filled with the colour of a flat face (128, 128, 255) as
     * something to start a normal map from.
     */
    void unitKit(String names){
        ObjectSet<String> saved = new ObjectSet<>();
        for(String name : names.split("[+]")){
            var type = Vars.content.unit(name);
            if(type == null){
                line("  no such unit: " + name);
                continue;
            }
            var sample = type.constructor.get();
            String kind = sample instanceof mindustry.gen.Mechc ? "walks on two legs" : sample instanceof mindustry.gen.Legsc ? "walks on many legs"
                : sample instanceof mindustry.gen.Tankc ? "tank" : type.flying ? "flies" : type.naval ? "ship" : "other";
            line("unit " + type.name + " (" + kind + ", hit size " + type.hitSize + ")");
            line("  body " + reg(type.region) + "  cell " + reg(type.cellRegion) + "  outline " + reg(type.outlineRegion));
            if(sample instanceof mindustry.gen.Mechc) line("  leg " + reg(type.legRegion) + "  hip " + reg(type.baseRegion));
            if(sample instanceof mindustry.gen.Tankc) line("  treads " + reg(type.treadRegion));
            if(sample instanceof mindustry.gen.Legsc) line("  leg " + reg(type.legRegion) + "  leg-base " + reg(type.legBaseRegion) + "  foot " + reg(type.footRegion) + "  joint " + reg(type.jointRegion) + "  joint-base " + reg(type.baseJointRegion) + "  base " + reg(type.baseRegion));
            Seq<String> sprites = Seq.with(type.name);
            if(sample instanceof mindustry.gen.Mechc) sprites.add(type.name + "-leg", type.name + "-base");
            if(sample instanceof mindustry.gen.Tankc) sprites.add(type.name + "-treads");
            if(sample instanceof mindustry.gen.Legsc){
                // (only those the game has: a leg without its own lower part, a unit without knees)
                for(String part : new String[]{"-leg", "-leg-base", "-foot", "-joint", "-joint-base", "-base"}){
                    if(Core.atlas.has(type.name + part)) sprites.add(type.name + part);
                }
            }
            for(var weapon : type.weapons){
                line("  weapon " + reg(weapon.region) + " at " + weapon.x + "," + weapon.y + (weapon.flipSprite ? " (flipped)" : "") + (weapon.rotate ? " turns" : "")
                    + (weapon.layerOffset != 0f ? " layer " + weapon.layerOffset : "") + (weapon.parts.size > 0 ? " parts " + weapon.parts.size : ""));
                if(weapon.region.found() && !sprites.contains(weapon.name)) sprites.add(weapon.name);
            }
            for(String sprite : sprites){
                if(!saved.add(sprite)) continue;
                try{
                    var region = Core.atlas.find(sprite);
                    if(!region.found()){
                        line("  sprite " + sprite + ": not in atlas");
                        continue;
                    }
                    Pixmap p = Core.atlas.getPixmap(region).crop();
                    PixmapIO.writePng(new Fi(outDir).child(sprite + ".png"), p);
                    Pixmap flat = new Pixmap(p.width, p.height);
                    for(int x = 0; x < p.width; x++){
                        for(int y = 0; y < p.height; y++){
                            if((p.get(x, y) & 0xff) >= 128) flat.set(x, y, 0x8080ffff);
                        }
                    }
                    PixmapIO.writePng(new Fi(outDir).child(sprite + "-flat.png"), flat);
                    flat.dispose();
                    p.dispose();
                }catch(Throwable t){
                    line("  sprite " + sprite + ": " + t);
                }
            }
        }
    }

    /**
     * unitcolors=true: the colour each unit's body sprite is marked with. Pixels that are clearly coloured and bright
     * are sorted by hue into twelve bins; the orange, red and yellow of the team cell and of warning stripes (hue below
     * 50 degrees or above 345) do not count. The fullest bin wins if it holds at least 1.2% of the sprite; the line
     * gives the colour used most in it. A unit without such a colour is listed with a dash.
     */
    /**
     * spritefiles=true: every sprite of the game's own buildings and units as a picture file of its own, into
     * <out>/sprites/blocks and <out>/sprites/units - to count the colours the game paints with (run it without the
     * shader mod, which replaces sprites). Left out: copies and masks (icons, outlines, team pieces, heat and glow).
     */
    String pendingSprites;

    /** spritefb=NAME+NAME..: each sprite drawn alone into a picture of its own size and saved (sprites/NAME.png), as the game has it. */
    /** A region drawn into a buffer of its own size, read back (RGBA bytes). */
    byte[] regionPixels(arc.graphics.g2d.TextureRegion region){
        int w = region.width, h = region.height;
        var fb = new arc.graphics.gl.FrameBuffer(w, h);
        var before = new arc.math.Mat(Draw.proj());
        Draw.flush();
        fb.begin(Color.clear);
        Draw.proj(new arc.math.Mat().setOrtho(0f, 0f, w, h));
        Draw.blend(Blending.disabled);
        Draw.color();
        Draw.rect(region, w / 2f, h / 2f, w, h);
        Draw.flush();
        byte[] px = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
        fb.end();
        Draw.blend();
        Draw.proj(before);
        fb.dispose();
        return px;
    }

    void spriteFb(String names){
        for(String name : names.split("[+]")){
            var region = Core.atlas.find(name);
            if(!region.found()){
                line("  sprite " + name + ": not in atlas");
                continue;
            }
            int w = region.width, h = region.height;
            var fb = new arc.graphics.gl.FrameBuffer(w, h);
            var before = new arc.math.Mat(Draw.proj());
            Draw.flush();
            fb.begin(Color.clear);
            Draw.proj(new arc.math.Mat().setOrtho(0f, 0f, w, h));
            Draw.blend(Blending.disabled);
            Draw.color();
            Draw.rect(region, w / 2f, h / 2f, w, h);
            Draw.flush();
            byte[] px = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
            fb.end();
            Draw.blend();
            Draw.proj(before);
            fb.dispose();
            Pixmap pm = new Pixmap(w, h);
            Buffers.copy(px, 0, pm.pixels, px.length);
            PixmapIO.writePng(new Fi(outDir).child("sprites").child(name + ".png"), pm);
            pm.dispose();
            line("  sprite " + name + " " + w + "x" + h);
        }
    }

    void spriteFiles(){
        String[] skip = {"-heat", "-glow", "-light", "-shadow", "-full", "-ui", "-icon", "-preview", "-outline", "-liquid", "-blur", "-invert"};
        Seq<String> blocks = new Seq<>(), units = new Seq<>();
        for(mindustry.world.Block block : Vars.content.blocks()) if(block.minfo.mod == null && block.synthetic()) blocks.add(block.name);
        for(mindustry.type.UnitType type : Vars.content.units()){
            if(type.minfo.mod != null) continue;
            units.add(type.name);
            for(var weapon : type.weapons) if(weapon.name != null && !weapon.name.isEmpty() && !units.contains(weapon.name)) units.add(weapon.name);
        }
        int[] wrote = new int[2];
        ObjectSet<String> done = new ObjectSet<>();
        for(TextureAtlas.AtlasRegion region : Core.atlas.getRegions()){
            String name = region.name;
            if(name == null || !done.add(name) || name.contains("-team") || name.contains("-cell")) continue;
            boolean out = false;
            for(String end : skip) out |= name.endsWith(end);
            if(out) continue;
            int kind = -1;
            if(name.matches("block-[0-9]+")) kind = 0;
            for(String block : blocks) if(kind < 0 && (name.equals(block) || name.startsWith(block + "-"))) kind = 0;
            for(String unit : units) if(kind < 0 && (name.equals(unit) || name.startsWith(unit + "-"))) kind = 1;
            if(kind < 0) continue;
            try{
                Pixmap p = Core.atlas.getPixmap(region).crop();
                PixmapIO.writePng(new Fi(outDir).child("sprites").child(kind == 0 ? "blocks" : "units").child(name + ".png"), p);
                p.dispose();
                wrote[kind]++;
            }catch(Throwable t){
                line("  sprite " + name + ": " + t);
            }
        }
        line("  sprite files: " + wrote[0] + " of blocks, " + wrote[1] + " of units");
    }

    void unitColors(){
        for(mindustry.type.UnitType type : Vars.content.units()){
            if(type.minfo.mod != null || !type.region.found()) continue;
            try{
                Pixmap p = Core.atlas.getPixmap(type.region).crop();
                int opaque = 0;
                int[] count = new int[12];
                @SuppressWarnings("unchecked")
                ObjectIntMap<Integer>[] used = new ObjectIntMap[12];
                for(int i = 0; i < 12; i++) used[i] = new ObjectIntMap<>();
                float[] hsb = new float[3];
                for(int x = 0; x < p.width; x++){
                    for(int y = 0; y < p.height; y++){
                        int c = p.get(x, y);
                        if((c & 0xff) < 250) continue;
                        opaque++;
                        java.awt.Color.RGBtoHSB(c >>> 24, c >>> 16 & 0xff, c >>> 8 & 0xff, hsb);
                        float hue = hsb[0] * 360f;
                        if(hsb[1] < 0.3f || hsb[2] < 0.5f || hue < 50f || hue > 345f) continue;
                        int bin = Math.min((int)(hue / 30f), 11);
                        count[bin]++;
                        used[bin].increment(c, 0, 1);
                    }
                }
                p.dispose();
                int win = 0;
                for(int i = 1; i < 12; i++) if(count[i] > count[win]) win = i;
                if(count[win] < Math.max(12, opaque * 0.012f)){
                    line("unitcolor " + type.name + " = -");
                    continue;
                }
                int most = 0, mostCount = -1;
                for(var e : used[win].entries()){
                    if(e.value > mostCount){
                        mostCount = e.value;
                        most = e.key;
                    }
                }
                line("unitcolor " + type.name + " = " + String.format("%06x", most >>> 8) + "   # " + count[win] + " of " + opaque + " pixels, hue " + win * 30 + ".." + (win * 30 + 30));
            }catch(Throwable t){
                line("unitcolor " + type.name + ": " + t);
            }
        }
    }

    /**
     * onwalls=true: the nearest place to the row of units where natural walls fill everything two tiles around and open
     * ground lies within four tiles (so the walls are not yet in the black of deep rock); the row is moved there.
     */
    void ontoWalls(){
        if(crowd.isEmpty()) return;
        int cx = (int)(crowdAt.get(0) / Vars.tilesize), cy = (int)(crowdAt.get(1) / Vars.tilesize);
        int best = -1;
        float bestDst = Float.MAX_VALUE;
        for(int x = 3; x < Vars.world.width() - 3; x++){
            for(int y = 3; y < Vars.world.height() - 3; y++){
                float dst = Mathf.dst2(x, y, cx, cy);
                if(dst >= bestDst) continue;
                boolean walls = true, open = false;
                for(int dx = -4; dx <= 4 && walls; dx++){
                    for(int dy = -4; dy <= 4; dy++){
                        var tile = Vars.world.tile(x + dx, y + dy);
                        if(tile == null) continue;
                        boolean rock = tile.block().isStatic();
                        if(Math.abs(dx) <= 2 && Math.abs(dy) <= 2 && !rock){
                            walls = false;
                            break;
                        }
                        if(!rock && tile.build == null && !tile.floor().isLiquid) open = true;
                    }
                }
                if(walls && open){
                    best = x + y * Vars.world.width();
                    bestDst = dst;
                }
            }
        }
        if(best < 0){
            line("  no natural walls found");
            return;
        }
        float wx = (best % Vars.world.width()) * Vars.tilesize, wy = (best / Vars.world.width()) * Vars.tilesize;
        float shiftX = wx - crowdAt.get(0), shiftY = wy - crowdAt.get(1);
        for(int c = 0; c < crowd.size; c++){
            crowdAt.set(c * 2, crowdAt.get(c * 2) + shiftX);
            crowdAt.set(c * 2 + 1, crowdAt.get(c * 2 + 1) + shiftY);
        }
        camX = wx;
        camY = wy;
        camSet = true;
        line("  row moved onto natural walls at tile " + best % Vars.world.width() + "," + best / Vars.world.width());
    }

    /** crowd=a+b+c: one unit of each of those kinds in a row just below the first test lamp (after blocks=true and the like), held there; the camera moves to them. */
    void spawnCrowd(String names){
        if(lampPos == null) return;
        String[] list = names.split("[+]");
        for(int i = 0; i < list.length; i++){
            var type = Vars.content.unit(list[i]);
            if(type == null){
                line("  no such unit: " + list[i]);
                continue;
            }
            float x = lampPos[0] + (i - (list.length - 1) / 2f) * 44f, y = lampPos[1] - crowdBelow;
            crowd.add(type.spawn(Vars.player.team(), x, y));
            crowdAt.add(x, y);
        }
        camX = lampPos[0];
        camY = lampPos[1] - crowdBelow * 0.7f;
        line("  crowd of " + crowd.size + " below the lamp at " + lampPos[0] + "," + lampPos[1]);
    }

    /**
     * weaponlist=true: every unit of the game with its weapons, and for each what colour the shot is drawn in and what
     * colour the game gives its light - to find the ones where the two do not go together. To be run without the shader
     * mod (it gives the bullet types Color objects of their own, and "default" is told here by the object).
     */
    /** bulletinfo=a+b: for those blocks (turrets) and units, every shot they fire, down through frag shots and missile units: what each draws when it bursts. */
    void bulletInfo(String v){
        for(String name : v.split("[+]")){
            var block = Vars.content.block(name);
            var unit = Vars.content.unit(name);
            if(block instanceof mindustry.world.blocks.defense.turrets.Turret t){
                line("  block " + name + " (" + t.getClass().getSimpleName() + ")");
                if(t instanceof mindustry.world.blocks.defense.turrets.ItemTurret it) for(var e : it.ammoTypes.entries()) bulletOut(e.value, "    ammo " + e.key.name + ": ", 0);
                if(t instanceof mindustry.world.blocks.defense.turrets.PowerTurret pt) bulletOut(pt.shootType, "    shoot: ", 0);
                if(t instanceof mindustry.world.blocks.defense.turrets.LiquidTurret lt) for(var e : lt.ammoTypes.entries()) bulletOut(e.value, "    liquid " + e.key.name + ": ", 0);
                if(t instanceof mindustry.world.blocks.defense.turrets.ContinuousTurret ct) bulletOut(ct.shootType, "    shoot: ", 0);
            }
            if(unit != null) unitOut(unit, "  ", 0);
            if(block == null && unit == null) line("  no block or unit " + name);
        }
    }

    /** pdlist=true: every point-defence block and unit weapon (shoot down bullets), with the effects they draw. */
    void pointDefenceList(){
        for(var b : Vars.content.blocks()){
            if(b instanceof mindustry.world.blocks.defense.turrets.PointDefenseTurret p)
                line("  block " + p.name + ": range " + p.range + " reload " + p.reload + " bulletDamage " + p.bulletDamage + " color " + p.color + " beam " + fxName(p.beamEffect) + " hit " + fxName(p.hitEffect) + " shoot " + fxName(p.shootEffect) + " sound " + p.shootSound);
        }
        for(var u : Vars.content.units()){
            for(var w : u.weapons){
                if(w instanceof mindustry.type.weapons.PointDefenseWeapon p)
                    line("  unit " + u.name + " weapon " + p.name + ": reload " + p.reload + " bullet dmg " + p.bullet.damage + " color " + p.color + " beam " + fxName(p.beamEffect) + " hit " + fxName(p.bullet.hitEffect) + " shoot " + fxName(p.bullet.shootEffect) + " range " + p.bullet.range);
                else if(w instanceof mindustry.type.weapons.PointDefenseBulletWeapon p)
                    line("  unit " + u.name + " weapon " + p.name + " (bullet pd): reload " + p.reload + " hit " + fxName(p.bullet.hitEffect) + " despawn " + fxName(p.bullet.despawnEffect));
                else if(w instanceof mindustry.type.weapons.RepairBeamWeapon) {}
            }
            for(var a : u.abilities) if(a.getClass().getSimpleName().toLowerCase().contains("point") || a.getClass().getSimpleName().contains("Field")) line("  unit " + u.name + " ability " + a.getClass().getSimpleName());
        }
    }

    void unitOut(mindustry.type.UnitType unit, String pad, int depth){
        line(pad + "unit " + unit.name + " (" + unit.getClass().getSimpleName() + ", health " + unit.health + ", lifetime " + unit.lifetime + ", death sound " + unit.deathSound + ", deathExplosionEffect " + fxName(unit.deathExplosionEffect) + ")");
        for(var w : unit.weapons) bulletOut(w.bullet, pad + "  weapon " + w.name + (w.shootOnDeath ? " (on death)" : "") + ": ", depth);
    }

    String fxName(Object e){
        if(e == null) return "null";
        for(var field : mindustry.content.Fx.class.getFields()){
            try{ if(field.get(null) == e) return "Fx." + field.getName(); }catch(Throwable ignored){}
        }
        return e.getClass().getSimpleName() + (e instanceof mindustry.entities.effect.MultiEffect m ? "[" + java.util.Arrays.stream(m.effects).map(this::fxName).collect(java.util.stream.Collectors.joining(",")) + "]" : e instanceof mindustry.entities.effect.WaveEffect w ? "(size " + w.sizeFrom + ".." + w.sizeTo + ", life " + w.lifetime + ")" : e instanceof mindustry.entities.effect.ExplosionEffect x ? "(wave " + x.waveRad + ", smoke " + x.smokeRad + ", sparks " + x.sparkRad + ", life " + x.lifetime + ")" : e instanceof mindustry.entities.Effect fx ? "(clip " + fx.clip + ", life " + fx.lifetime + ")" : "");
    }

    void bulletOut(mindustry.entities.bullet.BulletType b, String pad, int depth){
        if(b == null || depth > 3) return;
        line(pad + b.getClass().getSimpleName() + " dmg " + b.damage + " splash " + b.splashDamage + " r " + b.splashDamageRadius + " speed " + b.speed + " life " + b.lifetime
            + " | hit " + fxName(b.hitEffect) + " | despawn " + fxName(b.despawnEffect) + " | shake " + b.hitShake + " | hitSound " + b.hitSound
            + (b.lightRadius > 0 ? " | light " + b.lightRadius : ""));
        String in = pad.replaceAll("[^ ].*", "") + "    ";
        if(b.fragBullet != null) bulletOut(b.fragBullet, in + "frag x" + b.fragBullets + ": ", depth + 1);
        if(b.intervalBullet != null) bulletOut(b.intervalBullet, in + "interval: ", depth + 1);
        if(b.spawnUnit != null) unitOut(b.spawnUnit, in, depth + 1);
        if(b.spawnBullets != null) for(var sb : b.spawnBullets) bulletOut(sb, in + "spawn: ", depth + 1);
    }

    void listWeapons(){
        for(mindustry.type.UnitType type : Vars.content.units()){
            if(type.internal || type.minfo.mod != null) continue;
            line("unit " + type.name + (type.weapons.size == 0 ? " (no weapons)" : ""));
            for(mindustry.type.Weapon weapon : type.weapons){
                String extra = weapon instanceof mindustry.type.weapons.RepairBeamWeapon r ? " beam=" + hex(r.laserColor)
                    : weapon instanceof mindustry.type.weapons.PointDefenseWeapon p ? " beam=" + hex(p.color) : "";
                line("  weapon " + kind(weapon) + " " + weapon.name + extra);
                bulletLine(weapon.bullet, 2);
            }
        }
    }

    void bulletLine(mindustry.entities.bullet.BulletType b, int depth){
        if(b == null || depth > 4) return;
        String own = b instanceof mindustry.entities.bullet.ContinuousLaserBulletType l ? "colors=" + hexes(l.colors)
            : b instanceof mindustry.entities.bullet.ContinuousFlameBulletType f ? "colors=" + hexes(f.colors)
            : b instanceof mindustry.entities.bullet.LaserBulletType l ? "colors=" + hexes(l.colors) + " (its light takes colors[0])"
            : b instanceof mindustry.entities.bullet.ShrapnelBulletType s ? "from=" + hex(s.fromColor) + " to=" + hex(s.toColor)
            : b instanceof mindustry.entities.bullet.SapBulletType s ? "color=" + hex(s.color) + " (drawn with Drawf.laser)"
            : b instanceof mindustry.entities.bullet.PointLaserBulletType p ? "color=" + hex(p.color)
            : b instanceof mindustry.entities.bullet.LightningBulletType ? "lightning=" + hex(b.lightningColor)
            : b instanceof mindustry.entities.bullet.LiquidBulletType q ? "liquid=" + (q.liquid == null ? "-" : q.liquid.name)
            : b instanceof mindustry.entities.bullet.BasicBulletType a ? "back=" + hex(a.backColor) + " front=" + hex(a.frontColor)
            : "hit=" + hex(b.hitColor) + " trail=" + hex(b.trailColor);
        String given = b.lightColor == mindustry.graphics.Pal.powerLight ? "DEFAULT-yellow" : b.lightColor == Color.orange ? "DEFAULT-orange" : b.lightColor == Color.white ? "DEFAULT-white" : "set";
        line("  ".repeat(depth) + "bullet " + kind(b) + " light=" + hex(b.lightColor) + " " + given + " r=" + (int)b.lightRadius + " a=" + b.lightOpacity + " | " + own
            + (b.spawnUnit != null ? " spawns=" + b.spawnUnit.name : ""));
        if(b.fragBullet != null && b.fragBullet != b) bulletLine(b.fragBullet, depth + 1);
        if(b.intervalBullet != null && b.intervalBullet != b) bulletLine(b.intervalBullet, depth + 1);
    }

    static String kind(Object o){
        Class<?> c = o.getClass();
        while(c.isAnonymousClass()) c = c.getSuperclass();
        return c.getSimpleName();
    }

    static String hex(Color c){
        return c == null ? "-" : "#" + c.toString();
    }

    static String hexes(Color[] colors){
        StringBuilder sb = new StringBuilder();
        for(Color c : colors) sb.append(hex(c)).append(' ');
        return sb.toString().trim();
    }

    void line(String s){
        report.append(s).append('\n');
        Log.info("[mstest] @", s);
    }

    void fail(String why){
        line("FAILED: " + why);
        finish("failed");
    }

    void finish(String result){
        if(phase == 2) return;
        phase = 2;
        line("result: " + result);
        new Fi(outDir).child("report.txt").writeString(report.toString());
        Core.app.exit();
    }
}
