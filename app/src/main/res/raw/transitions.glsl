// Hazır geçişler. "//! AD" satırı TransitionType adıyla eşleşen gövdeyi başlatır.
// Her gövde: p = 0 iken tam olarak from(uv), p = 1 iken tam olarak to(uv) vermelidir.
// uv sol alttan başlar. Renkler alfa ile önceden çarpılmıştır.

//! COMMON
#version 300 es
precision highp float;
uniform sampler2D uFrom;
uniform sampler2D uTo;
uniform float uProgress;
uniform vec2 uSize;
in vec2 vUv;
out vec4 outColor;

const float PI = 3.14159265359;

vec4 from(vec2 uv) { return texture(uFrom, uv); }
vec4 to(vec2 uv) { return texture(uTo, uv); }
bool inside(vec2 uv) { return all(greaterThanEqual(uv, vec2(0.0))) && all(lessThanEqual(uv, vec2(1.0))); }
vec2 mirrored(vec2 uv) { return 1.0 - abs(1.0 - mod(uv, 2.0)); }
float ease(float p) { return p * p * (3.0 - 2.0 * p); }
float bump(float p) { return p <= 0.0 || p >= 1.0 ? 0.0 : sin(PI * p); }
float hash(vec2 v) { return fract(sin(dot(v, vec2(12.9898, 78.233))) * 43758.5453); }
vec2 aspect() { return vec2(uSize.x / uSize.y, 1.0); }

// s = 0 olan yer ilk, s = 1 olan yer son açılır; w yumuşak kenarın genişliğidir.
vec4 reveal(vec2 uv, float s, float w, float p) {
    float m = clamp((p * (1.0 + w) - s) / w, 0.0, 1.0);
    return mix(from(uv), to(uv), m);
}
vec4 slide(vec2 uv, vec2 dir, float p) {
    vec2 b = uv + dir * (1.0 - ease(p));
    return inside(b) ? to(b) : from(uv);
}
vec4 push(vec2 uv, vec2 dir, float p) {
    vec2 a = uv - dir * ease(p);
    return inside(a) ? from(a) : to(a + dir);
}
vec4 strip(vec2 uv, float dir) {
    if (dir > 0.0) return uv.x < 1.0 ? from(uv) : to(uv - vec2(1.0, 0.0));
    return uv.x > 0.0 ? from(uv) : to(uv + vec2(1.0, 0.0));
}
vec4 whip(vec2 uv, float dir, float p) {
    float shift = ease(ease(p)) * dir;
    float speed = bump(p);
    if (speed == 0.0) return strip(uv + vec2(shift, 0.0), dir);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < 16; i++) {
        float x = uv.x + shift + (float(i) - 7.5) / 16.0 * 0.22 * speed * speed;
        x = dir > 0.0 ? clamp(x, 0.0, 2.0) : clamp(x, -1.0, 1.0);
        sum += strip(vec2(x, uv.y), dir);
    }
    return sum / 16.0;
}

//! CROSSFADE
vec4 transition(vec2 uv, float p) { return mix(from(uv), to(uv), p); }

//! FADE_BLACK
vec4 transition(vec2 uv, float p) {
    vec4 c = p < 0.5 ? from(uv) : to(uv);
    return vec4(c.rgb * abs(1.0 - 2.0 * p), c.a);
}

//! FADE_WHITE
vec4 transition(vec2 uv, float p) {
    vec4 c = p < 0.5 ? from(uv) : to(uv);
    return vec4(mix(vec3(c.a), c.rgb, abs(1.0 - 2.0 * p)), c.a);
}

//! SLIDE_LEFT
vec4 transition(vec2 uv, float p) { return slide(uv, vec2(-1.0, 0.0), p); }

//! SLIDE_RIGHT
vec4 transition(vec2 uv, float p) { return slide(uv, vec2(1.0, 0.0), p); }

