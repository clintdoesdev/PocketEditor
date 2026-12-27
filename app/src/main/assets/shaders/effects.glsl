#version 300 es
precision highp float;
precision highp int;
in vec2 uv;
out vec4 o;
uniform sampler2D uTex;    // the picture, premultiplied
uniform sampler2D uSoft;   // the same picture blurred, for effects marked "soft"
uniform vec2 uRes;
uniform float uTime, uAmt, uSpeed, uSize, uBeat;

const float PI = 3.14159265;
float h1(float n) { return fract(sin(n * 127.1) * 43758.5453); }
float h2(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float vn(vec2 p) { vec2 i = floor(p), f = fract(p); f = f * f * (3. - 2. * f); return mix(mix(h2(i), h2(i + vec2(1, 0)), f.x), mix(h2(i + vec2(0, 1)), h2(i + vec2(1, 1)), f.x), f.y); }
float fbm(vec2 p) { float a = .5, s = 0.; for (int i = 0; i < 4; i++) { s += a * vn(p); p = p * 2.03 + 17.; a *= .5; } return s; }
float lum(vec3 c) { return dot(c, vec3(.2126, .7152, .0722)); }
vec4 tx(vec2 p) { return texture(uTex, clamp(p, 0., 1.)); }
vec4 sf(vec2 p) { return texture(uSoft, clamp(p, 0., 1.)); }
vec3 scr(vec3 a, vec3 b) { return 1. - (1. - clamp(a, 0., 1.)) * (1. - clamp(b, 0., 1.)); }
vec2 sq(vec2 p) { return (p - .5) * vec2(uRes.x / uRes.y, 1.) * (uRes.x < uRes.y ? uRes.y / uRes.x : 1.); } // short side runs -.5..+.5
float tick(float hz) { return floor(uTime * hz); }

//@ shake | Handheld | Camera | .5 .4 .5
vec4 fx(vec2 p) { float t = uTime * (1. + 3. * uSpeed); vec2 d = vec2(vn(vec2(t, 1.)) + .5 * vn(vec2(t * 2.3, 5.)) - .75, vn(vec2(t, 9.)) + .5 * vn(vec2(t * 2.1, 3.)) - .75) * .06 * uAmt; float r = (vn(vec2(t * .8, 21.)) - .5) * .06 * uAmt; vec2 q = (p - .5) * (1. - .075 * uAmt); q = mat2(cos(r), sin(r), -sin(r), cos(r)) * q; return tx(q + .5 + d); }
//@ quake | Quake | Camera | .6 .6 .5
vec4 fx(vec2 p) { float k = tick(14. + 16. * uSpeed); vec2 d = (vec2(h1(k), h1(k + 7.)) - .5) * .09 * uAmt; vec2 q = (p - .5) * (1. - .09 * uAmt) + .5 + d; vec4 c = vec4(0); for (int i = 0; i < 5; i++) c += tx(q + d * (float(i) - 2.) * .22); c /= 5.; c.r = tx(q + d * .35).r; c.b = tx(q - d * .35).b; return c; }
//@ zoompulse | Zoom pulse | Camera | .5 .5 .5
vec4 fx(vec2 p) { float f = pow(.5 + .5 * sin(uTime * PI * (1. + 3. * uSpeed)), 3.); return tx((p - .5) * (1. - .22 * uAmt * f) + .5); }
//@ zoomblur | Zoom blur | Camera | .5 .5 .5
vec4 fx(vec2 p) { vec4 c = vec4(0); float j = h2(p * uRes); vec2 d = (p - .5) * .5 * uAmt; for (int i = 0; i < 14; i++) c += tx(p - d * (float(i) + j) / 14.); return c / 14.; }
//@ speed | Speed blur | Camera | .5 .5 .5
vec4 fx(vec2 p) { vec4 c = vec4(0); float j = h2(p * uRes); float w = .16 * uAmt * (.75 + .25 * sin(uTime * 9.)); for (int i = 0; i < 14; i++) c += tx(p + vec2(w * ((float(i) + j) / 14. - .5), 0.)); return c / 14.; }
//@ tilt | Tilt shift | Camera | .8 .5 .45 | soft
vec4 fx(vec2 p) { float m = smoothstep(.05 + .3 * uSize, .2 + .42 * uSize, abs(p.y - .48)); vec4 c = mix(tx(p), sf(p), m * uAmt); c.rgb = mix(vec3(lum(c.rgb)), c.rgb, 1. + .18 * uAmt); return c; }
//@ edgeblur | Edge blur | Camera | .8 .5 .5 | soft
vec4 fx(vec2 p) { float d = length(sq(p) * vec2(1., .8)); return mix(tx(p), sf(p), smoothstep(.18 + .3 * uSize, .45 + .3 * uSize, d) * uAmt); }
//@ blur | Blur | Camera | .8 .5 .5 | soft
vec4 fx(vec2 p) { return mix(tx(p), sf(p), uAmt); }
//@ fisheye | Fisheye | Camera | .6 .5 .5
vec4 fx(vec2 p) { vec2 q = p - .5; float r = dot(q, q) * 2.; vec2 s = q * (1. + uAmt * (r - .5) * 1.1); vec4 c = vec4(tx(s * 1.004 + .5).r, tx(s + .5).g, tx(s * .996 + .5).b, tx(s + .5).a); return c * vec4(vec3(1. - .35 * uAmt * r), 1.); }

//@ glow | Glow | Light | .6 .5 .5 | soft
vec4 fx(vec2 p) { vec4 c = tx(p); vec3 g = sf(p).rgb; g *= smoothstep(.18, .7, lum(g)); c.rgb = scr(c.rgb, g * uAmt * 1.7 * c.a); return c; }
//@ dream | Dreamy | Light | .6 .5 .6 | soft
vec4 fx(vec2 p) { vec4 c = tx(p); vec3 g = sf(p).rgb; vec3 s = scr(c.rgb, g * .55); s = mix(s, g, .22); s = mix(vec3(lum(s)), s, .92) * vec3(1.02, .99, 1.03); c.rgb = mix(c.rgb, s * c.a, uAmt); return c; }
//@ halation | Halation | Light | .7 .5 .5 | soft
vec4 fx(vec2 p) { vec4 c = tx(p); float g = smoothstep(.42, .95, lum(sf(p).rgb)); float own = smoothstep(.5, 1., lum(c.rgb)); c.rgb = scr(c.rgb, vec3(1., .26, .1) * g * (1. - own * .75) * uAmt * .95 * c.a); return c; }
//@ streaks | Anamorphic | Light | .6 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec3 s = vec3(0); for (int i = -12; i <= 12; i++) { float f = float(i) / 12.; vec3 k = tx(p + vec2(f * (.2 + .4 * uSize), 0.)).rgb; s += k * smoothstep(.62, .98, lum(k)) * exp(-abs(f) * 2.6); } c.rgb = scr(c.rgb, s / 7. * vec3(.55, .78, 1.3) * uAmt * 1.5 * c.a); return c; }
//@ rays | Sun rays | Light | .6 .3 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 l = vec2(.5 + .22 * sin(uTime * .3 * (.3 + uSpeed)), 1.12); vec2 d = (l - p) * (.35 + .5 * uSize) / 16.; float j = h2(p * uRes); vec2 q = p + d * j; vec3 s = vec3(0); float w = 1.; for (int i = 0; i < 16; i++) { q += d; vec3 k = tx(q).rgb; s += k * smoothstep(.45, .95, lum(k)) * w; w *= .92; } float beam = .75 + .5 * vn(vec2(atan(l.x - p.x, l.y - p.y) * 22., uTime * .5)); c.rgb = scr(c.rgb, s / 8. * vec3(1.1, .95, .72) * beam * uAmt * c.a); return c; }
//@ leak | Light leak | Light | .7 .4 .5
vec4 fx(vec2 p) { vec4 c = tx(p); float t = uTime * (.25 + .9 * uSpeed); vec2 q = sq(p); float a = smoothstep(.95, 0., length(q - vec2(.62 * sin(t * .7), .75 * cos(t * .9 + 1.)))); float b = smoothstep(.8, 0., length(q - vec2(-.7 * cos(t * .5), .6 * sin(t * .8)))); float e = fbm(q * 2. + t * .4); vec3 k = vec3(1., .42, .12) * a * a * 1.25 + vec3(1., .16, .34) * b * b * .95 + vec3(1., .75, .35) * pow(e, 3.) * .35; c.rgb = scr(c.rgb, k * uAmt * c.a); return c; }
//@ bokeh | Bokeh | Light | .6 .4 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); vec3 s = vec3(0); for (int i = 0; i < 16; i++) { float f = float(i); vec2 a = vec2(h1(f) * 1.4 - .7, fract(h1(f + 9.) + uTime * .05 * (.4 + uSpeed) * (.5 + h1(f + 3.))) * 2.4 - 1.2); a.x += .05 * sin(uTime * .6 + f); float r = (.03 + .1 * h1(f + 5.)) * (.5 + uSize); float d = length(q - a) / r; vec3 k = mix(vec3(1., .72, .38), vec3(1., .45, .62), h1(f + 2.)); s += k * (smoothstep(1., .92, d) * (.13 + .2 * d * d)) * (.55 + .45 * sin(uTime * 1.6 + f * 4.)); } c.rgb = scr(c.rgb, s * uAmt * 3.2 * c.a); return c; }
//@ sparkle | Sparkle | Light | .7 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p) * (5. + 7. * (1. - uSize)); float s = 0.; for (int l = 0; l < 2; l++) { vec2 g = q + float(l) * 3.7; vec2 id = floor(g); vec2 f = fract(g) - .5 - (vec2(h2(id), h2(id + 9.)) - .5) * .6; float tw = pow(max(0., sin(uTime * (1.5 + 5. * uSpeed) * (.5 + h2(id + 4.)) + h2(id + 2.) * 6.28)), 6.) * step(.55, h2(id + 6.)); s += tw * (.0045 / (abs(f.x) + .004) * smoothstep(.34, 0., abs(f.y)) * smoothstep(.05, 0., abs(f.x)) + .0045 / (abs(f.y) + .004) * smoothstep(.34, 0., abs(f.x)) * smoothstep(.05, 0., abs(f.y)) + .012 / (dot(f, f) * 40. + .012)); q *= 1.5; } c.rgb = scr(c.rgb, vec3(1., .95, .82) * s * uAmt * c.a); return c; }
//@ flash | Flash | Light | .8 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); float f = exp(-fract(uTime * (.5 + 3.5 * uSpeed)) * 7.); c.rgb = mix(c.rgb, vec3(c.a), f * uAmt); return c; }
//@ strobe | Strobe | Light | .9 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); float f = step(.5, fract(uTime * (2. + 8. * uSpeed))); c.rgb *= 1. - f * uAmt; return c; }

//@ grain | Film grain | Film | .5 .5 .4
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 g = floor(p * uRes / (1. + 2.5 * uSize * uRes.y / 1920.)); float k = tick(24.); float n = h2(g + k * 1.7) + h2(g + 31. + k * 2.3) - 1.; float l = lum(c.rgb); c.rgb += n * .2 * uAmt * (1. - .65 * l) * smoothstep(0., .08, l + .05) * c.a; return c; }
//@ super8 | Super 8 | Film | .7 .5 .5
vec4 fx(vec2 p) { float k = tick(18.); vec2 w = vec2(h1(k) - .5, h1(k + 3.) - .5) * vec2(.004, .01) * uAmt; vec4 c = tx((p - .5) * (1. - .03 * uAmt) + .5 + w); vec3 s = c.rgb; s = mix(vec3(lum(s)), s, .82) * vec3(1.1, 1., .82); s = s * .9 + .055; float d = length(sq(p) * vec2(1., .62)); s *= 1. - smoothstep(.32, .72, d) * .75; s *= .93 + .12 * h1(k + 11.); s += (h2(floor(p * uRes / 2.) + k) - .5) * .1; vec2 q = p * vec2(uRes.x / uRes.y, 1.) * 9.; vec2 id = floor(q + k * 3.1); vec2 f = fract(q + k * 3.1) - .5; float sp = step(.985, h2(id)) * smoothstep(.12, .05, length(f + .22 * (h2(id + 5.) - .5))); s = mix(s, vec3(.08), sp * .9); float hair = step(.93, h1(k * .37 + 2.)) * smoothstep(.004, .001, abs(p.x - h1(floor(k / 5.)) - .03 * sin(p.y * 7. + k))) * step(p.y, .3 + .5 * h1(k)); s = mix(s, vec3(.1), hair * .8); c.rgb = mix(c.rgb, s * c.a, uAmt); return c; }
//@ oldfilm | Old film | Film | .8 .5 .5
vec4 fx(vec2 p) { float k = tick(16.); vec2 q = p + vec2(0., (h1(k) - .5) * .008 + step(.965, h1(k + 40.)) * .04) * uAmt; vec4 c = tx(q); float l = lum(c.rgb); l = pow(l, .92) * (.86 + .2 * h1(k + 8.)); vec3 s = l * vec3(1.06, .97, .8) + .025; for (int i = 0; i < 4; i++) { float f = float(i); float x = h1(floor(k / 3.) + f * 13.); s += (h1(k + f) - .35) * .5 * smoothstep(.0016, .0004, abs(p.x - x - .002 * sin(p.y * 4. + f))) * step(.45, h1(floor(k / 4.) + f * 7.)); } vec2 id = floor(sq(p) * 14. + k); s = mix(s, vec3(.05), step(.988, h2(id)) * smoothstep(.3, .1, length(fract(sq(p) * 14. + k) - .5))); s += (h2(floor(p * uRes / 2.) + k) - .5) * .13; s *= 1. - smoothstep(.3, .78, length(sq(p) * vec2(1., .62))) * .85; c.rgb = mix(c.rgb, s * c.a, uAmt); return c; }
//@ vhs | VHS | Film | .7 .5 .5
vec4 fx(vec2 p) { float t = uTime; float ln = floor(p.y * 240.); float w = (vn(vec2(ln * .15, t * 7.)) - .5) * .005 + (vn(vec2(ln * .02, t * 1.7)) - .5) * .008; float band = smoothstep(.05, 0., abs(p.y - fract(-t * .13 * (.4 + 1.6 * uSpeed)) * 1.3 + .15)); w += band * (h2(vec2(ln, tick(30.))) - .5) * .09; float foot = smoothstep(.035, 0., p.y); w += foot * (h2(vec2(ln, tick(24.))) - .2) * .16; vec2 q = p + vec2(w * uAmt, 0.); float s = .0105 * uAmt; vec4 c = tx(q); vec3 y = vec3(lum(c.rgb)); vec3 a = vec3(0), b = vec3(0); for (int i = 0; i < 5; i++) { a += tx(q + vec2(s * (float(i) * .8), 0.)).rgb; b += tx(q - vec2(s * (float(i) * .8), 0.)).rgb; } a /= 5.; b /= 5.; vec3 v = y + vec3(a.r - lum(a), (a.g - lum(a) + b.g - lum(b)) * .5, b.b - lum(b)) * 1.55; v *= .93 + .07 * sin(p.y * uRes.y * PI / max(2., uRes.y / 480.)); v += band * (h2(vec2(floor(p.x * 90.), ln) + tick(30.)) - .4) * .5 + (h2(floor(p * vec2(320., 240.)) + tick(30.)) - .5) * .09; v = v * .92 + .045; c.rgb = mix(c.rgb, v * c.a, uAmt); return c; }
//@ burn | Film burn | Film | .8 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); float t = uTime * (.5 + 1.6 * uSpeed); vec2 q = sq(p); float e = fbm(q * 1.6 + vec2(t * .5, -t * .2)); float edge = smoothstep(.12, .7, abs(q.x + .24 * sin(t * .8)) + e * .62 - .1); float pulse = .72 + .28 * sin(t * 2.1) * sin(t * 1.3); float k = edge * pulse * uAmt; vec3 h = mix(vec3(.9, .12, .02), vec3(1., .62, .15), smoothstep(.2, .7, k)); h = mix(h, vec3(1., .97, .82), smoothstep(.65, 1., k)); c.rgb = scr(c.rgb, h * smoothstep(.05, .75, k) * 1.25 * c.a); return c; }
//@ projector | Projector | Film | .7 .5 .5 | soft
vec4 fx(vec2 p) { float k = tick(24.); vec4 c = mix(tx(p + vec2(0., (h1(k) - .5) * .004 * uAmt)), sf(p), .18 * uAmt); vec2 q = sq(p); float d = length(q * vec2(1., .6)); c.rgb *= mix(1., (1.18 - smoothstep(.08, .7, d) * 1.05) * (.9 + .13 * h1(k)), uAmt); c.rgb = mix(c.rgb, c.rgb * vec3(1.05, .99, .86), uAmt); return c; }
//@ bars | Cinema bars | Film | .6 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); float b = .05 + .17 * uAmt; return (p.y < b || p.y > 1. - b) ? vec4(0, 0, 0, 1) : c; }

