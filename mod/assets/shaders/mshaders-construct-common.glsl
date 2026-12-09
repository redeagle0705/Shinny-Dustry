// Construction look shared by blocks and units (ConstructFx): printed below the line, blueprint above it.
uniform float u_frame;   // 1: only a dim frame is printed, the coloured pieces are dropped on by Assembly.java
uniform float u_rimonly; // 1: of the blueprint only its dashed outline (Assembly: over pieces already landed)

const vec3 HOT = vec3(1.0, 0.97, 0.88);
const vec3 EMBER = vec3(0.95, 0.42, 0.10);
const vec3 EMBER_RED = vec3(0.60, 0.08, 0.06);
const vec3 SHADE = vec3(0.10, 0.10, 0.12);

float hash(vec2 p){ return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
float luma(vec3 c){ return dot(c, vec3(0.299, 0.587, 0.114)); }

// opaque and inside this sprite's atlas box (neighbouring sprites never leak in)
float solid(vec2 t){
    if(t.x < u_uv.x || t.y < u_uv.y || t.x > u_uv2.x || t.y > u_uv2.y) return 0.0;
    return step(0.1, texture2D(u_texture, t).a);
}
// 1 when any of 8 taps r texels away is empty
float ring(vec2 t, vec2 px, float r){
    vec2 a = vec2(r, 0.0) * px, b = vec2(0.0, r) * px, c = vec2(r, r) * px, e = vec2(r, -r) * px;
    return 1.0 - solid(t + a) * solid(t - a) * solid(t + b) * solid(t - b)
               * solid(t + c) * solid(t - c) * solid(t + e) * solid(t - e);
}
// inner panel lines: luminance jump to a 1-texel neighbour
float seam(vec2 t, vec2 px, float l){
    float s = max(abs(l - luma(texture2D(u_texture, t + vec2(px.x, 0.0)).rgb)),
                  abs(l - luma(texture2D(u_texture, t + vec2(0.0, px.y)).rgb)));
    s = max(s, max(abs(l - luma(texture2D(u_texture, t - vec2(px.x, 0.0)).rgb)),
                   abs(l - luma(texture2D(u_texture, t - vec2(0.0, px.y)).rgb))));
    return step(0.18, s);
}
// straight-alpha "src over dst"
vec4 over(vec4 d, vec3 c, float a){
    float oa = a + d.a * (1.0 - a);
    return vec4((c * a + d.rgb * d.a * (1.0 - a)) / max(oa, 0.0001), oa);
}
vec3 ramp(float x, vec3 acc, float dec){
    vec3 low = mix(EMBER, EMBER_RED, dec);
    return x < 0.5 ? mix(low, acc, x * 2.0) : mix(acc, HOT, x * 2.0 - 1.0);
}

// t texcoord, px 1/texsize, tc texels from region corner, h texels above the start edge, w texels along the line,
// H sprite length along the build direction, prog 0..1, acc work colour, dec 0 build..1 break,
// heatK hot-band strength, bpA blueprint alpha, dashT/hatchT clocks in ticks, scanP scan period,
// band = (fraction of H, max texels), stria = stripe spacing in texels
vec4 construct(vec2 t, vec2 px, vec2 tc, float h, float w, float H, float prog, vec3 acc, float dec,
               float heatK, float bpA, float dashT, float hatchT, float scanP, vec2 band, float stria){
    vec4 base = texture2D(u_texture, t);
    float L = prog * H;
    float rag = (hash(vec2(floor(w / 2.0), 7.0)) - 0.5) * 1.5 * clamp(min(L, H - L) * 0.5, 0.0, 1.0);
    float Lf = L + rag;
    float fade = 1.0 - smoothstep(0.94, 1.0, prog) * (1.0 - dec);   // cool off at the end of a build

    if(h < Lf){                                                      // printed
        float B = clamp(band.x * H, 4.0, band.y);
        float k = clamp((Lf - h) / B, 0.0, 1.0);
        float heat = (1.0 - k) * (1.0 - k) * heatK * fade;
        heat *= 0.8 + 0.4 * hash(floor(tc / 2.0) + floor(u_gtime / 4.0));
        vec3 col = base.rgb * (1.0 - 0.07 * step(mod(h, stria), 1.0) * (1.0 - prog));
        col = mix(col, vec3(luma(base.rgb)) * 0.36 + acc * 0.05, u_frame);
        col = mix(col * (1.0 - 0.4 * heat), ramp(clamp(heat, 0.0, 1.0), acc, dec), smoothstep(0.05, 0.6, heat));
        col = mix(col, mix(HOT, vec3(1.0, 0.55, 0.5), dec), 0.75 * step(Lf - 1.5, h) * heatK * fade);
        return vec4(col, base.a);
    }
    if(base.a < 0.1) return vec4(0.0);

    float above = h - Lf;                                            // blueprint
    float near = 1.0 - clamp(above / max(H * 0.5, 8.0), 0.0, 1.0);
    float dir = 1.0 - 2.0 * dec;
    vec4 o = vec4(SHADE, 0.30 * (1.0 - u_rimonly));
    float fill = 1.0 - u_rimonly;
    o = over(o, acc, fill * (0.06 + 0.12 * near) * step(mod(h - dir * hatchT / 9.0, 4.0), 1.0));
    o = over(o, acc, fill * 0.25 * seam(t, px, luma(base.rgb)));
    float sp = fract(u_gtime / scanP);
    float sy = Lf + (H - Lf) * mix(sp, 1.0 - sp, dec);
    o = over(o, mix(acc, HOT, 0.5), fill * 0.45 * (1.0 - smoothstep(0.0, 2.0, abs(h - sy))));
    o = over(o, acc, fill * 0.45 * (1.0 - clamp(above / 3.0, 0.0, 1.0)));
    float rim = ring(t, px, 1.5);
    float edge = ring(t, px, 3.5);
    float dash = step(mod(dashT / 1.5 + tc.x + tc.y, 12.0), 8.0);
    o = over(o, acc, 0.9 * edge * (1.0 - rim) * dash);
    o = over(o, vec3(0.0), 0.5 * rim);
    o.a *= bpA;
    if(dec > 0.5 && above < 3.0 && hash(floor(tc) + floor(u_gtime / 4.0)) > above / 3.0) o = vec4(1.0, 0.45, 0.3, 1.0);
    return o;
}
