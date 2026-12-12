#define HIGHP

// The passes of ShieldField.java: from the shields the game has drawn this frame (its effect buffer, as flat shapes in
// their colour) to a picture of how far each place is from their outline - the outline of all of them together, as
// drawn, wherever shields have merged. One of these is chosen by the #define put in front (PASS_DOWN ...).
// Seeds and the jump steps keep a texel's place in the picture as two 16-bit numbers in the four bytes (0 = none).
uniform sampler2D u_texture;
uniform sampler2D u_mask;      // the shapes at a quarter of the size: rgb = colour (premultiplied), a = how much is shield
uniform vec2 u_src;            // one texel of what is read, in texture coordinates
uniform vec2 u_size;           // the size of the picture made, in texels
uniform float u_step;          // the jump, in texels
uniform vec2 u_world;          // world units per texel, x and y
uniform vec2 u_cap;            // inside: depth stored up to this many world units; outside: distance up to this many
uniform float u_strength;      // the light: how strong (Shields.lights)
uniform float u_mode;          // the light: 0 = the light picture (blended), 1 = the picture of how near light is (deepening
                               // the dark), 2 = the light picture written whole, joined with what it held (u_under)
uniform sampler2D u_under;     // mode 2: a copy of the light picture as it was

varying vec2 v_texCoords;

vec4 encode(vec2 cell){
    vec2 c = cell + 1.0;
    return vec4(floor(c.x / 256.0), mod(c.x, 256.0), floor(c.y / 256.0), mod(c.y, 256.0)) / 255.0;
}

// the place kept there, in texels; x < 0 = none
vec2 decode(vec4 v){
    vec4 b = floor(v * 255.0 + 0.5);
    vec2 c = vec2(b.r * 256.0 + b.g, b.b * 256.0 + b.a);
    return c.x < 0.5 ? vec2(-1.0) : c - 1.0;
}

