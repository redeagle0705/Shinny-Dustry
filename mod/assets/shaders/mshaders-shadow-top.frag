#define HIGHP

// Shadows ON blocks: a tall block shades the lower blocks next to it - a wall's shadow runs over the conveyor beside
// it instead of disappearing under it. (The game draws all block shadows before the blocks, so on its own every
// shadow lies under every block. mshaders-shadow.frag does the shadows on the ground.)
//
// Drawn over the whole screen right after the buildings, before turret heads and units. Only points that lie on a
// block are touched. The walk is the same as in mshaders-shadow.frag - every tile the line towards the light crosses,
// in order - with one difference: the point is not on the ground but on top of its own block, so another block only
// shades it by as much as it is TALLER. A block never shades itself or one of the same height.
//
// With PROP defined (ShadowFx.propShader) the same walk shades boulders instead: each boulder's own picture is drawn
// again right after the boulders, black, as dark as the shadow that falls on each of its pixels - so the shadow fits
// the boulder exactly, whatever its shape, and the ground around it is left to the ground pass. (Before, this pass
// shaded a round patch 0.42 of a tile wide: the boulder is drawn wider than that, and in a building's shadow its
// edge stayed lit - a pale ring.)
#ifdef PROP
uniform sampler2D u_texture;  // the boulder's picture (the sprite batch's texture)
uniform sampler2D u_mask;     // the game's shadow mask, one texel per tile, white = no shadow
#define MASK u_mask
varying vec2 v_world;         // this point in world units
varying vec4 v_color;         // red = the boulder's height / MAX_HEIGHT
#else
uniform sampler2D u_texture;  // the game's shadow mask, one texel per tile, white = no shadow
#define MASK u_texture
#endif
uniform sampler2D u_heights;  // one texel per tile, blue = block height, 1.0 = MAX_HEIGHT tiles (Occluders.java)

uniform vec2 u_campos;        // world position of the lower-left screen corner
uniform vec2 u_resolution;    // camera size in world units
uniform vec2 u_tile;          // size of one tile in texture coordinates (1 / map size)
uniform float u_length;       // shadow length of a block one tile tall, in tiles
uniform float u_strength;     // 1 = as dark as the built-in shadow under a block
uniform float u_soft;         // 0 = edges as sharp as the screen allows, 1 = soft and wide
uniform float u_pixel;        // size of one screen pixel in tiles
uniform float u_props;        // 1 when the boulders are shaded through their own pictures (PROP)
uniform float u_ao;           // ambient occlusion: the setting "shadows: ambient occlusion", 0 .. 2

uniform sampler2D u_fill;     // light of the lamps this frame, over the whole screen (quarter size)
uniform float u_filled;       // 1 when u_fill is bound
uniform vec2 u_screen;        // screen size in pixels
uniform float u_fillK;        // how strongly lamp light fills in a sun shadow

varying vec2 v_texCoords;

uniform vec2 u_sun;       // direction towards the sun on the ground, length 1 (the same for the shadows, the shading of normal-mapped blocks and the ground relief)
const float MAX_HEIGHT = 3.0;              // Heights.max
const int MAX_TILES = 48;

// (The same as in mshaders-shadow.frag.) Blocks that are not drawn as full squares - round or cut corners, dents, a picture smaller than its tiles.
// u_shapes (Occluders.java): one texel per tile, unfiltered. red, green = where the block's outline is in u_outlines
// (its slot, in tiles), blue = which tile of its block this is (x * 16 + y, from the lower left), alpha = size * 15 / 255.
// Alpha 0: a plain square, or no block.
// u_outlines (Silhouettes.java): the outlines, 16 texels per tile. green = how much the block covers there, blue = the
// same blurred, red = how far from there towards the sun the block begins (1.0 = never, else 255 / FAR tiles),
// alpha = how far from there the block's drawn outline is, in tiles (0 on the block, at most 1).
uniform sampler2D u_shapes;
uniform sampler2D u_outlines;
uniform float u_shaped;       // 1 when both are bound
const float CELLS = 64.0;     // u_outlines is this many tiles wide (Silhouettes.cells)
const float FAR = 24.0;       // Silhouettes.unit

