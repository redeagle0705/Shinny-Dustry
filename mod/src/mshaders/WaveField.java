package mshaders;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;

/**
 * Shock waves that bounce off walls ("the shock wave should bounce off the walls", asked on Discord). Instead of a ring
 * worked out from each explosion alone (Blasts, mshaders-post.frag blastWarp), the air around the view is a grid of
 * small cells - a quarter of a tile each at a working zoom - and the wave is run through it step by step on the
 * graphics card, as a ripple runs over water: each explosion lifts the air where it burst, the bump runs outwards as a
 * ring, and where the ring meets a solid block (Occluders: what stops ground units - walls, buildings; not conveyors) it
 * is thrown back. Through a gap it comes out spreading; behind a wall it is shadowed.
 *
 * The grid follows the camera: a fixed number of cells, coarser when zoomed out so it always covers the view and a band
 * around it (walls just out of view still throw the wave back into it). At its edge the wave dies out softly.
 * Nothing is run while no wave is alive - an explosion starts it, and some seconds after the last one it stops again.
 *
 * Each cell keeps how high the air is lifted and how fast it moves, each as 16 bits in two channels of an ordinary
 * picture (a picture of floating point numbers is not there on every card). After the steps of a frame, a second,
 * smooth picture is made from it: which way the air leans (the slope) - by which the last step of the frame
 * (mshaders-post.frag) bends the picture, as the ring did before - and how bright the front is.
 */
public class WaveField{
    /** The grid, cells across and up. */
    private static final int across = 512, up = 320;
    /** How fast the wave runs, world units a tick (was 3.4 with damp 0.02: the maker found the air "pudding" - waves too slow and lingering about 2 s; now gone in about 0.75 s). */
    private static final float speed = 5.5f;
    /** How fast a wave dies down, a share a tick (the air settling back at half this). */
    private static final float damp = 0.06f;
    /** How long after the last explosion the grid is kept running, ticks (the wave is long gone by then). */
    private static final float keep = 180f;
    /** At most this many steps in one frame (a long frame: the wave falls behind rather than everything stalling). */
    private static final int maxSteps = 6;
    /** How far the wave may run in one step, in cells: half a cell normally; up to this when a slow frame needs more steps than maxSteps (still steady: the grid holds up to 0.86). */
    private static final float courant = 0.5f, courantMax = 0.75f;

    private static FrameBuffer a, b, slope;
    private static Shader step, copy, show;
    private static boolean broken;
    /** The window of the grid now (lower-left corner in world units, size of a cell) and the one before. */
    private static float originX, originY, cell, oldX, oldY, oldCell;
    private static boolean live, fresh;
    private static float lastPulse = -1e9f, carry;
    private static final float[] sources = new float[16 * 4];
    /** Set for the frame when the slope picture holds a live wave for the window originX, originY, cell. */
    private static boolean ready;
    private static Scene scene;

    static final String head =
        // (16 bits a number need full precision: highp below, where a phone would give less)
        // (#define HIGHP: Arc then makes highp the default on a phone, not mediump - the step works in 16-bit numbers)
        "#define HIGHP\n" +
        "varying vec2 v_texCoords;\n" +
        "uniform sampler2D u_texture;\n" +
        // 16 bits in two channels; 0 is 32768. Heights and speeds each in -256 .. 256
        "highp float dec(highp vec2 c){ return (floor(c.x * 255.0 + 0.5) * 256.0 + floor(c.y * 255.0 + 0.5) - 32768.0) / 128.0; }\n" +
        "highp vec2 enc(highp float x){ highp float n = clamp(floor(x * 128.0 + 32768.0 + 0.5), 0.0, 65535.0); highp float hi = floor(n / 256.0); return vec2(hi, n - hi * 256.0) / 255.0; }\n";