//@ glitch | Glitch | Digital | .6 .6 .5
vec4 fx(vec2 p) { float k = tick(8. + 14. * uSpeed); float on = step(1. - .75 * uAmt, h1(k * 1.3)); vec2 q = p; for (int i = 0; i < 4; i++) { float f = float(i) + k * 4.; float y = h1(f), h = .015 + .11 * h1(f + 2.); if (abs(p.y - y) < h) q.x += (h1(f + 5.) - .5) * .28 * uAmt * on; } vec2 id = floor(p * vec2(9., 16.)); if (h2(id + k) > 1. - .1 * uAmt * on) q += (vec2(h2(id + k + 1.), h2(id + k + 2.)) - .5) * .18; float s = (.004 + .022 * on) * uAmt; vec4 c = tx(q); c.r = tx(q + vec2(s, 0.)).r; c.b = tx(q - vec2(s, 0.)).b; c.rgb += step(.985, h2(vec2(floor(p.y * 140.), k))) * .22 * on * uAmt * c.a; return c; }
//@ rgb | RGB split | Digital | .5 .4 .5
vec4 fx(vec2 p) { float a = uTime * 2.5 * uSpeed; vec2 d = vec2(cos(a), sin(a)) * .022 * uAmt; vec4 c = tx(p); return vec4(tx(p + d).r, c.g, tx(p - d).b, c.a); }
//@ crt | CRT screen | Digital | .7 .5 .5
vec4 fx(vec2 p) { vec2 q = p * 2. - 1.; q *= 1. + vec2(q.y * q.y, q.x * q.x) * .045 * uAmt; vec2 s = q * .5 + .5; float in0 = step(0., min(min(s.x, 1. - s.x), min(s.y, 1. - s.y))); vec4 c = tx(s); c.r = tx(s + vec2(.0016, 0.) * uAmt).r; c.b = tx(s - vec2(.0016, 0.) * uAmt).b; float n = max(3., uRes.y / 320.); float l = .5 + .5 * sin(s.y * uRes.y / n * 2. * PI); float x = mod(p.x * uRes.x, n) / n; vec3 m = vec3(smoothstep(.5, .1, abs(x - .17)), smoothstep(.5, .1, abs(x - .5)), smoothstep(.5, .1, abs(x - .83))); vec3 k = c.rgb * (1. - .42 * l) * (.72 + .62 * m) * 1.28 * (.97 + .03 * sin(uTime * 50.)); k *= 1. - .5 * smoothstep(.55, 1.25, length(q)); c.rgb = mix(c.rgb, k, uAmt); return vec4(c.rgb * in0, max(c.a, 1. - in0)); }
//@ pixel | Pixelate | Digital | .5 .5 .4
vec4 fx(vec2 p) { float n = mix(96., 7., clamp(uAmt * .6 + uSize * .4, 0., 1.)); vec2 g = vec2(n, floor(n * uRes.y / uRes.x)); vec2 q = (floor(p * g) + .5) / g; vec2 e = .25 / g; return (tx(q + e) + tx(q - e) + tx(q + vec2(e.x, -e.y)) + tx(q + vec2(-e.x, e.y))) * .25; }
//@ smear | Data smear | Digital | .6 .5 .5
vec4 fx(vec2 p) { float k = tick(3. + 6. * uSpeed); vec2 g = vec2(18., floor(18. * uRes.y / uRes.x)); vec2 id = floor(p * g); float m = step(1. - .55 * uAmt, vn(id * .32 + k * 3.1)); vec2 d = (vec2(vn(id * .2 + k), vn(id * .2 + k + 50.)) - .5) * .34 * uAmt; vec2 q = (id + .5) / g; return mix(tx(p), mix(tx(p + d), tx(q + d), .35), m); }
//@ holo | Hologram | Digital | .7 .5 .5
vec4 fx(vec2 p) { float w = (vn(vec2(p.y * 40., uTime * 6.)) - .5) * .012 * uAmt * step(.75, vn(vec2(uTime * 3., floor(p.y * 8.)))); vec4 c = tx(p + vec2(w, 0.)); vec2 e = 1.6 / uRes; float g = abs(lum(tx(p + vec2(e.x, 0.)).rgb) - lum(tx(p - vec2(e.x, 0.)).rgb)) + abs(lum(tx(p + vec2(0., e.y)).rgb) - lum(tx(p - vec2(0., e.y)).rgb)); float l = lum(c.rgb); vec3 h = vec3(.12, .72, 1.) * (l * .85 + g * 2.6) + vec3(.55, .2, .9) * g; h *= .72 + .28 * sin(p.y * uRes.y * .7 - uTime * 14.); h += vec3(.1, .5, .8) * smoothstep(.09, 0., abs(p.y - fract(uTime * .22))) * .55; c.rgb = mix(c.rgb, h * c.a, uAmt); return c; }
//@ scan | Scanner | Digital | .8 .4 .5
vec4 fx(vec2 p) { float y = 1. - fract(uTime * (.12 + .5 * uSpeed)) * 1.2 + .1; vec4 c = tx(p); vec2 e = 1.8 / uRes; float g = length(vec2(lum(tx(p + vec2(e.x, 0.)).rgb) - lum(tx(p - vec2(e.x, 0.)).rgb), lum(tx(p + vec2(0., e.y)).rgb) - lum(tx(p - vec2(0., e.y)).rgb))); float b = smoothstep(.0, .3, p.y - y) * step(y, p.y); float near = step(y, p.y) * (1. - b); vec3 k = vec3(.25, 1., .55); c.rgb += (k * g * 5. * near + k * smoothstep(.006, 0., abs(p.y - y)) + k * near * .13) * uAmt * c.a; return c; }
//@ thermal | Thermal | Digital | 1 .5 .5 | soft
vec4 fx(vec2 p) { vec4 c = tx(p); float l = clamp(mix(lum(c.rgb), lum(sf(p).rgb), .45) * 1.08, 0., 1.); vec3 k = mix(vec3(.03, 0., .22), vec3(.45, 0., .62), smoothstep(0., .28, l)); k = mix(k, vec3(.95, .16, .22), smoothstep(.25, .5, l)); k = mix(k, vec3(1., .68, .06), smoothstep(.46, .75, l)); k = mix(k, vec3(1., 1., .86), smoothstep(.74, 1., l)); c.rgb = mix(c.rgb, k * c.a, uAmt); return c; }
//@ night | Night vision | Digital | 1 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); float l = pow(lum(c.rgb), .62) * 1.12 + (h2(floor(p * uRes / 2.) + tick(24.)) - .5) * .26; vec3 k = vec3(.16, 1., .3) * l + vec3(.5) * pow(max(0., l), 5.) * .5; k *= .88 + .12 * sin(p.y * uRes.y * 1.2); k *= 1. - smoothstep(.36, .56, length(sq(p) * vec2(1., .72))) * .92; c.rgb = mix(c.rgb, k * c.a, uAmt); return c; }

