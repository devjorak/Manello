#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif

uniform float mode;          // 0 the hand, 1 ink outline, 2 shadow
uniform vec3 tint[6];        // lit and shaded: the hand, the first and the second extra colour
uniform vec3 ink;
uniform vec4 finish;         // crisp steps, gloss, see-through, own light of the first extra colour
uniform float folds;          // 1 for hands with skin that folds
uniform float effect;        // 0 none, 1 neon, 2 stars, 3 rainbow
uniform float time;
uniform vec3 glow;           // colour of the lit keys
uniform vec4 lights[5];      // fingertips that press: place and strength
uniform vec2 fade;           // y where the forearm starts to fade, and where it is gone
uniform float strength;
uniform vec4 joints[9];      // where skin folds at rest: place and direction of the finger

varying vec3 vNormal;
varying vec3 vWorld;
varying vec3 vPlace;         // the spot on the hand itself, so that patterns move with it
varying float vPart;
varying float vOpen;

float random(vec2 p) {
    p = fract(p * vec2(0.1031, 0.1130));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}

vec3 rainbow(float t) {
    return 0.62 + 0.38 * cos(6.2832 * (t + vec3(0.0, 0.33, 0.67)));
}

void main() {
    float alpha = smoothstep(fade.y, fade.x, vWorld.y) * strength;
    if (mode > 1.5) {
        gl_FragColor = vec4(0.0, 0.0, 0.0, 0.165 * alpha * (1.0 - 0.6 * finish.z));
        return;
    }
    if (mode > 0.5) {
        vec3 line = effect > 2.5 ? rainbow(vPlace.y * 0.004 + vPlace.x * 0.004 - time * 0.12) : ink;
        gl_FragColor = vec4(line * alpha, alpha);
        return;
    }
    vec3 n = normalize(vNormal);
    float light = dot(n, normalize(vec3(-0.38, -0.12, 0.92)));
    // Two soft steps, like a drawing, with a little roundness kept inside each.
    float tone = 0.62 * smoothstep(0.30, 0.50, light) + 0.26 * smoothstep(0.66, 0.90, light) + 0.12 * light;
    // Skin is softer: light runs into shade without a step.
    float skin = (1.0 - finish.x) * step(effect, 0.5) * step(finish.y, 0.1);
    tone = mix(tone, smoothstep(0.02, 0.97, light), 0.72 * skin);
    // Fingertips that reach down into the keys get less light than the back of the hand.
    // Only near the keys. The arm in front of them stays as bright when it sinks.
    float close = (1.0 - smoothstep(-6.0, 42.0, vWorld.z)) * smoothstep(-45.0, 15.0, vWorld.y);
    float depth = 1.0 - 0.17 * close;
    tone *= mix(0.55, 1.0, smoothstep(0.15, 0.75, vOpen)) * depth;
    // Anime paint has one clean edge between light and shade.
    float flat_ = smoothstep(0.50, 0.53, light * mix(0.8, 1.0, smoothstep(0.1, 0.5, vOpen)));
    tone = mix(tone, flat_ * 0.92 + 0.08 * depth, finish.x);

    vec3 base = mix(tint[1], tint[0], tone);
    vec3 first = mix(tint[3], tint[2], tone);
    vec3 second = mix(tint[5], tint[4], tone);
    float isFirst = smoothstep(0.4, 0.6, vPart);
    float isSecond = smoothstep(0.4, 0.6, -vPart);
    if (effect > 1.5 && effect < 2.5) {
        // A night sky inside the hand.
        float cloud = 0.5 + 0.5 * sin(vPlace.x * 0.045 + 2.0 * sin(vPlace.y * 0.022 + time * 0.25)) * sin(vPlace.y * 0.035 - time * 0.15);
        base = mix(base, tint[2], cloud * 0.55);
        vec2 cell = floor(vPlace.xy / 5.5);
        vec2 at = (fract(vPlace.xy / 5.5) - 0.5) * 5.5 - 1.6 * (vec2(random(cell), random(cell + 7.0)) - 0.5);
        float r = random(cell + 19.0);
        float star = step(0.62, r) * (0.55 + 0.45 * sin(time * (1.0 + 3.0 * r) + 40.0 * r));
        base += vec3(star * smoothstep(0.75, 0.25, length(at)));
    }
    if (effect > 2.5) base = mix(base, rainbow(vPlace.y * 0.004 + vPlace.x * 0.004 - time * 0.12) * (0.45 + 0.55 * tone), 0.85);
    // Blood shows a little more at the joints and tips.
    base = mix(base, base * vec3(1.0, 0.90, 0.88), (1.0 - smoothstep(4.0, 34.0, vWorld.z)) * smoothstep(-45.0, 15.0, vWorld.y) * (1.0 - finish.x) * step(effect, 0.5));
    // Where light meets shade, it glows red through the skin. A faint sheen lies on top.
    base += vec3(0.30, 0.0, -0.04) * clamp(tint[0].r - tint[0].b + 0.05, 0.0, 0.22) * 4.0 * tone * (1.0 - tone) * skin * (0.35 + base.r);
    // Fine folds over the joints of the fingers.
    float fold = 0.0;
    for (int i = 0; i < 9; i++) {
        vec2 d = vPlace.xy - joints[i].xy;
        float across = dot(d, vec2(-joints[i].w, joints[i].z));
        float along = dot(d, joints[i].zw) - across * across * 0.035;
        float reach = 1.0 - smoothstep(2.0, 6.5, abs(across));
        vec3 lines = vec3(along + 2.1, along, along - 1.9);
        lines = exp(-lines * lines * 7.0) * vec3(0.7, 1.0, 0.6);
        fold += (lines.x + lines.y + lines.z) * reach;
    }
    base = mix(base, tint[1], min(fold, 1.0) * 0.34 * skin * folds * smoothstep(0.2, 0.7, light));
    vec3 c = mix(mix(base, first, isFirst), second, isSecond);
    float shine = dot(n, normalize(vec3(-0.25, 0.35, 0.90)));
    // Rings and irons on skin mirror a room of light and dark.
    float mirrored = isSecond * folds * step(effect, 0.5);
    c = mix(c, tint[4] * (0.38 + 0.85 * smoothstep(-0.7, 1.0, sin(n.x * 5.0 + n.y * 3.5 + 1.2))) + 0.55 * smoothstep(0.86, 0.99, dot(n, normalize(vec3(-0.45, 0.1, 0.88)))), mirrored * 0.8);
    // Nails always shine a little. Metal and glass do everywhere.
    c += vec3(0.075, 0.07, 0.065) * smoothstep(0.72, 1.0, shine) * skin * (1.0 - isFirst);
    c += vec3(0.24) * smoothstep(0.88, 0.99, shine) * max(isFirst * 0.9 * (1.0 - finish.w), 0.0);
    c += vec3(finish.y) * (0.85 * smoothstep(0.93, 0.99, shine) + 0.30 * smoothstep(0.55, 0.62, n.x) * smoothstep(0.95, 0.80, n.x));
    float edge = 1.0 - clamp(n.z, 0.0, 1.0);
    if (effect > 0.5 && effect < 1.5) c = c * 0.55 + tint[2] * (0.12 + 1.25 * edge * edge);
    c = mix(c, tint[2] * (0.88 + 0.12 * sin(time * 2.5)), isFirst * finish.w);
    for (int i = 0; i < 5; i++) {
        vec3 d = vWorld - lights[i].xyz;
        c += glow * lights[i].w * 0.55 * exp(-dot(d, d) / 260.0);
    }
    alpha *= mix(1.0, 0.30 + 0.60 * edge + 0.35 * smoothstep(0.93, 0.99, shine), finish.z);
    gl_FragColor = vec4(min(c, vec3(1.0)) * alpha, alpha);
}
