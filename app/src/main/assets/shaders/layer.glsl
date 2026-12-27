in vec2 uv;
out vec4 o;
uniform mat4 uTexM;     // layer position -> texture position (crop, turn, flip)
uniform int uHdr;       // 1 = HLG, 2 = PQ
uniform vec2 uSize;     // layer size in pixels
uniform vec2 uTexel;    // one pixel of the layer
uniform float uSharp, uClarity, uVig, uGrain, uTime, uAlpha;
uniform sampler3D uLut;
uniform int uLutOn;
uniform vec4 uKey;      // colour, on
uniform vec3 uKeyP;     // reach, softness, spill
uniform sampler2D uCut;
uniform int uCutOn;
uniform mat4 uCutM;
uniform int uMask;      // 0 none, then the shapes in order
uniform vec4 uMaskA;    // x, y, w, h
uniform vec4 uMaskB;    // turn, feather, corner, invert
uniform vec3 uFrame;    // corner, border, shadow
uniform vec4 uBorder;
uniform int uBlend;
uniform sampler2D uDst;
uniform vec2 uCanvas;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float lum(vec3 c) { return dot(c, vec3(.2126, .7152, .0722)); }
vec4 src(vec2 p) { return SAMPLE(uTex, (uTexM * vec4(p, 0., 1.)).xy); }

// Brings camera HDR down to normal range, close to what the phone's own gallery shows.
vec3 tone(vec3 c) {
  vec3 l;
  if (uHdr == 1) {
    vec3 a = c * c / 3.;
    vec3 b = (exp((c - .55991073) / .17883277) + .28466892) / 12.;
    l = mix(a, b, step(.5, c));
    l *= pow(max(lum(l), 1e-4), .2) * 4.2;
  } else {
    vec3 p = pow(max(c, 0.), vec3(1. / 78.84375));
    l = pow(max(p - .8359375, 0.) / (18.8515625 - 18.6875 * p), vec3(1. / .1593017578)) * 10000. / 203.;
  }
  l = mat3(1.6605, -.1246, -.0182, -.5876, 1.1329, -.1006, -.0728, -.0083, 1.1187) * l;
  l = max(l, 0.);
  l = l * (1. + l / 9.) / (1. + l * .55);
  return pow(clamp(l, 0., 1.), vec3(1. / 2.2));
}

float box(vec2 p, vec2 b, float r) { vec2 q = abs(p) - b + r; return length(max(q, 0.)) + min(max(q.x, q.y), 0.) - r; }
float heart(vec2 p) { p.x = abs(p.x); p.y += .55; if (p.y + p.x > 1.) return sqrt(dot(p - vec2(.25, .75), p - vec2(.25, .75))) - .35355; vec2 a = p - vec2(0., 1.); vec2 b = p - .5 * max(p.x + p.y, 0.); return sqrt(min(dot(a, a), dot(b, b))) * sign(p.x - p.y); }
float star(vec2 p) { const vec2 k1 = vec2(.809016994, -.587785252), k2 = vec2(-.809016994, -.587785252); p.x = abs(p.x); p -= 2. * max(dot(k1, p), 0.) * k1; p -= 2. * max(dot(k2, p), 0.) * k2; p.x = abs(p.x); p.y -= 1.; vec2 ba = .45 * vec2(-k1.y, k1.x) - vec2(0, 1); float h = clamp(dot(p, ba) / dot(ba, ba), 0., 1.); return length(p - ba * h) * sign(p.y * ba.x - p.x * ba.y); }

float maskAt(vec2 p) {
  float s = min(uSize.x, uSize.y);
  vec2 q = (p - vec2(uMaskA.x, 1. - uMaskA.y)) * uSize / s;
  float a = uMaskB.x;
  q = mat2(cos(a), -sin(a), sin(a), cos(a)) * q;
  vec2 b = max(uMaskA.zw * .5 * uSize / s, 1e-3);
  float d;
  if (uMask == 1) d = -q.y;
  else if (uMask == 2) d = abs(q.y) - b.y;
  else if (uMask == 3) d = (length(q / b) - 1.) * min(b.x, b.y);
  else if (uMask == 4) d = box(q, b, uMaskB.z * min(b.x, b.y));
  else if (uMask == 5) d = heart(q / b * .62) * min(b.x, b.y) / .62;
  else d = star(q / b) * min(b.x, b.y);
  float f = max(uMaskB.y * .5, 1.2 / s);
  float m = smoothstep(f, -f, d);
  return uMaskB.w > .5 ? 1. - m : m;
}

vec3 mixBlend(vec3 b, vec3 s) {
  if (uBlend == 1) return b * s;
  if (uBlend == 2) return 1. - (1. - b) * (1. - s);
  if (uBlend == 3) return mix(2. * b * s, 1. - 2. * (1. - b) * (1. - s), step(.5, b));
  if (uBlend == 4) return mix(b - (1. - 2. * s) * b * (1. - b), b + (2. * s - 1.) * (sqrt(b) - b), step(.5, s));
  if (uBlend == 5) return min(b + s, 1.);
  if (uBlend == 6) return min(b, s);
  if (uBlend == 7) return max(b, s);
  return abs(b - s);
}