//@ halftone | Halftone | Art | .9 .5 .4
vec4 fx(vec2 p) { vec4 c = tx(p); float n = mix(5., 15., uSize) * uRes.y / 1080.; vec3 k = vec3(0); float an[3] = float[3](.26, 1.31, .79); for (int i = 0; i < 3; i++) { float a = an[i]; mat2 m = mat2(cos(a), sin(a), -sin(a), cos(a)); vec2 g = m * (p * uRes) / n; vec2 ce = (floor(g) + .5); float v = tx((ce * m) * n / uRes)[i]; float r = sqrt(1. - pow(clamp(v, 0., 1.), .62)) * .72; k[i] = smoothstep(r - .09, r + .09, length(fract(g) - .5)); } c.rgb = mix(c.rgb, k * vec3(1., .985, .94) * c.a, uAmt); return c; }
//@ comic | Comic | Art | .9 .5 .5
vec4 fx(vec2 p) { vec2 e = 1.7 * uRes.y / 1080. / uRes; vec4 c = tx(p); float a = lum(tx(p + vec2(-e.x, e.y)).rgb), b = lum(tx(p + vec2(e.x, e.y)).rgb), d = lum(tx(p - e).rgb), f = lum(tx(p + vec2(e.x, -e.y)).rgb); float g = length(vec2(b + f - a - d, a + b - d - f)); vec3 s = c.rgb; float l = lum(s); float q = floor(l * 4.5 + .5) / 4.5; s *= (q + .04) / max(l, .05); s = mix(vec3(lum(s)), s, 1.45); vec2 gr = p * uRes / (7. * uRes.y / 1080.); gr = mat2(.707, .707, -.707, .707) * gr; float dot1 = smoothstep(.42, .3, length(fract(gr) - .5)); s = mix(s, s * .72, dot1 * smoothstep(.62, .2, l)); s *= 1. - smoothstep(.16, .42, g); c.rgb = mix(c.rgb, clamp(s, 0., 1.) * c.a, uAmt); return c; }
//@ sketch | Sketch | Art | 1 .5 .5
vec4 fx(vec2 p) { float k = tick(6. * uSpeed + 1.); vec2 j = (vec2(vn(p * 60. + k), vn(p * 60. + k + 9.)) - .5) * .003; vec2 e = 1.5 * uRes.y / 1080. / uRes; vec2 q = p + j; float a = lum(tx(q + vec2(-e.x, e.y)).rgb), b = lum(tx(q + e).rgb), d = lum(tx(q - e).rgb), f = lum(tx(q + vec2(e.x, -e.y)).rgb); float g = length(vec2(b + f - a - d, a + b - d - f)); vec4 c = tx(q); float l = lum(c.rgb); float hx = p.x * uRes.x + p.y * uRes.y, hy = p.x * uRes.x - p.y * uRes.y; float s = 7. * uRes.y / 1080.; float ink = smoothstep(.09, .34, g); ink = max(ink, smoothstep(.62, .28, l) * smoothstep(.55, .3, abs(fract(hx / s) - .5) * 2.) * .55); ink = max(ink, smoothstep(.34, .1, l) * smoothstep(.55, .3, abs(fract(hy / s) - .5) * 2.) * .65); vec3 paper = vec3(.97, .955, .92) - .05 * vn(p * uRes * .4); c.rgb = mix(c.rgb, mix(paper, vec3(.13, .13, .17), ink * .92) * c.a, uAmt); return c; }
//@ neon | Neon edges | Art | .8 .4 .5 | soft
vec4 fx(vec2 p) { vec2 e = 1.8 * uRes.y / 1080. / uRes; float a = lum(tx(p + vec2(-e.x, e.y)).rgb), b = lum(tx(p + e).rgb), d = lum(tx(p - e).rgb), f = lum(tx(p + vec2(e.x, -e.y)).rgb); float g = length(vec2(b + f - a - d, a + b - d - f)); vec4 c = tx(p); vec3 h = .55 + .45 * cos(6.28 * (vec3(0., .33, .67) + p.y * .7 + p.x * .3 + uTime * (.08 + .5 * uSpeed))); vec3 n = c.rgb * .16 + sf(p).rgb * .1 + h * smoothstep(.06, .4, g) * 1.55; c.rgb = mix(c.rgb, n * c.a, uAmt); return c; }
//@ poster | Posterize | Art | .8 .5 .4
vec4 fx(vec2 p) { vec4 c = tx(p); float n = mix(8., 2.6, uSize); vec3 s = floor(c.rgb * n + .5) / n; c.rgb = mix(c.rgb, mix(vec3(lum(s)), s, 1.2), uAmt); return c; }
//@ paper | Paper layers | Art | .9 .5 .5 | soft
vec4 fx(vec2 p) { float n = 5.; vec2 d = vec2(-.006, .009); float l = lum(mix(tx(p).rgb, sf(p).rgb, .72)); float up = lum(sf(p + d).rgb), up2 = lum(sf(p + d * 2.2).rgb); float k = floor(l * n), a = floor(up * n), b = floor(up2 * n); vec4 c = tx(p); vec3 s = sf(p).rgb; s = s / max(lum(s), .04) * (k + .75) / n; s = mix(vec3(lum(s)), s, 1.25); s *= 1. - .34 * step(k + .5, a) - .16 * step(k + .5, b); s *= .95 + .1 * vn(p * uRes * .35) + .05 * smoothstep(.06, .0, fract(l * n)); c.rgb = mix(c.rgb, clamp(s, 0., 1.) * c.a, uAmt); return c; }
//@ oil | Oil paint | Art | 1 .5 .4
vec4 fx(vec2 p) { vec2 e = (.9 + 1.7 * uSize) * uRes.y / 1080. / uRes; vec3 m[4]; vec3 s[4]; for (int k = 0; k < 4; k++) { m[k] = vec3(0); s[k] = vec3(0); vec2 g = vec2(k < 2 ? -1. : 1., (k == 0 || k == 2) ? -1. : 1.); for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) { vec3 t = tx(p + e * g * vec2(float(x), float(y))).rgb; m[k] += t; s[k] += t * t; } } vec3 best = m[0]; float lo = 9e9; for (int k = 0; k < 4; k++) { m[k] /= 16.; vec3 v = abs(s[k] / 16. - m[k] * m[k]); float w = v.r + v.g + v.b; if (w < lo) { lo = w; best = m[k]; } } vec4 c = tx(p); c.rgb = mix(c.rgb, mix(vec3(lum(best)), best, 1.16), uAmt); return c; }

