#define HIGHP

// Liquid behind glass (Glass.java): drawn over the window of a conduit, a liquid router or tank, a liquid turret's
// head, with "one over" blending (colour already times its cover; the glass's light is added on top).
//
// u_texture: the window's picture (Glass.shape) - alpha = how open, blue = how near the rim (0 middle .. 1 rim),
//            red, green = which way the liquid runs (a conduit), in the picture's own frame (x right, y up).
// v_color:   the liquid's colour; alpha = how full.
// v_mix:     red, green = cosine and sine of the turn (0..1); blue = kind (0 conduit, 1 tank, 2 turret) + 4 if mirrored
//            + 8 if it flows + 16 only the glass (a dome over what the block draws) + 32 only the liquid (its glass comes
//            later); alpha = what kind of liquid: hot (0..3) * 32 + thick (0..3) * 8 + gas * 4 + cold * 2.
uniform sampler2D u_texture;
uniform vec2 u_texel;       // one texel of u_texture
uniform float u_time;       // seconds of game time (stands still while paused)
uniform vec2 u_sunDir;      // towards the sun on the ground, length 1
uniform float u_day;        // how much daylight
uniform vec2 u_eye;         // the middle of the view, world units
uniform float u_strength;   // the setting, 1 = as it comes
uniform vec2 u_center;      // a turret head: its middle
uniform vec3 u_slosh;       // a turret head: how far its liquid has slopped (world units), how hard it ripples
// the strongest lights of the frame (Scene.strongLights): x, y, radius, opacity and their colours - each throws a glint
// on the glass facing it, and on clear liquid ("nearby lights should shine in it")
uniform int u_glintCount;
uniform vec4 u_glints[12];
uniform vec4 u_glintColors[12];

varying vec4 v_color;
varying vec4 v_mix;
varying vec2 v_texCoords;
varying vec2 v_world;