    static final String solidFn =
        "uniform sampler2D u_solid;\n" +
        "uniform vec2 u_tiles;\n" +
        // red of the block picture, one texel a tile, read at the middle of the tile (the picture is filtered)
        "float solid(vec2 w){ vec2 t = floor((w + 4.0) / 8.0); if(t.x < 0.0 || t.y < 0.0 || t.x >= u_tiles.x || t.y >= u_tiles.y) return 0.0;\n" +
        "    return step(0.5, texture2D(u_solid, (t + 0.5) / u_tiles).r); }\n";

    public static void init(Scene from){
        scene = from;
        try{
            String vert = Vars.tree.get("shaders/screenspace.vert").readString();
            // one step of the wave
            step = new Shader(vert, head + solidFn +
                "uniform vec2 u_size;\n" +       // cells across, up
                "uniform vec3 u_rect;\n" +       // the grid's lower-left corner (world units), size of a cell
                "uniform float u_k;\n" +         // (speed / cell)^2, per tick squared
                "uniform float u_dt;\n" +        // ticks this step
                "uniform float u_damp;\n" +      // how fast a wave dies down, per tick
                "uniform vec4 u_src[16];\n" +    // explosions to start this step: x, y, width, how high
                "uniform float u_srcs;\n" +
                "float h0; vec2 w0;\n" +
                "float nb(vec2 o){\n" +
                "    vec2 q = v_texCoords + o / u_size;\n" +
                // out of the grid: still air (the band at the edge has calmed it by then)
                "    if(q.x < 0.0 || q.y < 0.0 || q.x > 1.0 || q.y > 1.0) return 0.0;\n" +
                // a solid block next to it: the air there cannot move - as high as here, so the wave is thrown back
                "    if(solid(w0 + o * u_rect.z) > 0.5) return h0;\n" +
                "    return dec(texture2D(u_texture, q).rg);\n" +
                "}\n" +
                "void main(){\n" +
                "    vec2 cellAt = v_texCoords * u_size;\n" +
                "    w0 = u_rect.xy + cellAt * u_rect.z;\n" +
                "    if(solid(w0) > 0.5){ gl_FragColor = vec4(enc(0.0), enc(0.0)); return; }\n" +
                "    vec4 c = texture2D(u_texture, v_texCoords);\n" +
                "    h0 = dec(c.rg);\n" +
                "    float v = dec(c.ba);\n" +
                // the nine-point Laplacian: rounder rings than the four neighbours alone
                "    float side = nb(vec2(1.0, 0.0)) + nb(vec2(-1.0, 0.0)) + nb(vec2(0.0, 1.0)) + nb(vec2(0.0, -1.0));\n" +
                "    float corner = nb(vec2(1.0, 1.0)) + nb(vec2(-1.0, 1.0)) + nb(vec2(1.0, -1.0)) + nb(vec2(-1.0, -1.0));\n" +
                "    float lap = (4.0 * side + corner - 20.0 * h0) / 6.0;\n" +
                // the band at the edge of the grid: the wave dies out there instead of being thrown back
                "    float edge = min(min(cellAt.x, u_size.x - cellAt.x), min(cellAt.y, u_size.y - cellAt.y));\n" +
                "    float damp = u_damp + (1.0 - smoothstep(0.0, 24.0, edge)) * 0.35;\n" +
                "    v += u_k * lap * u_dt;\n" +
                "    v *= max(1.0 - damp * u_dt, 0.0);\n" +
                "    float h = h0 + v * u_dt;\n" +
                // the air settles back to rest (else the dip a wave leaves behind it lingers)
                "    h *= max(1.0 - u_damp * 0.5 * u_dt, 0.0);\n" +
                "    for(int i = 0; i < 16; i++){\n" +
                "        if(float(i) >= u_srcs) break;\n" +
                "        vec4 s = u_src[i];\n" +
                "        vec2 d = (w0 - s.xy) / s.z;\n" +
                "        h += s.w * exp(-dot(d, d));\n" +
                "    }\n" +
                // what is left of a wave too weak to see: still air (no low hum of rounding left over)
                "    if(abs(h) < 0.06 && abs(v) < 0.06){ h = 0.0; v = 0.0; }\n" +
                "    gl_FragColor = vec4(enc(h), enc(v));\n" +
                "}\n");
            // the window moved: the grid as it was, read where each cell now is
            copy = new Shader(vert, head +
                "uniform vec2 u_size;\n" +
                "uniform vec3 u_rect;\n" +
                "uniform vec3 u_old;\n" +
                "void main(){\n" +
                "    vec2 w = u_rect.xy + v_texCoords * u_size * u_rect.z;\n" +
                "    vec2 q = (w - u_old.xy) / (u_old.z * u_size);\n" +
                "    if(q.x < 0.0 || q.y < 0.0 || q.x > 1.0 || q.y > 1.0){ gl_FragColor = vec4(enc(0.0), enc(0.0)); return; }\n" +
                "    gl_FragColor = texture2D(u_texture, q);\n" +
                "}\n");
            // the slope of the air and the brightness of the front, as a smooth picture for the last step
            show = new Shader(vert, head + solidFn +
                "uniform vec2 u_size;\n" +
                "uniform vec3 u_rect;\n" +
                "float h0; vec2 w0;\n" +
                "float at(vec2 o){\n" +
                "    if(solid(w0 + o * u_rect.z) > 0.5) return h0;\n" +
                "    return dec(texture2D(u_texture, v_texCoords + o / u_size).rg);\n" +
                "}\n" +
                // (from inside a block: the air beside it, the blocks as still air)
                "float wet(vec2 o){\n" +
                "    if(solid(w0 + o * u_rect.z) > 0.5) return 0.0;\n" +
                "    return dec(texture2D(u_texture, v_texCoords + o / u_size).rg);\n" +
                "}\n" +
                "void main(){\n" +
                "    w0 = u_rect.xy + v_texCoords * u_size * u_rect.z;\n" +
                "    h0 = dec(texture2D(u_texture, v_texCoords).rg);\n" +
                // slope per world unit; the bend is read from it as world units (scaled by 1/16 into the picture)
                "    vec2 g = vec2(at(vec2(1.0, 0.0)) - at(vec2(-1.0, 0.0)), at(vec2(0.0, 1.0)) - at(vec2(0.0, -1.0))) / (2.0 * u_rect.z);\n" +
                // on a solid block: it takes the push of the air in front of it, out to two cells in (the face of a wall
                // shudders as the wave strikes it; deeper in, nothing)
                "    if(solid(w0) > 0.5){\n" +
                "        vec2 e1 = vec2(wet(vec2(1.0, 0.0)) - wet(vec2(-1.0, 0.0)), wet(vec2(0.0, 1.0)) - wet(vec2(0.0, -1.0)));\n" +
                "        vec2 e2 = vec2(wet(vec2(2.0, 0.0)) - wet(vec2(-2.0, 0.0)), wet(vec2(0.0, 2.0)) - wet(vec2(0.0, -2.0)));\n" +
                // (half as hard as the air: at full strength the face was pulled into its own shadow - dark crescents)
                "        g = (e1 + e2 * 0.5) * 0.4 / (2.0 * u_rect.z);\n" +
                "    }\n" +
                "    float lit = clamp(max(h0, 0.0) * length(g) * 0.02, 0.0, 1.0);\n" +
                "    gl_FragColor = vec4(clamp(g / 16.0 + 128.0 / 255.0, 0.0, 1.0), lit, 1.0);\n" +
                "}\n");
        }catch(Throwable t){
            broken = true;
            Log.err("[mshaders] shock waves that bounce off walls unavailable (the plain rings are used)", t);
            return;
        }
        Events.run(Trigger.preDraw, WaveField::update);
        Events.on(WorldLoadEvent.class, e -> free());
    }

