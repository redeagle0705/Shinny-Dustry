// The red of the outline picture (Silhouettes.java) worked out on the GPU: from every texel of a block's slot, how far
// towards the sun the block begins (0 on the block, 255 = it never does, else tiles * 24). The same walk the CPU did
// (Silhouettes.towardsSun), drawn one quad per slot whenever the sun moves - on the CPU it was done again for every
// slot and the whole picture uploaded at each step of the sun, a stall the maker saw as the shadows moving in jerks.
// Green, blue and alpha are copied from the picture as they are.
varying lowp vec4 v_color;        // r, g = the slot's lower left corner in tiles (/255); b = its size in tiles (/255)
uniform highp sampler2D u_base;   // the outline picture as the CPU made it
uniform highp vec2 u_sun;         // the direction towards the sun, length 1
uniform highp float u_size;       // texels across the whole picture

const float CELL = 16.0;          // texels per tile (Silhouettes.cell)
const float UNIT = 24.0;          // red: tiles * UNIT (Silhouettes.unit)

highp float coverAt(highp vec2 o, highp vec2 t){
    return texture2D(u_base, (o + t + 0.5) / u_size).g;
}

// how much the block covers at (x, y) of its slot: between the four nearest texel centres, kept inside the slot
// (Silhouettes.sample)
highp float sampleCover(highp vec2 o, highp float n, highp vec2 xy){
    highp vec2 f = clamp(xy - 0.5, 0.0, n - 1.0);
    highp vec2 i0 = floor(f);
    highp vec2 i1 = min(i0 + 1.0, n - 1.0);
    highp vec2 a = f - i0;
    highp float bottom = mix(coverAt(o, i0), coverAt(o, vec2(i1.x, i0.y)), a.x);
    highp float top = mix(coverAt(o, vec2(i0.x, i1.y)), coverAt(o, i1), a.x);
    return mix(bottom, top, a.y);
}

void main(){
    highp vec2 o = floor(v_color.rg * 255.0 + 0.5) * CELL;
    highp float n = floor(v_color.b * 255.0 + 0.5) * CELL;
    highp vec2 at = gl_FragCoord.xy;                  // this texel's centre in the picture
    highp vec4 base = texture2D(u_base, at / u_size);
    highp vec2 p = at - o;                            // in the slot
    highp float red = 255.0;
    if(base.g >= 0.5){
        red = 0.0;
    }else{
        highp float last = base.g;
        for(int k = 1; k < 512; k++){
            highp float s = float(k) * 0.5;
            highp vec2 q = p + u_sun * s;
            if(q.x < 0.0 || q.y < 0.0 || q.x > n || q.y > n) break;
            highp float now = sampleCover(o, n, q);
            if(now >= 0.5){
                // where between the last step and this one the half was passed
                highp float hit = s - 0.5 * (now - 0.5) / max(now - last, 0.001);
                red = min(floor(hit / CELL * UNIT + 0.5), 254.0);
                break;
            }
            last = now;
        }
    }
    gl_FragColor = vec4(red / 255.0, base.g, base.b, base.a);
}
