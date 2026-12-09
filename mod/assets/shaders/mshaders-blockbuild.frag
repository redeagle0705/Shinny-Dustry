#define HIGHP
uniform sampler2D u_texture;
uniform vec2 u_texsize;
uniform vec2 u_uv;
uniform vec2 u_uv2;
uniform float u_progress;
uniform float u_time;      // game: Time.time (ConstructBuild) or the block's own clock - drives the dashes, like vanilla
uniform float u_alpha;
uniform float u_gtime;     // Time.time % 2520, always moving
uniform float u_upsign;    // 1, or -1 if some render target flips y
uniform float u_strength;  // 0..1 heat look

varying vec4 v_color;
varying vec2 v_texCoords;

#include "mshaders-construct-common.glsl"

void main(){
    vec2 px = 1.0 / u_texsize;
    vec2 size = (u_uv2 - u_uv) * u_texsize;
    vec2 tc = (v_texCoords - u_uv) * u_texsize;
    vec2 d = dFdy(tc) * u_upsign;                       // texel change going up the screen = world up (camera never rotates)
    vec2 up = abs(d.x) > abs(d.y) ? vec2(sign(d.x), 0.0) : vec2(0.0, sign(d.y));
    if(abs(d.x) + abs(d.y) < 1e-6) up = vec2(0.0, -1.0);
    vec2 across = vec2(abs(up.y), abs(up.x));
    float H = abs(dot(size, up));
    float h = dot(tc / size - 0.5, up) * H + 0.5 * H;   // texels above the world bottom of the footprint
    float dec = clamp((0.83 - v_color.g) * 2.0, 0.0, 1.0); // Pal.accent g .83 -> Pal.remove g .33
    vec4 o = construct(v_texCoords, px, tc, h, dot(tc, across), H, clamp(u_progress, 0.0, 1.0), v_color.rgb, dec,
                       u_strength, v_color.a, u_time, u_gtime, 90.0, vec2(0.12, 12.0), 4.0);
    gl_FragColor = o * vec4(1.0, 1.0, 1.0, u_alpha);
}