    private static void free(){
        if(a != null){
            a.dispose();
            b.dispose();
            slope.dispose();
            a = b = slope = null;
        }
        live = false;
        ready = false;
    }

    /** Whether the waves are run here (the setting is on and the shaders work): the plain rings are not drawn then. */
    static boolean used(){
        return !broken && Core.settings.getBool(ShaderMod.blastsOn, true) && Core.settings.getBool(ShaderMod.blastsBounce, true)
            && ShaderMod.percent(ShaderMod.blastsShock, 100) > 0f && Scene.wavesUsable();
    }

    private static void update(){
        ready = false;
        if(!used() || !ShaderMod.inWorld() || scene == null){
            if(a != null) free();
            return;
        }
        Gl.activeTexture(Gl.texture1);
        Texture solid = scene.heights();
        Gl.activeTexture(Gl.texture0);
        if(solid == null) return;

        // the window: the grid's cells, as fine as will still cover the view and a band around it
        float vw = Core.camera.width, vh = Core.camera.height;
        float size = 2f;
        while(size < 64f && (across * size < vw * 1.3f + 96f || up * size < vh * 1.3f + 96f)) size *= 2f;
        float x = (float)Math.floor((Core.camera.position.x - across * size / 2f) / size) * size;
        float y = (float)Math.floor((Core.camera.position.y - up * size / 2f) / size) * size;

        // the explosions that have just gone off in or near the window start the grid (and are put in this frame)
        int count = Blasts.feed(sources, x, y, x + across * size, y + up * size, size);
        if(count > 0) lastPulse = Time.time;
        if(!live && count == 0) return;
        if(live && count == 0 && Time.time - lastPulse > keep){
            live = false;
            return;
        }

        if(a == null){
            a = new FrameBuffer(across, up);
            b = new FrameBuffer(across, up);
            slope = new FrameBuffer(across, up);
            a.getTexture().setFilter(Texture.TextureFilter.nearest);
            b.getTexture().setFilter(Texture.TextureFilter.nearest);
            slope.getTexture().setFilter(Texture.TextureFilter.linear);
            live = false;
        }
        if(!live){
            fresh = true;
            live = true;
            carry = 0f;
        }
        oldX = originX;
        oldY = originY;
        oldCell = cell;
        originX = x;
        originY = y;
        cell = size;

        Draw.flush();
        Blending.disabled.apply();
        if(fresh){
            // still air everywhere
            a.begin();
            Gl.clearColor(128f / 255f, 0f, 128f / 255f, 0f);
            Gl.clear(Gl.colorBufferBit);
            a.end();
            fresh = false;
        }else if(oldX != originX || oldY != originY || oldCell != cell){
            copy.bind();
            copy.setUniformf("u_size", across, up);
            copy.setUniformf("u_rect", originX, originY, cell);
            copy.setUniformf("u_old", oldX, oldY, oldCell);
            b.begin();
            Draw.blit(a.getTexture(), copy);
            b.end();
            swap();
        }

        // how many steps: the wave may run at most half a cell a step (or the grid cannot hold it)
        float ticks = Vars.state.isPaused() ? 0f : Math.min(Time.delta, 4f);
        // (test kit: other speeds and calming to compare)
        float speed = Core.settings.getInt("mshaders-test-wavespeed", 0) > 0 ? Core.settings.getInt("mshaders-test-wavespeed", 0) / 10f : WaveField.speed;
        float damp = Core.settings.getInt("mshaders-test-wavedamp", 0) > 0 ? Core.settings.getInt("mshaders-test-wavedamp", 0) / 1000f : WaveField.damp;
        float perTick = speed / (courant * cell);
        carry += ticks * perTick;
        int wanted = (int)carry;
        carry -= wanted;
        // (a slow frame wants more steps, which made it slower still: past maxSteps the steps get longer instead,
        // up to courantMax; beyond that the wave falls behind a little)
        int steps = Math.min(wanted, maxSteps);
        float stretch = steps > 0 ? Math.min((float)wanted / steps, courantMax / courant) : 1f;
        if(count > 0 && steps == 0) steps = 1;
        // (test kit: that many more steps every frame, to time one step - the wave then runs too fast, it is only for timing)
        steps += Core.settings.getInt("mshaders-test-wavesteps", 0);
        float dt = stretch / perTick;

        solid.bind(1);
        Gl.activeTexture(Gl.texture0);
        step.bind();
        step.setUniformi("u_solid", 1);
        step.setUniformf("u_tiles", Vars.world.width(), Vars.world.height());
        step.setUniformf("u_size", across, up);
        step.setUniformf("u_rect", originX, originY, cell);
        step.setUniformf("u_k", (speed / cell) * (speed / cell));
        step.setUniformf("u_dt", dt);
        step.setUniformf("u_damp", damp);
        step.setUniform4fv("u_src", sources, 0, 16 * 4);
        for(int i = 0; i < steps; i++){
            step.bind();
            step.setUniformf("u_srcs", i == 0 ? count : 0);
            b.begin();
            Draw.blit(a.getTexture(), step);
            b.end();
            swap();
        }

        solid.bind(1);
        Gl.activeTexture(Gl.texture0);
        show.bind();
        show.setUniformi("u_solid", 1);
        show.setUniformf("u_tiles", Vars.world.width(), Vars.world.height());
        show.setUniformf("u_size", across, up);
        show.setUniformf("u_rect", originX, originY, cell);
        slope.begin();
        Draw.blit(a.getTexture(), show);
        slope.end();
        Blending.normal.apply();
        ready = true;
        if(Core.settings.getBool("mshaders-test-wavedebug", false)) probe(count, steps);
    }