//@ mirror | Mirror | Shape | 1 .5 .5
vec4 fx(vec2 p) { return tx(vec2(.5 - abs(p.x - .5), p.y)); }
//@ mirrorv | Reflection | Shape | 1 .5 .5
vec4 fx(vec2 p) { float y = p.y < .4 ? .8 - p.y : p.y; vec2 q = vec2(p.x + (p.y < .4 ? (vn(vec2(p.x * 9., p.y * 60. - uTime * 2.)) - .5) * .03 * (.4 - p.y) * 2.5 : 0.), y); vec4 c = tx(q); c.rgb *= p.y < .4 ? .55 + .4 * p.y / .4 : 1.; return c; }
//@ kaleido | Kaleidoscope | Shape | .8 .3 .5
vec4 fx(vec2 p) { vec2 q = sq(p); float r = length(q), a = atan(q.y, q.x) + uTime * .35 * uSpeed; float n = 6.; float s = 2. * PI / n; a = abs(mod(a, s) - s * .5); vec2 k = vec2(cos(a), sin(a)) * r * (.55 + .45 * uSize); vec2 asp = uRes.x < uRes.y ? vec2(1., uRes.x / uRes.y) : vec2(uRes.y / uRes.x, 1.); return tx(.5 + (k - vec2(.12, 0.)) * asp); }
//@ split3 | Split 3 | Shape | 1 .5 .5
vec4 fx(vec2 p) { float y = fract(p.y * 3.); float k = floor(p.y * 3.); vec4 c = tx(vec2(p.x, .5 + (y - .5) / 3.)); float g = lum(c.rgb); if (k != 1.) c.rgb = mix(c.rgb, vec3(g), .85); return c * vec4(vec3(step(.006, y) * step(y, .994)), 1.); }
//@ quad | Grid 4 | Shape | 1 .5 .5
vec4 fx(vec2 p) { return tx(fract(p * 2.)); }
//@ grid9 | Grid 9 | Shape | 1 .5 .5
vec4 fx(vec2 p) { vec2 id = floor(p * 3.); vec4 c = tx(fract(p * 3.)); float k = mod(tick(2. + 6. * uSpeed), 9.); if (id.x + id.y * 3. == k) c.rgb = c.a - c.rgb; return c; }
//@ slices | Slices | Shape | .6 .5 .5
vec4 fx(vec2 p) { float n = floor(mix(5., 18., uSize)); float k = floor(p.x * n); float d = (mod(k, 2.) * 2. - 1.) * .14 * uAmt * sin(uTime * (1. + 5. * uSpeed)); return tx(vec2(p.x, 1. - abs(1. - abs(p.y + d)))); }
//@ ripple | Ripple | Shape | .5 .5 .5
vec4 fx(vec2 p) { vec2 q = sq(p); float r = length(q); float w = sin(r * mix(60., 18., uSize) - uTime * (3. + 9. * uSpeed)) * exp(-r * 1.5); vec2 d = normalize(q + 1e-5) * w * .03 * uAmt; vec4 c = tx(p + d); c.rgb += w * .09 * uAmt * c.a; return c; }
//@ heat | Heat haze | Shape | .5 .5 .5
vec4 fx(vec2 p) { float t = uTime * (.6 + 2. * uSpeed); vec2 q = p * vec2(9., 16.) * (1.6 - uSize); vec2 d = vec2(vn(q + vec2(0., -t * 2.)) - .5, vn(q + vec2(7., -t * 2.2)) - .5) * vec2(.03, .02) * uAmt; return tx(p + d); }
//@ swirl | Swirl | Shape | .5 .4 .5
vec4 fx(vec2 p) { vec2 q = p - .5; q.x *= uRes.x / uRes.y; float r = length(q); float a = 5. * uAmt * smoothstep(.25 + .4 * uSize, 0., r) * sin(uTime * (.5 + 2. * uSpeed)); q = mat2(cos(a), sin(a), -sin(a), cos(a)) * q; q.x *= uRes.y / uRes.x; return tx(q + .5); }

