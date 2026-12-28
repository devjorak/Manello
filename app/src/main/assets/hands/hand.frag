precision mediump float;

uniform float mode;          // 0 skin, 1 ink outline, 2 shadow
uniform vec3 glow;           // colour of the lit keys
uniform vec4 lights[5];      // fingertips that press: place and strength
uniform vec2 fade;           // y where the forearm starts to fade, and where it is gone
uniform float strength;

varying vec3 vNormal;
varying vec3 vWorld;
varying float vNail;
varying float vOpen;

void main() {
    float alpha = smoothstep(fade.y, fade.x, vWorld.y) * strength;
    if (mode > 1.5) {
        gl_FragColor = vec4(0.0, 0.0, 0.0, 0.42 * alpha);
        return;
    }
    if (mode > 0.5) {
        gl_FragColor = vec4(vec3(0.25, 0.15, 0.14) * alpha, alpha);
        return;
    }
    vec3 n = normalize(vNormal);
    float light = dot(n, normalize(vec3(-0.38, -0.12, 0.92)));
    // Two soft steps, like a drawing, with a little roundness kept inside each.
    float tone = 0.62 * smoothstep(0.30, 0.50, light) + 0.26 * smoothstep(0.66, 0.90, light) + 0.12 * light;
    tone *= mix(0.55, 1.0, smoothstep(0.15, 0.75, vOpen));
    // Fingertips that reach down into the keys get less light than the back of the hand.
    tone *= mix(0.72, 1.0, smoothstep(-6.0, 42.0, vWorld.z));
    vec3 dark = vec3(0.70, 0.46, 0.40);
    vec3 skin = mix(dark, vec3(1.0, 0.90, 0.80), tone);
    // Blood shows a little more at the joints and tips.
    skin = mix(skin, skin * vec3(1.0, 0.90, 0.88), 1.0 - smoothstep(4.0, 34.0, vWorld.z));
    vec3 nail = mix(vec3(0.80, 0.55, 0.53), vec3(1.0, 0.86, 0.84), tone);
    nail += vec3(0.35) * smoothstep(0.90, 0.97, dot(n, normalize(vec3(-0.25, 0.35, 0.90))));
    vec3 c = mix(skin, nail, smoothstep(0.4, 0.6, vNail));
    for (int i = 0; i < 5; i++) {
        vec3 d = vWorld - lights[i].xyz;
        c += glow * lights[i].w * 0.55 * exp(-dot(d, d) / 260.0);
    }
    gl_FragColor = vec4(min(c, vec3(1.0)) * alpha, alpha);
}
