#define HIGHP

// Motion blur (MotionBlur.java): each pixel is the average of the world picture along the way that part of the screen
// moves over the shutter - from half the way back to half the way on. The way is the view's (u_view: how a still point
// of the ground moves as the view moves and zooms), or, where a unit or a shot moving in the world is, its own, from
// the picture of moves (u_moves: red and green = the way in pixels, 0.5 = none; alpha = how much of the pixel it covers).
uniform sampler2D u_texture;   // the world
uniform sampler2D u_moves;     // half size
uniform float u_hasMoves;      // 0: u_moves is not this frame's (nothing in the world moves enough)
uniform vec3 u_view;           // xy: the way of the ground as a share of the screen; z: out from the middle, per share of the distance
uniform vec2 u_screen;         // in pixels
uniform float u_most;          // the longest way, in pixels (and what the picture of moves counts as 1)

varying vec2 v_texCoords;

const int SAMPLES = 16;

void main(){
    vec2 uv = v_texCoords;
    vec2 px = (u_view.xy + (uv - 0.5) * u_view.z) * u_screen;
    if(u_hasMoves > 0.5){
        vec4 m = texture2D(u_moves, uv);
        // (the picture is cleared to 0.5 = no way, so at the soft rim of a stroke red and green already hold the way
        // times its cover: added to what the view leaves, not mixed in again)
        px = px * (1.0 - m.a) + (m.rg - 0.5) * 2.0 * u_most;
    }
    float len = length(px);
    if(len < 0.75){
        gl_FragColor = texture2D(u_texture, uv);
        return;
    }
    if(len > u_most){
        px *= u_most / len;
        len = u_most;
    }
    // one sample every three pixels or so of the way, at least four; started a little further on at each pixel (a
    // pattern that changes from pixel to pixel) so the samples blend into a smear, not into a few copies side by side
    float n = clamp(ceil(len / 3.0), 4.0, float(SAMPLES));
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    vec2 way = px / u_screen;
    vec4 sum = vec4(0.0);
    for(int i = 0; i < SAMPLES; i++){
        if(float(i) >= n) break;
        float t = (float(i) + jitter) / n - 0.5;
        sum += texture2D(u_texture, uv + way * t);
    }
    gl_FragColor = sum / n;
}