void main() {
  vec4 c = src(uv);
  float a = c.a;
  vec3 k = a > 0. ? c.rgb / a : vec3(0.);
  if (uHdr > 0) k = tone(k);
  if (uSharp != 0. || uClarity != 0.) {
    vec3 n = src(uv + vec2(uTexel.x, 0.)).rgb + src(uv - vec2(uTexel.x, 0.)).rgb + src(uv + vec2(0., uTexel.y)).rgb + src(uv - vec2(0., uTexel.y)).rgb;
    k += (k - n * .25) * uSharp * 1.7;
    if (uClarity != 0.) {
      vec2 d = uTexel * 9.;
      vec3 w = src(uv + d).rgb + src(uv - d).rgb + src(uv + vec2(d.x, -d.y)).rgb + src(uv + vec2(-d.x, d.y)).rgb + src(uv + vec2(d.x * 1.8, 0.)).rgb + src(uv - vec2(d.x * 1.8, 0.)).rgb + src(uv + vec2(0., d.y * 1.8)).rgb + src(uv - vec2(0., d.y * 1.8)).rgb;
      float l = lum(k);
      k += (l - lum(w / 8.)) * uClarity * .9 * (1. - abs(2. * l - 1.) * .6);
    }
    k = clamp(k, 0., 1.);
  }
  if (uKey.w > .5) {
    // Compare colour only, not brightness, so shadows on the green screen go too.
    vec3 ky = uKey.rgb;
    vec2 cc = vec2(k.b - lum(k), k.r - lum(k)), kc = vec2(ky.b - lum(ky), ky.r - lum(ky));
    float d = distance(cc, kc);
    float r = uKeyP.x * .55;
    float m = smoothstep(r, r + .02 + uKeyP.y * .4, d);
    a *= m;
    float sp = uKeyP.z * (1. - smoothstep(r, r + .5, d));
    float top = max(ky.r, max(ky.g, ky.b));
    if (ky.g >= top) k.g = mix(k.g, min(k.g, (k.r + k.b) * .5), sp); else if (ky.b >= top) k.b = mix(k.b, min(k.b, (k.r + k.g) * .5), sp); else k.r = mix(k.r, min(k.r, (k.g + k.b) * .5), sp);
  }
  if (uCutOn == 1) {
    // The mask is small, so let the picture's own edges sharpen it.
    vec2 m0 = (uCutM * vec4(uv, 0., 1.)).xy;
    float l0 = lum(k), s = 0., w = 0.;
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
      vec2 e = vec2(float(x), float(y)) / 256.;
      float l = lum(src(uv + e).rgb);
      float g = exp(-(l - l0) * (l - l0) * 60. - float(x * x + y * y) * .35);
      s += texture(uCut, m0 + e * vec2(1., -1.)).r * g; w += g;
    }
    a *= smoothstep(.34, .72, s / w);
  }
  if (uLutOn == 1) { float n = float(textureSize(uLut, 0).x); k = texture(uLut, clamp(k, 0., 1.) * (n - 1.) / n + .5 / n).rgb; }
  if (uVig != 0.) { vec2 q = (uv - .5) * vec2(1., 1.); float d = dot(q, q) * 2.; k = uVig > 0. ? k * (1. - uVig * smoothstep(.12, 1., d) * 1.05) : mix(k, vec3(1.), -uVig * smoothstep(.12, 1., d) * .9); }
  if (uGrain > 0.) { vec2 g = floor(uv * uSize / max(1., uSize.y / 900.)); float t = floor(uTime * 24.); k += (hash(g + t * 1.7) + hash(g + 31. + t * 2.3) - 1.) * uGrain * .22 * (1. - .6 * lum(k)); }
  if (uMask > 0) a *= maskAt(uv);
  float s = min(uSize.x, uSize.y);
  if (uFrame.x > 0. || uFrame.y > 0.) {
    vec2 hb = uSize * .5;
    float d = box((uv - .5) * uSize, hb, uFrame.x * .5 * s);
    float bw = uFrame.y * s * .08;
    if (bw > 0.) { float e = smoothstep(-bw - 1., -bw + 1., d); k = mix(k, uBorder.rgb, e * uBorder.a); a = max(a, e * uBorder.a); }
    a *= smoothstep(.7, -.7, d);
  }
  k = clamp(k, 0., 1.);
  a *= uAlpha;
#ifdef BLEND
  vec4 b = texture(uDst, gl_FragCoord.xy / uCanvas);
  vec3 bk = b.a > 0. ? b.rgb / b.a : vec3(0.);
  k = mix(k, clamp(mixBlend(bk, k), 0., 1.), b.a);
#endif
  o = vec4(k * a, a);
}