//! SLIDE_UP
vec4 transition(vec2 uv, float p) { return slide(uv, vec2(0.0, 1.0), p); }

//! SLIDE_DOWN
vec4 transition(vec2 uv, float p) { return slide(uv, vec2(0.0, -1.0), p); }

//! PUSH_LEFT
vec4 transition(vec2 uv, float p) { return push(uv, vec2(-1.0, 0.0), p); }

//! PUSH_RIGHT
vec4 transition(vec2 uv, float p) { return push(uv, vec2(1.0, 0.0), p); }

//! PUSH_UP
vec4 transition(vec2 uv, float p) { return push(uv, vec2(0.0, 1.0), p); }

//! PUSH_DOWN
vec4 transition(vec2 uv, float p) { return push(uv, vec2(0.0, -1.0), p); }

//! WIPE_LEFT
vec4 transition(vec2 uv, float p) { return reveal(uv, 1.0 - uv.x, 0.04, p); }

//! WIPE_RIGHT
vec4 transition(vec2 uv, float p) { return reveal(uv, uv.x, 0.04, p); }

//! WIPE_UP
vec4 transition(vec2 uv, float p) { return reveal(uv, uv.y, 0.04, p); }

//! WIPE_DOWN
vec4 transition(vec2 uv, float p) { return reveal(uv, 1.0 - uv.y, 0.04, p); }

//! WIPE_DIAGONAL
vec4 transition(vec2 uv, float p) { return reveal(uv, (uv.x + 1.0 - uv.y) * 0.5, 0.04, p); }

//! CIRCLE_OPEN
vec4 transition(vec2 uv, float p) {
    vec2 d = (uv - 0.5) * aspect();
    return reveal(uv, length(d) / length(0.5 * aspect()), 0.02, ease(p));
}

//! CIRCLE_CLOSE
vec4 transition(vec2 uv, float p) {
    vec2 d = (uv - 0.5) * aspect();
    return reveal(uv, 1.0 - length(d) / length(0.5 * aspect()), 0.02, ease(p));
}

//! CLOCK
vec4 transition(vec2 uv, float p) {
    vec2 d = (uv - 0.5) * aspect();
    return reveal(uv, fract(atan(d.x, d.y) / (2.0 * PI)), 0.01, p);
}

//! BLINDS
vec4 transition(vec2 uv, float p) { return reveal(uv, fract((1.0 - uv.y) * 9.0), 0.08, p); }

//! DOORS
vec4 transition(vec2 uv, float p) {
    float side = uv.x < 0.5 ? 1.0 : -1.0;
    vec2 a = uv + vec2(side * 0.5 * ease(p), 0.0);
    return (a.x - 0.5) * side < 0.0 || p <= 0.0 ? from(a) : to(uv);
}

//! CHECKER
vec4 transition(vec2 uv, float p) {
    vec2 cell = uv * 6.0 * aspect();
    float odd = mod(floor(cell.x) + floor(cell.y), 2.0);
    return reveal(uv, (odd + fract(cell.x)) * 0.5, 0.03, p);
}

//! ZOOM_IN
vec4 transition(vec2 uv, float p) {
    float e = ease(p);
    vec2 a = (uv - 0.5) / (1.0 + 1.5 * e) + 0.5;
    vec2 b = (uv - 0.5) / mix(0.4, 1.0, e) + 0.5;
    float m = p >= 1.0 ? 1.0 : smoothstep(0.15, 0.75, p);
    vec4 back = from(a);
    return inside(b) ? mix(back, to(b), m) : back;
}

//! ZOOM_OUT
vec4 transition(vec2 uv, float p) {
    float e = ease(p);
    vec2 a = (uv - 0.5) / mix(1.0, 0.4, e) + 0.5;
    vec2 b = (uv - 0.5) / mix(2.5, 1.0, e) + 0.5;
    float m = smoothstep(0.25, 0.85, p);
    vec4 back = to(b);
    return inside(a) ? mix(from(a), back, m) : back;
}