    private static int probes;

    /** Test kit: how strong the wave and the slope are now, read back from the card (slow; only with mshaders-test-wavedebug). */
    private static void probe(int count, int steps){
        if(count == 0 && probes++ % 6 != 0) return;
        a.begin();
        byte[] st = arc.util.ScreenUtils.getFrameBufferPixels(0, 0, across, up, false);
        a.end();
        slope.begin();
        byte[] sl = arc.util.ScreenUtils.getFrameBufferPixels(0, 0, across, up, false);
        slope.end();
        float maxH = 0f, maxV = 0f, maxS = 0f;
        int moving = 0;
        for(int i = 0; i < st.length; i += 4){
            float h = (((st[i] & 0xff) * 256 + (st[i + 1] & 0xff)) - 32768) / 128f, v = (((st[i + 2] & 0xff) * 256 + (st[i + 3] & 0xff)) - 32768) / 128f;
            maxH = Math.max(maxH, Math.abs(h));
            maxV = Math.max(maxV, Math.abs(v));
            float s = Math.max(Math.abs((sl[i] & 0xff) - 128), Math.abs((sl[i + 1] & 0xff) - 128)) / 255f * 16f;
            maxS = Math.max(maxS, s);
            if(h != 0f) moving++;
        }
        Log.info("[mshaders] [waves] t=@ fed @ steps @ cell @ origin @,@ | max height @ speed @ slope @ world units, cells moving @", (int)Time.time, count, steps, cell, originX, originY, maxH, maxV, maxS, moving);
    }

    private static void swap(){
        FrameBuffer t = a;
        a = b;
        b = t;
    }

    /** For the last step of the frame: u_waveSim (1: the waves are run here, read u_waveField instead of the rings), u_waveField on unit 9, u_waveRect. */
    static void apply(Shader s){
        boolean on = used();
        boolean show = on && ready && slope != null;
        if(show) slope.getTexture().bind(9);
        Scene.set(s, "u_waveSim", on ? 1f : 0f);
        Scene.set(s, "u_waveField", show ? 9 : 0);
        Scene.set(s, "u_waveDebug", Core.settings.getBool("mshaders-test-wavedebug", false) ? 1f : 0f);
        if(s.hasUniform("u_waveRect")) s.setUniformf("u_waveRect", originX, originY, show ? across * cell : 0f, up * cell);
    }

    /** For the status line: whether waves are run now, and the size of a cell. */
    static String status(){
        if(broken) return "unavailable";
        if(!used()) return "off";
        return live ? "running, cells of " + (int)cell : "idle";
    }
}
