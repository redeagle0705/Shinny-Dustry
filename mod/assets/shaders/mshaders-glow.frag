// What the bullet and effect layers added to the world image: the copy taken right after them (u_texture) minus the copy
// taken right before them (u_before). Shots, beams, explosions and their bloom, with whatever lies under them removed.
// Alpha: how much of the pixel a bright shot covers, read from the game's bloom buffer (u_shots: the shots and effects
// alone, drawn on nothing before they are bloomed). Over pale ground - ice, snow - a white flame adds little to what was
// there and looked like bloom by its colour alone; its cover tells it apart (the maker: the sublimate's flame at night
// still showed the ground through it on ice).
uniform sampler2D u_texture;
uniform sampler2D u_before;
uniform sampler2D u_shots;
uniform float u_hasShots;     // 1 when u_shots is this frame's bloom buffer

varying vec2 v_texCoords;

void main(){
    vec3 added = texture2D(u_texture, v_texCoords).rgb - texture2D(u_before, v_texCoords).rgb;
    float cover = 0.0;
    if(u_hasShots > 0.5){
        vec4 s = texture2D(u_shots, v_texCoords);
        // the shot's own colour (drawn on nothing, the buffer holds colour * cover): only bright ones are light -
        // grey smoke and dust are not
        vec3 own = s.rgb / max(s.a, 0.004);
        cover = clamp(s.a, 0.0, 1.0) * smoothstep(0.80, 0.97, max(own.r, max(own.g, own.b)));
    }
    gl_FragColor = vec4(max(added, vec3(0.0)), cover);
}