//! SPIN
vec2 turned(vec2 uv, float angle, float zoom) {
    vec2 d = (uv - 0.5) * aspect() / zoom;
    float s = sin(angle);
    float c = cos(angle);
    return mirrored(vec2(c * d.x - s * d.y, s * d.x + c * d.y) / aspect() + 0.5);
}
vec4 transition(vec2 uv, float p) {
    if (p <= 0.0) return from(uv);
    if (p >= 1.0) return to(uv);
    float e = ease(p);
    float zoom = 1.0 + 0.6 * bump(p);
    return mix(from(turned(uv, e * PI, zoom)), to(turned(uv, (e - 1.0) * PI, zoom)), smoothstep(0.35, 0.65, p));
}

//! WHIP_LEFT
vec4 transition(vec2 uv, float p) { return whip(uv, 1.0, p); }

//! WHIP_RIGHT
vec4 transition(vec2 uv, float p) { return whip(uv, -1.0, p); }

//! BLUR
vec4 transition(vec2 uv, float p) {
    float m = smoothstep(0.25, 0.75, p);
    float radius = 0.06 * bump(p);
    if (radius == 0.0) return mix(from(uv), to(uv), m);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < 32; i++) {
        float r = sqrt((float(i) + 0.5) / 32.0) * radius;
        float t = float(i) * 2.39996323;
        vec2 at = clamp(uv + vec2(cos(t), sin(t)) * r / aspect(), 0.0, 1.0);
        sum += mix(from(at), to(at), m);
    }
    return sum / 32.0;
}

//! PIXELATE
vec4 transition(vec2 uv, float p) {
    float size = floor(1.0 + uSize.y * 0.09 * bump(p));
    vec2 at = size <= 1.0 ? uv : min((floor(uv * uSize / size) + 0.5) * size / uSize, 1.0);
    return mix(from(at), to(at), smoothstep(0.35, 0.65, p));
}

//! GLITCH
vec4 pick(vec2 uv, float p, float h) { return h < p ? to(uv) : from(uv); }
vec4 transition(vec2 uv, float p) {
    float power = bump(p);
    if (power == 0.0) return p < 0.5 ? from(uv) : to(uv);
    float tick = floor(p * 14.0);
    float band = floor(uv.y * (6.0 + 22.0 * hash(vec2(tick, 3.0))));
    float jump = (hash(vec2(band, tick)) - 0.5) * 0.35 * power * step(0.45, hash(vec2(band, tick + 7.0)));
    float split = 0.018 * power;
    float h = hash(vec2(band, tick * 0.5 + 11.0));
    vec2 at = vec2(clamp(uv.x + jump, 0.0, 1.0), uv.y);
    vec4 mid = pick(at, p, h);
    float red = pick(vec2(clamp(at.x + split, 0.0, 1.0), at.y), p, h).r;
    float blue = pick(vec2(clamp(at.x - split, 0.0, 1.0), at.y), p, h).b;
    return vec4(min(vec3(red, mid.g, blue), mid.a), mid.a);
}

//! FLASH
vec4 transition(vec2 uv, float p) {
    vec4 c = mix(from(uv), to(uv), smoothstep(0.35, 0.65, p));
    float light = pow(bump(p), 3.0);
    return vec4(min(c.rgb * (1.0 + 3.0 * light) + c.a * 0.55 * light, c.a), c.a);
}

//! RIPPLE
vec4 transition(vec2 uv, float p) {
    vec2 d = (uv - 0.5) * aspect();
    float r = length(d);
    vec2 wave = r > 0.0 ? d / r / aspect() * sin(r * 38.0 - p * 22.0) * 0.035 * bump(p) : vec2(0.0);
    vec2 at = clamp(uv + wave, 0.0, 1.0);
    return mix(from(at), to(at), smoothstep(0.1, 0.9, p));
}

//! MAIN
void main() { outColor = transition(vUv, uProgress); }
