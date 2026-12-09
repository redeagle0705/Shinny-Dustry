#define HIGHP
uniform sampler2D u_texture;
uniform float u_time;      // game: -factoryTime/20 (freezes when starved) - drives the hatch
uniform float u_progress;
uniform vec4 u_color;      // rgb work colour (accent / remove), a = speedScl / warmup
uniform vec2 u_uv;
uniform vec2 u_uv2;
uniform vec2 u_texsize;
uniform float u_gtime;
uniform float u_strength;

varying vec4 v_color;
varying vec2 v_texCoords;

#include "mshaders-construct-common.glsl"

void main(){
    vec2 px = 1.0 / u_texsize;
    vec2 size = (u_uv2 - u_uv) * u_texsize;
    vec2 tc = (v_texCoords - u_uv) * u_texsize;
    float H = size.y;
    float h = H - tc.y;                                   // region.v = image top, units face image-up: tail first, nose last
    float speed = clamp(u_color.a, 0.0, 1.0);
    float dec = clamp((0.83 - u_color.g) * 2.0, 0.0, 1.0);
    float heatK = mix(0.2, 1.0, speed) * u_strength;      // starved factory = cold band
    float bpA = mix(0.35, 1.0, smoothstep(0.2, 0.6, speed));
    vec4 o = construct(v_texCoords, px, tc, h, tc.x, H, clamp(u_progress, 0.0, 1.0), u_color.rgb, dec,
                       heatK, bpA, u_gtime, -u_time * 20.0, 70.0, vec2(0.10, 14.0), 3.0);
    gl_FragColor = o * v_color;
}