//@ rain | Rain | Weather | .6 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); float s = 0.; for (int l = 0; l < 3; l++) { float f = float(l); vec2 g = vec2(q.x + q.y * .12, q.y) * vec2(26. + 16. * f, 2.2 + f * .7); g.y += uTime * (5. + 7. * uSpeed) * (1. + f * .25) + h1(floor(g.x) + f * 9.) * 9.; vec2 id = floor(g); vec2 k = fract(g); float len = .25 + .3 * h2(id + 3.); s += step(.52, h2(id + f)) * smoothstep(.13, 0., abs(k.x - .5)) * smoothstep(0., .1, k.y) * smoothstep(len, len * .4, k.y) * (.55 - .12 * f); } c.rgb = mix(c.rgb, c.rgb * vec3(.76, .84, .93), .55 * uAmt); c.rgb += s * .5 * uAmt * c.a; return c; }
//@ snow | Snow | Weather | .7 .4 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); float s = 0.; for (int l = 0; l < 5; l++) { float f = float(l); float z = 3. + f * 2.4; vec2 g = q * z; g.y += uTime * (.5 + 1.2 * uSpeed) * (1.4 - f * .13); g.x += .25 * sin(uTime * .7 + f * 2. + g.y * .5); vec2 id = floor(g); vec2 k = fract(g) - .5 - (vec2(h2(id + f), h2(id + f + 7.)) - .5) * .65; float r = (.06 + .09 * h2(id + 3.)) * (.6 + .8 * uSize); s += smoothstep(r, r * .25, length(k)) * step(.35, h2(id + 11.)) * (1. - f * .12); } c.rgb = scr(c.rgb, vec3(s) * uAmt * .95 * c.a); return c; }
//@ haze | Haze | Weather | .5 .4 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); float t = uTime * (.05 + .25 * uSpeed); float n = fbm(q * 2.2 + vec2(t, 0.) + fbm(q * 3. - t) * .7); float m = smoothstep(.28, .8, n) * smoothstep(1.05, -.1, p.y); c.rgb = mix(c.rgb, vec3(.93, .94, .96) * c.a, m * uAmt * .85); return c; }
//@ dust | Dust motes | Weather | .7 .3 .4
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); float s = 0.; for (int l = 0; l < 4; l++) { float f = float(l); vec2 g = q * (3.5 + f * 2.5) + vec2(sin(uTime * .3 + f), uTime * .16 * (.4 + uSpeed)) * (1. - f * .15); vec2 id = floor(g); vec2 k = fract(g) - .5 - (vec2(h2(id + f), h2(id + f + 5.)) - .5) * .7; float tw = .5 + .5 * sin(uTime * (.6 + h2(id)) + h2(id + 2.) * 6.28); s += smoothstep(.05 + .07 * uSize * h2(id + 8.), 0., length(k)) * tw * step(.5, h2(id + 4.)); } c.rgb = scr(c.rgb, vec3(1., .92, .74) * s * uAmt * .9 * c.a); return c; }
//@ embers | Embers | Weather | .8 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); vec3 s = vec3(0); for (int l = 0; l < 4; l++) { float f = float(l); vec2 g = q * (4. + f * 2.2); g.y -= uTime * (.9 + 1.8 * uSpeed) * (1.2 - f * .15); g.x += .35 * sin(g.y * 1.3 + f * 4. + uTime); vec2 id = floor(g); vec2 k = fract(g) - .5 - (vec2(h2(id + f), h2(id + f + 5.)) - .5) * .6; float d = length(k * vec2(1., .55)); float fl = .55 + .45 * sin(uTime * 13. * h2(id + 1.) + h2(id) * 9.); s += (vec3(1., .78, .4) * smoothstep(.045, .01, d) + vec3(1., .3, .06) * smoothstep(.16, 0., d) * .5) * fl * step(.6, h2(id + 6.)); } c.rgb = scr(c.rgb, s * uAmt * c.a); return c; }
//@ confetti | Confetti | Weather | .9 .5 .5
vec4 fx(vec2 p) { vec4 c = tx(p); vec2 q = sq(p); for (int l = 0; l < 3; l++) { float f = float(l); vec2 g = q * (4.2 + f * 1.8); g.y += uTime * (1. + 1.8 * uSpeed) * (1.15 - f * .12); g.x += .3 * sin(uTime + f * 3. + floor(g.y)); vec2 id = floor(g); if (h2(id + f * 3.) < .45) continue; vec2 k = fract(g) - .5 - (vec2(h2(id + 1.), h2(id + 2.)) - .5) * .5; float a = uTime * (2. + 3. * h2(id + 5.)) + h2(id) * 6.28; k = mat2(cos(a), sin(a), -sin(a), cos(a)) * k; float w = .16 * (.6 + .8 * uSize), h = w * .55 * abs(cos(uTime * 4. + h2(id + 9.) * 6.28)) + .006; float m = smoothstep(.012, 0., max(abs(k.x) - w, abs(k.y) - h)); vec3 col = .5 + .5 * cos(6.28 * (h2(id + 7.) + vec3(0., .36, .68))); col = mix(col, vec3(1., .8, .18), step(.7, h2(id + 8.))); c.rgb = mix(c.rgb, col * (.72 + .28 * abs(cos(a))) * c.a, m * uAmt); } return c; }