// (no sine in the noise: far from the map's origin it runs out of precision - mshaders-shape.frag)
float hash(vec2 p){
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noise(vec2 p){
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

// (blue holds the rim everywhere: 1 outside the window, and inside it also under a conduit's arrows, which are not
// drawn over but are part of the channel - read by alpha, they made rings round each arrow)
float rimAt(vec2 uv){
    return texture2D(u_texture, uv).b;
}

void main(){
    vec4 m = texture2D(u_texture, v_texCoords);
    if(m.a < 0.01) discard;
    float rim = m.b;

    float flags = floor(v_mix.b * 255.0 + 0.5);
    float kind = mod(flags, 4.0);
    bool mirrored = mod(floor(flags / 4.0), 2.0) > 0.5;
    bool flowing = mod(floor(flags / 8.0), 2.0) > 0.5;
    bool glassOnly = mod(floor(flags / 16.0), 2.0) > 0.5, liquidOnly = mod(floor(flags / 32.0), 2.0) > 0.5;
    bool faintLine = flags > 63.5;
    float style = floor(v_mix.a * 255.0 + 0.5);
    float hot = floor(style / 32.0) / 3.0;
    float thick = mod(floor(style / 8.0), 4.0) / 3.0;
    bool gas = mod(floor(style / 4.0), 2.0) > 0.5;
    float cold = mod(floor(style / 2.0), 2.0);

    // the picture's frame turned into the world's
    vec2 cs = v_mix.rg * 2.0 - 1.0;
    cs /= max(length(cs), 0.001);
    float flip = mirrored ? -1.0 : 1.0;

    // which way the rim lies from here (the slope of "how near the rim"), in the world: the glass curves that way
    // (the texture's rows go down the picture: v up = the picture's y down)
    float gx = rimAt(v_texCoords + vec2(u_texel.x, 0.0)) - rimAt(v_texCoords - vec2(u_texel.x, 0.0));
    float gy = -(rimAt(v_texCoords + vec2(0.0, u_texel.y)) - rimAt(v_texCoords - vec2(0.0, u_texel.y))) * flip;
    vec2 out_ = vec2(cs.x * gx - cs.y * gy, cs.y * gx + cs.x * gy);
    float outLen = length(out_);
    out_ = outLen > 0.001 ? out_ / outLen : vec2(0.0);

    // ---- the liquid
    float fill = v_color.a;
    vec3 liquid = v_color.rgb;
    vec2 p = v_world;
    // seen through curved glass: towards the rim what lies behind is pushed outwards (it looks larger there)
    p -= out_ * rim * rim * 1.6;

    // How full it is. A conduit: the stream draws back from the rim as it empties (thinner), with a bright edge where
    // it meets the glass. A tank or a turret: deeper and more solid the fuller it is (drawn back from the rim, the
    // liquid of a wide window broke into ragged islands along the window's odd shape).
    float wet, edge = 0.0;
    if(kind < 0.5){
        float level = mix(0.18, 1.08, sqrt(clamp(fill, 0.0, 1.0)));
        wet = fill < 0.004 ? 0.0 : 1.0 - smoothstep(level - 0.10, level, rim);
        // (squared by hand: pow of a negative number is undefined in GLSL - NaN on some chips)
        float e = (rim - level + 0.06) / 0.05;
        edge = fill < 0.004 ? 0.0 : exp(-e * e);
    }else{
        wet = fill < 0.004 ? 0.0 : 0.55 + 0.45 * smoothstep(0.0, 0.6, fill);
    }
    float ripple = 0.0, tilt = 0.0, foam = 0.0;
    if(kind > 1.5){
        // a turret's head: slopped to one side - deeper (darker) on that side, shallow and foaming on the other - and
        // rippling out from the middle after a shot
        vec2 rel = v_world - u_center;
        float much = length(u_slosh.xy);
        p -= u_slosh.xy * 1.5;
        tilt = clamp(dot(rel, u_slosh.xy) * 0.18, -1.0, 1.0);
        if(much > 0.05) foam = smoothstep(0.45, 0.95, rim) * smoothstep(0.1, 0.9, -dot(normalize(rel + 0.001), u_slosh.xy / much)) * min(much * 0.8, 1.0);
        float r = length(rel);
        ripple = sin(r * 2.4 - u_time * 16.0) * u_slosh.z * exp(-r * 0.12);
    }

    vec3 col;
    float cover = 1.0;
    if(flowing || kind < 0.5){
        // along a conduit: the way it runs (in the picture's frame, then turned)
        vec2 w = m.rg * 2.0 - 1.0;
        w.y *= flip;
        vec2 run = vec2(cs.x * w.x - cs.y * w.y, cs.y * w.x + cs.x * w.y);
        run /= max(length(run), 0.001);
        vec2 side = vec2(-run.y, run.x);
        float speed = flowing ? mix(7.0, 1.6, thick) * (gas ? 1.6 : 1.0) : 0.25;
        float along = dot(p, run) - u_time * speed, across = dot(p, side);
        // streaks drawn out along the flow, and a slower, larger swell under them
        float n1 = noise(vec2(along * 0.28, across * 1.3));
        float n2 = noise(vec2(along * 0.11 + 3.1, across * 0.5 - 1.7));
        col = liquid * (0.80 + 0.32 * n1 + 0.12 * (n2 - 0.5));
        // bubbles carried along (not in thick liquids, nor in gas)
        if(flowing && !gas){
            vec2 q = vec2(along / 2.6, across / 1.4);
            vec2 cell = floor(q);
            float h = hash(cell + 7.0);
            if(h < 0.16 * (1.0 - thick)){
                vec2 at = (vec2(hash(cell + 1.3), hash(cell + 4.1)) * 0.5 + 0.25);
                float d = length((fract(q) - at) * vec2(2.6, 1.4));
                float bubble = (1.0 - smoothstep(0.25, 0.45, d)) - (1.0 - smoothstep(0.0, 0.25, d)) * 0.6;
                col += vec3(0.30) * bubble * (1.0 - hot);
            }
        }
        if(hot > 0.01){
            // glowing seams between darker crust, drifting along
            float s = noise(vec2(along * 0.20, across * 0.9) + 11.0);
            float seam = 1.0 - smoothstep(0.0, 0.10, abs(s - 0.5));
            col = mix(col, col * 0.55, hot * 0.6) + vec3(1.0, 0.62, 0.25) * seam * hot * 0.9;
        }
    }else{
        // a tank or a turret: turning slowly, no current
        vec2 q = p * 0.22 + vec2(u_time * 0.05, -u_time * 0.035) * (1.0 - thick * 0.7);
        float n1 = noise(q), n2 = noise(q * 2.3 + vec2(5.0 - u_time * 0.08, 1.0));
        col = liquid * (0.80 + 0.26 * n1 + 0.14 * (n2 - 0.5));
        if(hot > 0.01){
            float s = noise(p * 0.3 + vec2(u_time * 0.04, 0.0) + 11.0);
            float seam = 1.0 - smoothstep(0.0, 0.10, abs(s - 0.5));
            col = mix(col, col * 0.55, hot * 0.6) + vec3(1.0, 0.62, 0.25) * seam * hot * 0.9;
        }
        col *= (1.0 + ripple * 0.30) * (1.0 - tilt * 0.35);
        col = mix(col, vec3(0.92, 0.96, 1.0), foam * 0.6 * (gas ? 0.0 : 1.0));
        // fuller: deeper in colour
        col *= mix(1.12, 0.92, fill);
    }
    // Clear liquid (water and the like - not hot, not thick, not a gas) is seen through: the floor of the pipe or tank
    // under it, lit by the light the moving surface bends into bright threads (caustics), tinted by the liquid. As a
    // flat colour it looked "like an opaque liquid rather than water" ("the water is bland").
    float clear = (1.0 - hot) * (1.0 - thick) * (gas ? 0.0 : 1.0) * (cold > 0.5 ? 0.6 : 1.0);
    if(clear > 0.01){
        float t = u_time;
        float c1 = noise(p * 0.42 + vec2(t * 0.55, t * 0.25));
        float c2 = noise(p * 0.58 + vec2(-t * 0.35, t * 0.5) + 5.0);
        float caust = 1.0 - abs(c1 - c2);
        caust = caust * caust * caust * caust * caust * caust;
        // (a darker floor, 0.26, only made the water grey)
        vec3 floorCol = vec3(0.42, 0.45, 0.48) * (0.9 + 0.2 * (1.0 - rim)) + vec3(0.85, 0.93, 1.0) * caust * (0.40 + 0.45 * u_day);
        vec3 seen = floorCol * mix(vec3(1.0), liquid * 1.45, 0.55);
        col = mix(col, seen, clear * 0.55 * (1.0 - rim * 0.7));
    }
    // deeper in the middle (more of it to look through), thinner at the rim
    col *= mix(1.10, 0.86, (1.0 - rim) * (1.0 - rim));
    if(cold > 0.5){
        // glittering frost
        vec2 g = floor(p * 1.6);
        float spark = step(0.975, hash(g + floor(u_time * 2.5)));
        col = mix(col, vec3(0.85, 0.95, 1.0), 0.10 * noise(p * 0.5)) + vec3(0.55) * spark;
    }
    if(thick > 0.01 && !gas){
        // an oily sheen of colours that slides slowly
        float b = dot(p, vec2(0.6, 0.8)) * 0.45 + noise(p * 0.3) * 5.0 + u_time * 0.15;
        vec3 film = 0.5 + 0.5 * cos(vec3(0.0, 2.1, 4.2) + b);
        col += film * thick * 0.10 * smoothstep(0.55, 0.9, noise(p * 0.25 + 2.0));
    }
    if(gas){
        // gas: wisps, thinner where it is not
        float n = noise(p * 0.35 + vec2(u_time * 0.3, 0.0));
        cover = 0.45 + 0.45 * n;
        col = liquid * (0.75 + 0.5 * n);
        wet = fill < 0.004 ? 0.0 : min(fill * 1.5, 1.0);
        edge = 0.0;
    }
    col += vec3(0.9, 0.95, 1.0) * edge * 0.22;
    float a = wet * cover;
    if(kind > 0.5 && m.r > 0.75 && !glassOnly){
        // a tank or a turret's head: where the game painted white strokes on its glass (Glass.strokes, a head's "-top";
        // red 1 in the picture) they are not to show through the liquid: covered, with the dark inside where there is
        // no liquid
        col = mix(vec3(0.21, 0.22, 0.24), col, a);
        a = 1.0;
    }
    if(kind < 0.5){
        // a conduit is never seen through to what the game drew under it: where there is no liquid, the dark inside of
        // the pipe (else the white strokes the game paints on its glass came back in an empty pipe)
        col = mix(vec3(0.21, 0.22, 0.24) * (0.9 + 0.2 * (1.0 - rim)), col, a);
        a = 1.0;
    }

    // ---- the glass
    // the rim, where the eye looks at the glass slantwise: it mirrors more there
    vec3 glass = vec3(0.80, 0.88, 1.0) * smoothstep(0.55, 1.0, rim) * 0.16;
    // a highlight on the side towards the sun, sliding a little as the view moves; fainter on the far side
    float facing = dot(out_, u_sunDir);
    float slide = 0.08 * sin(dot(u_eye, vec2(0.7071, -0.7071)) / 37.0);
    float off = (rim - (0.62 + slide)) / 0.07;
    float line = exp(-off * off) * (faintLine ? 0.25 : 1.0);
    float light = 0.35 + 0.65 * u_day;
    glass += vec3(1.0) * line * (smoothstep(0.0, 0.6, facing) * 0.55 + smoothstep(0.0, 0.6, -facing) * 0.12) * light;
    if(kind > 0.5){
        // a wide window (tank, turret): a streak across it that slides with the view
        float s = fract(dot(v_world - u_eye * 0.35, vec2(0.7071, -0.7071)) / 23.0);
        float streak = smoothstep(0.0, 0.04, s) * (1.0 - smoothstep(0.04, 0.16, s));
        glass += vec3(1.0) * streak * 0.28 * light * (1.0 - rim * 0.5);
    }
    if(liquidOnly){
        glass = vec3(0.0);
        line = 0.0;
    }
    // Glints of the lights nearby: on the glass, the same bright line as the sun's on the side turned to that light, in
    // its colour, fading with the distance; on clear liquid a soft patch of it as well.
    vec3 glint = vec3(0.0);
    for(int i = 0; i < 12; i++){
        if(i >= u_glintCount) break;
        vec4 L = u_glints[i];
        vec2 toL = L.xy - v_world;
        float d = length(toL), reach = L.z * 1.3;
        if(d >= reach) continue;
        float fall = 1.0 - d / reach;
        fall *= fall * L.w;
        float f = dot(out_, toL / max(d, 0.001));
        // (at first 1.3 and 0.12: right, but too faint to see by a lamp at night)
        glint += u_glintColors[i].rgb * fall * (line * smoothstep(0.0, 0.7, f) * 3.8 + clear * (1.0 - rim) * 0.35 * a * fall);
    }
    glass += glint;
    glass *= u_strength;

    float open = m.a;
    gl_FragColor = vec4((col * a + glass) * open, a * open);
}
