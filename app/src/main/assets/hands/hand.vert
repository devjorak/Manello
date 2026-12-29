// Bends the hand with its bones and shows it from above.
attribute vec3 position;
attribute vec4 normalPart;    // the normal, and which colour: 1 first extra, -1 second extra
attribute vec4 bone;
attribute vec4 weight;
attribute float openness;

uniform vec4 bones[48];      // 16 bones, three rows each
uniform vec4 view;           // left edge, front edge (y) in millimetres, then scale to clip space
uniform float lift;          // how much height shows as a shift up the screen
uniform float mirror;        // -1 for the left hand
uniform float outline;       // millimetres to grow along the normal
uniform float shadow;        // above 0 flattens the hand onto the keys. Each softer layer lies on the one before

varying vec3 vNormal;
varying vec3 vWorld;
varying vec3 vPlace;
varying float vPart;
varying float vOpen;

void main() {
    vec4 p = vec4(position, 1.0);
    vec3 n = normalPart.xyz;
    vec3 w = vec3(0.0);
    vec3 m = vec3(0.0);
    for (int i = 0; i < 4; i++) {
        int b = int(bone[i] + 0.5) * 3;
        w += weight[i] * vec3(dot(bones[b], p), dot(bones[b + 1], p), dot(bones[b + 2], p));
        m += weight[i] * vec3(dot(bones[b].xyz, n), dot(bones[b + 1].xyz, n), dot(bones[b + 2].xyz, n));
    }
    m = normalize(m);
    w += m * outline;
    float below = 0.0;           // a pressed key sinks, and the fingertip on it must not vanish under the shadow
    if (shadow > 0.5) {
        // Light from the front left throws the shadow back and to the right.
        w.x += mirror * w.z * 0.30;
        w.y += w.z * 0.34;
        w.z = (shadow - 1.0) * 0.6;
        below = 16.0;
    }
    vPlace = position;
    vWorld = w;
    vNormal = vec3(m.x * mirror, m.yz);
    vPart = normalPart.w;
    vOpen = openness;
    float y = w.y + w.z * lift;
    gl_Position = vec4((w.x * mirror - view.x) * view.z - 1.0, (y - view.y) * view.w - 1.0, (below - w.z) / 200.0, 1.0);
}