void main(){
#ifdef PASS_DOWN
    // a quarter of the size: four bilinear taps, each the mean of four texels
    vec4 s = texture2D(u_texture, v_texCoords + vec2(-u_src.x, -u_src.y)) + texture2D(u_texture, v_texCoords + vec2(u_src.x, -u_src.y))
        + texture2D(u_texture, v_texCoords + vec2(-u_src.x, u_src.y)) + texture2D(u_texture, v_texCoords + vec2(u_src.x, u_src.y));
    s *= 0.25;
    // (premultiplied, so the colour of a half-covered texel is not darkened by the empty part when it is divided back)
    gl_FragColor = vec4(s.rgb * s.a, s.a);
#endif
#ifdef PASS_SEED
    // a seed: a texel of shield with a texel of no shield beside it - the outline, on its inner side. (Off the picture
    // the clamp repeats the edge texels: a shield cut off by the edge of the screen has no outline there.)
    float here = step(0.5, texture2D(u_mask, v_texCoords).a);
    float l = step(0.5, texture2D(u_mask, v_texCoords - vec2(u_src.x, 0.0)).a), r = step(0.5, texture2D(u_mask, v_texCoords + vec2(u_src.x, 0.0)).a);
    float d = step(0.5, texture2D(u_mask, v_texCoords - vec2(0.0, u_src.y)).a), u = step(0.5, texture2D(u_mask, v_texCoords + vec2(0.0, u_src.y)).a);
    bool edge = here > 0.5 && min(min(l, r), min(d, u)) < 0.5;
    gl_FragColor = edge ? encode(floor(v_texCoords * u_size)) : vec4(0.0);
#endif
#ifdef PASS_JUMP
    // jump flooding: of the seeds known to the nine texels a jump away, keep the nearest
    vec2 me = floor(v_texCoords * u_size);
    vec2 best = vec2(-1.0);
    float bestD = 1e9;
    for(int j = -1; j <= 1; j++){
        for(int i = -1; i <= 1; i++){
            vec2 at = me + vec2(float(i), float(j)) * u_step;
            if(at.x < 0.0 || at.y < 0.0 || at.x >= u_size.x || at.y >= u_size.y) continue;
            vec2 s = decode(texture2D(u_texture, (at + 0.5) / u_size));
            if(s.x < 0.0) continue;
            vec2 dd = (s - me) * u_world;
            float dist = dot(dd, dd);
            if(dist < bestD){
                bestD = dist;
                best = s;
            }
        }
    }
    gl_FragColor = best.x < 0.0 ? vec4(0.0) : encode(best);
#endif
#ifdef PASS_FIELD
    // r = how deep inside (0 at the outline, 1 = u_cap.x or more), g = how far outside (1 = u_cap.y or more),
    // ba = the way to the nearest outline, as 0.5 + 0.5 * the direction (from the inside: outwards)
    vec2 me = floor(v_texCoords * u_size);
    vec2 s = decode(texture2D(u_texture, v_texCoords));
    bool inside = texture2D(u_mask, v_texCoords).a >= 0.5;
    if(s.x < 0.0){
        gl_FragColor = vec4(inside ? 1.0 : 0.0, inside ? 0.0 : 1.0, 0.5, 0.5);
    }else{
        vec2 dd = (s - me) * u_world;
        float dist = length(dd);
        // (the seed is the outline's inner texel: its own middle lies half a texel inside)
        float depth = inside ? dist + 0.5 * u_world.x : 0.0;
        float outd = inside ? 0.0 : max(dist - 0.5 * u_world.x, 0.0);
        // (inside, the outline lies the way of the seed: outwards is towards it; outside, away from it)
        vec2 way = dist > 0.001 ? (inside ? dd : -dd) / dist : vec2(0.0);
        gl_FragColor = vec4(inside ? clamp(depth / u_cap.x, 1.0 / 255.0, 1.0) : 0.0, min(outd / u_cap.y, 1.0), way * 0.5 + 0.5);
    }
#endif
#ifdef PASS_COLOR
    // the colour of the shield nearest to this place (of the seed: a texel of shield)
    vec2 s = decode(texture2D(u_texture, v_texCoords));
    vec4 c = s.x < 0.0 ? texture2D(u_mask, v_texCoords) : texture2D(u_mask, (s + 0.5) / u_size);
    gl_FragColor = vec4(c.a > 0.01 ? c.rgb / c.a : vec3(0.0), 1.0);
#endif
#ifdef PASS_COPY
    gl_FragColor = texture2D(u_texture, v_texCoords);
#endif
#ifdef PASS_LIGHT
    // The light a shield gives the ground under it (a dark map), shaped as the shields are drawn: an even light all over
    // it, a little more along its rim, spilling a little way out. u_texture = the field, u_mask = the colours.
    vec4 f = texture2D(u_texture, v_texCoords);
    float depth = f.r * u_cap.x, outd = f.g * u_cap.y;
    // (the field stores at least one step of depth inside a shield)
    bool inside = f.r > 0.5 / 255.0;
    vec3 col = texture2D(u_mask, v_texCoords).rgb;
    if(u_mode < 0.5 || u_mode > 1.5){
        float x = inside ? -depth / 14.0 : outd / 10.0;
        float rim = exp(-x * x);
        float fill = inside ? 1.0 : exp(-outd / 9.0);
        float amount = clamp((0.32 * fill + 0.16 * rim) * u_strength, 0.0, 1.0);
        if(u_mode > 1.5){
            // light on light: the amounts a + b - ab, the colours mixed by how much each gives (the picture keeps its
            // colour as it is, not times the amount); where the shield gives none, exactly what was there
            vec4 was = texture2D(u_under, v_texCoords);
            float other = was.a * (1.0 - amount), a = amount + other;
            gl_FragColor = a > 0.0001 ? vec4((col * amount + was.rgb * other) / a, a) : was;
        }else{
            gl_FragColor = vec4(col, amount);
        }
    }else{
        // how near light is, for deepening the dark: all over the shield, and far around it (the round light it stood in
        // for counted out to almost three times its own reach)
        float v = inside ? 1.0 : 1.0 - smoothstep(0.0, u_cap.y, outd);
        v *= min(u_strength * 2.0, 1.0);
        gl_FragColor = vec4(v, v, v, v);
    }
#endif
}