// What u_outlines says at the point q of a block (in tiles from the block's lower left corner).
vec4 outlineAt(vec2 slot, float size, vec2 q){
    return texture2D(u_outlines, (slot + clamp(q, 0.04, size - 0.04)) / CELLS);
}

// How far from the point q, going along "light", the block begins, in tiles; 100 = it never does.
// Read where the line enters the block's tiles: from there on, the answer was worked out beforehand (red).
float toOutline(vec2 slot, float size, vec2 q, vec2 light){
    vec2 t1 = -q / light, t2 = (size - q) / light;
    vec2 lo = min(t1, t2), hi = max(t1, t2);
    float enter = max(max(lo.x, lo.y), 0.0);
    if(enter > min(hi.x, hi.y)) return 100.0;
    float far = outlineAt(slot, size, q + light * enter).r;
    return far > 0.98 ? 100.0 : enter + far * 255.0 / FAR;
}

// 1 when a block stands on that tile whose shadow reaches at least t tiles at the height "own".
float casts(vec2 cell, float t, float own){
    vec2 uv = (cell + 0.5) * u_tile;
    if((1.0 - texture2D(MASK, uv).r) / 0.71 < 0.05) return 0.0;
    return step(t, (texture2D(u_heights, uv).b * MAX_HEIGHT - own - 0.03) * u_length);
}

// Two blocks that touch have no edge between them (see mshaders-shadow.frag).
float joined(vec2 cell, vec2 toward, float t, float own){
    float j = 0.0;
    if(abs(toward.x) > 0.3) j = max(j, casts(cell + vec2(sign(toward.x), 0.0), t, own));
    if(abs(toward.y) > 0.3) j = max(j, casts(cell + vec2(0.0, sign(toward.y)), t, own));
    if(abs(toward.x) > 0.3 && abs(toward.y) > 0.3) j = max(j, casts(cell + sign(toward), t, own));
    return j;
}

void main(){
#ifdef PROP
    float sprite = texture2D(u_texture, v_texCoords).a;
    if(sprite < 0.01) discard;
    vec2 p = (v_world + 4.0) / 8.0;                                  // this point in tiles; tile n covers n .. n + 1
    vec2 cell = floor(p);
    float own = v_color.r * MAX_HEIGHT;                              // the boulder's height (it may hang over the next tile)
    // Where the picture hangs over a taller block on the next tile, that block is drawn over it (most boulders come
    // from the static cache, under the buildings): what shows there is the block, shaded by the pass below.
    if(texture2D(u_heights, (cell + 0.5) * u_tile).b * MAX_HEIGHT > own + 0.02) discard;
#else
    vec2 p = (v_texCoords * u_resolution + u_campos + 4.0) / 8.0;   // this point in tiles; tile n covers n .. n + 1
    vec2 cell = floor(p);
    float own = texture2D(u_heights, (cell + 0.5) * u_tile).b * MAX_HEIGHT;   // height of the block this point is on
    if(own < 0.01) discard;                                          // bare ground: done by the ground shadow
    // A boulder: shaded through its own picture (PROP, above), when that runs; else only the boulder itself, round
    // and smaller than its tile, not a square around it.
    float kind = texture2D(u_heights, (cell + 0.5) * u_tile).a;
    // (alpha 129: a plain boulder, Occluders)
    bool plainProp = kind * 255.0 > 128.5;
    if(kind > 0.40 && kind < 0.60 && ((u_props > 0.5 && plainProp) || length(p - (cell + 0.5)) > 0.42)) discard;
    // The same for a block that is not drawn as a full square: where it leaves its tiles empty the ground shows, and
    // the ground has its shadow already.
    if(u_shaped > 0.5){
        vec4 shape = texture2D(u_shapes, (cell + 0.5) * u_tile) * 255.0;
        if(shape.a > 7.0){
            float size = floor(shape.a / 15.0 + 0.5), where = floor(shape.b + 0.5);
            vec2 corner = cell - vec2(floor(where / 16.0), mod(where, 16.0));   // the block's lower left corner
            if(outlineAt(shape.rg, size, p - corner).g < 0.5) discard;
        }
    }
#endif

    float range = (MAX_HEIGHT - own) * u_length;                     // the longest shadow that can reach up here
    vec2 light = vec2(abs(u_sun.x) < 0.0001 ? 0.0001 : u_sun.x, abs(u_sun.y) < 0.0001 ? 0.0001 : u_sun.y);
    vec2 way = sign(light);
    vec2 crossing = abs(1.0 / light);
    vec2 next = (cell + max(way, 0.0) - p) / light;   // distance to the next border in x and in y
    float t = 0.0;
    vec2 across = vec2(-light.y, light.x);
    float halfWidth = 0.5 * (abs(across.x) + abs(across.y));

    float shade = 0.0;
    for(int i = 0; i < MAX_TILES; i++){
        vec2 uv = (cell + 0.5) * u_tile;
        float dark = (1.0 - texture2D(MASK, uv).r) / 0.71;
        if(dark > 0.05){
            // Only the part of that block that stands above this point's own block casts a shadow up here.
            // It has to be clearly taller (0.03 tiles): two readings of the same height can differ in the last digit,
            // and without the margin every block one tile tall shaded itself.
            float reach = (texture2D(u_heights, uv).b * MAX_HEIGHT - own - 0.03) * u_length;
            vec4 shape = u_shaped > 0.5 ? texture2D(u_shapes, uv) * 255.0 : vec4(0.0);
            if(shape.a > 7.0){
                // a taller block that is not drawn as a full square: the shadow of its outline (see mshaders-shadow.frag)
                if(reach > 0.0){
                    float size = floor(shape.a / 15.0 + 0.5), where = floor(shape.b + 0.5);
                    vec2 corner = cell - vec2(floor(where / 16.0), mod(where, 16.0));   // the block's lower left corner
                    float edge = clamp(max(u_pixel * 1.5, u_soft * (0.16 + 0.10 * t) + 0.012 * t), 0.001, 0.33);
                    float tip = mix(0.04, 0.30, u_soft), cover = 0.0;
                    for(int k = 0; k < 2; k++){
                        float far = toOutline(shape.rg, size, p - corner + across * edge * (k == 0 ? 0.35 : -0.35), light);
                        if(far < reach) cover += 0.5 * (1.0 - smoothstep(1.0 - tip, 1.0, far / reach)) * (1.0 - 0.45 * far * far / (reach * reach));
                    }
                    shade = max(shade, min(dark, 1.0) * cover);
                }
            }else if(i > 0 && t < reach){
                float rel = t / max(reach, 0.001);
                float lateral = dot(p - (cell + 0.5), across);
                float margin = halfWidth - abs(lateral);
                float edge = clamp(max(u_pixel * 1.5, u_soft * (0.16 + 0.10 * t) + 0.012 * t), 0.001, 0.33);
                float tip = mix(0.04, 0.30, u_soft);
                float side = smoothstep(0.0, edge, margin);
                if(side < 0.999) side = max(side, joined(cell, across * (lateral < 0.0 ? -1.0 : 1.0), t, own));
                float cover = side * (1.0 - smoothstep(1.0 - tip, 1.0, rel));
                shade = max(shade, min(dark, 1.0) * cover * (1.0 - 0.45 * rel * rel));
            }
        }
        if(next.x < next.y){
            t = next.x;
            next.x += crossing.x;
            cell.x += way.x;
        }else{
            t = next.y;
            next.y += crossing.y;
            cell.y += way.y;
        }
        if(t > range) break;
    }
    // Ambient occlusion between blocks: where a taller block stands right beside this one, the edge they share is
    // darker - less of the sky reaches into the corner - the more so the taller it is, fading out a little under half
    // a tile in ("ambient occlusion between the blocks too, for a proper sense of height"). Not from the sun: the same
    // by day and night and whichever way the light comes, as the dark rim the ground gets round each block.
    float occl = 0.0;
    if(u_ao > 0.001){
        vec2 home = floor(p);
        for(int dy = -1; dy <= 1; dy++){
            for(int dx = -1; dx <= 1; dx++){
                if(dx == 0 && dy == 0) continue;
                vec2 nb = home + vec2(float(dx), float(dy));
                vec2 nuv = (nb + 0.5) * u_tile;
                if((1.0 - texture2D(MASK, nuv).r) / 0.71 < 0.05) continue;
                float taller = texture2D(u_heights, nuv).b * MAX_HEIGHT - own - 0.05;
                if(taller <= 0.0) continue;
                // how far this point is from that tile (0 at the shared edge or corner)
                float d = length(p - clamp(p, nb, nb + 1.0));
                // A boulder is round and a little smaller than its tile: from its round edge. (As a square its corner
                // reached the conveyor beside it, and the darkness stopped in a straight line at the turret next to
                // that - "doesn't the fixed one show a line too?")
                float nkind = texture2D(u_heights, nuv).a;
                if(nkind > 0.40 && nkind < 0.60) d = max(length(p - (nb + 0.5)) - 0.45, 0.0);
                // A block not drawn as a full square darkens only where it really stands: the distance is measured to
                // its drawn outline (alpha of u_outlines), so the darkness fades out round a cut corner as it does along
                // a straight side. As a square, the empty cut corner of a launch pad and the open sides of a unit
                // factory threw a dark band where nothing stands ("the ambient occlusion looks odd at unit factories and
                // buildings with empty corners"). (Before, the cover was read a quarter of a tile inside the tile - at a
                // cut corner that is on the block, and the corner stayed dark: "can it follow the block's picture?")
                if(u_shaped > 0.5){
                    vec4 nshape = texture2D(u_shapes, nuv) * 255.0;
                    if(nshape.a > 7.0){
                        float nsize = floor(nshape.a / 15.0 + 0.5), nwhere = floor(nshape.b + 0.5);
                        vec2 ncorner = nb - vec2(floor(nwhere / 16.0), mod(nwhere, 16.0));
                        vec2 q = p - ncorner;
                        d = length(q - clamp(q, 0.0, nsize)) + outlineAt(nshape.rg, nsize, q).a;
                    }
                }
                occl = max(occl, (1.0 - smoothstep(0.0, 0.5, d)) * min(0.35 + taller * 0.45, 1.0));
            }
        }
        occl *= 0.5 * u_ao;
    }
    if(shade < 0.004 && occl < 0.004) discard;
    // Where a lamp shines, the sun is not the only light: its shadow takes away a smaller share of the light there.
    // (A lamp behind a block does not count - its light was already cut off when u_fill was made.)
    if(u_filled > 0.5){
        vec3 lamp = texture2D(u_fill, gl_FragCoord.xy / u_screen).rgb;
        shade /= 1.0 + max(lamp.r, max(lamp.g, lamp.b)) * u_fillK;
    }
    // (the larger of the two, as on the ground: mshaders-shadow.frag)
#ifdef PROP
    gl_FragColor = vec4(0.0, 0.0, 0.0, max(shade * u_strength, occl) * sprite);
#else
    // Paler than the sun shadow on the ground, and with a little of the blue of the sky: a gap one tile wide between
    // tall blocks lies in their shadow from edge to edge whichever way the sun stands, and a dark grey block in it was
    // all but black (a row of duos on both sides). Of now / -25% / -40% / -55% the maker chose -40%. The dark rim
    // between blocks (occl) is not from the sun and keeps its strength and its black.
    float sunny = shade * u_strength * 0.6;
    vec3 sky = vec3(0.12, 0.20, 0.42) * 0.32 * clamp((sunny - occl) / max(sunny, 0.001) + 0.5, 0.0, 1.0);
    gl_FragColor = vec4(sky, max(sunny, occl));
#endif
}
