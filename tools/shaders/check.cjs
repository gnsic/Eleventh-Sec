// Geçiş shader'larını WebGL2 (GLSL ES 3.00, Android ile aynı dil) üzerinde sınar.
// Kullanım: node tools/shaders/check.cjs [çıktı.png]
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const root = path.join(__dirname, '../..');
const glsl = fs.readFileSync(path.join(root, 'app/src/main/res/raw/transitions.glsl'), 'utf8');
const kotlin = fs.readFileSync(path.join(root, 'core/src/main/kotlin/com/gnsic/eleventhsec/core/model/Transition.kt'), 'utf8');

const sections = {};
for (const part of glsl.split(/^\/\/! /m).slice(1)) {
  const end = part.indexOf('\n');
  sections[part.slice(0, end).trim()] = part.slice(end + 1);
}
const names = [...kotlin.matchAll(/^\s+([A-Z_]+)\(TransitionGroup/gm)].map((m) => m[1]);

(async () => {
  const missing = names.filter((n) => !sections[n]);
  const extra = Object.keys(sections).filter((n) => !['COMMON', 'MAIN', ...names].includes(n));
  if (missing.length || extra.length) throw new Error(`eksik: ${missing} fazla: ${extra}`);

  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1500, height: 1000 } });
  page.on('console', (m) => console.log('  tarayıcı:', m.text()));
  const result = await page.evaluate(({ sections, names }) => {
    const W = 192, H = 108, STEPS = [0, 0.12, 0.3, 0.5, 0.7, 0.88, 1];
    const canvas = new OffscreenCanvas(W, H);
    const gl = canvas.getContext('webgl2', { premultipliedAlpha: true, alpha: true, preserveDrawingBuffer: true });
    const picture = (label, c1, c2, inset) => {
      const c = new OffscreenCanvas(W, H).getContext('2d');
      const g = c.createLinearGradient(0, 0, W, H);
      g.addColorStop(0, c1); g.addColorStop(1, c2);
      c.fillStyle = g; c.fillRect(inset, inset, W - 2 * inset, H - 2 * inset);
      c.strokeStyle = '#fff8'; for (let x = 0; x < W; x += 16) c.strokeRect(x + .5, inset, 16, H - 2 * inset);
      c.fillStyle = '#fff'; c.font = 'bold 72px sans-serif'; c.textAlign = 'center'; c.fillText(label, W / 2, H * .74);
      return c.getImageData(0, 0, W, H);
    };
    const texture = (unit, image) => {
      gl.activeTexture(gl.TEXTURE0 + unit);
      gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
      gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, true);
      gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, image);
      for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v);
    };
    const compile = (body) => {
      const p = gl.createProgram();
      const add = (type, src) => { const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); gl.attachShader(p, s); };
      add(gl.VERTEX_SHADER, `#version 300 es
        out vec2 vUv; void main() { vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1); vUv = c; gl_Position = vec4(c * 2.0 - 1.0, 0.0, 1.0); }`);
      add(gl.FRAGMENT_SHADER, sections.COMMON + body + sections.MAIN);
      gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p));
      gl.useProgram(p);
      gl.uniform1i(gl.getUniformLocation(p, 'uFrom'), 0); gl.uniform1i(gl.getUniformLocation(p, 'uTo'), 1);
      gl.uniform2f(gl.getUniformLocation(p, 'uSize'), W, H);
      return (progress) => {
        gl.viewport(0, 0, W, H); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT);
        gl.uniform1f(gl.getUniformLocation(p, 'uProgress'), progress); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
        const out = new Uint8Array(W * H * 4); gl.readPixels(0, 0, W, H, gl.RGBA, gl.UNSIGNED_BYTE, out); return out;
      };
    };
    const problems = [];
    const sheet = document.createElement('canvas');
    const cols = 2, rowH = 62, cellW = 100;
    sheet.width = cols * (cellW * STEPS.length + 50); sheet.height = Math.ceil(names.length / cols) * (rowH + 14) + 4;
    const s = sheet.getContext('2d'); s.fillStyle = '#222'; s.fillRect(0, 0, sheet.width, sheet.height);
    // Hem tam kareyi kaplayan hem de çevresi saydam (küçük resim) klipler denenir.
    for (const inset of [0, 20]) {
      texture(0, picture('A', '#0a4da2', '#36c2ce', inset));
      texture(1, picture('B', '#b8430f', '#f2c14e', inset ? inset + 8 : 0));
      const plainA = compile('vec4 transition(vec2 uv, float p) { return from(uv); }')(0);
      const plainB = compile('vec4 transition(vec2 uv, float p) { return to(uv); }')(0);
      const worst = (x, y) => { let m = 0; for (let i = 0; i < x.length; i++) m = Math.max(m, Math.abs(x[i] - y[i])); return m; };
      names.forEach((name, i) => {
        const draw = compile(sections[name]);
        const d0 = worst(draw(0), plainA), d1 = worst(draw(1), plainB);
        if (d0 > 0) problems.push(`${name} inset=${inset}: p=0 ilk klipten farklı (${d0})`);
        if (d1 > 0) problems.push(`${name} inset=${inset}: p=1 ikinci klipten farklı (${d1})`);
        for (const p of STEPS) { const px = draw(p); for (let k = 0; k < px.length; k += 4) if (Math.max(px[k], px[k + 1], px[k + 2]) > px[k + 3] + 1) { problems.push(`${name} p=${p}: renk alfadan büyük`); break; } }
        const mid = draw(0.5); if (worst(mid, plainA) === 0 || worst(mid, plainB) === 0) problems.push(`${name}: ortada değişim yok`);
        if (inset) return;
        const x0 = (i % cols) * (cellW * STEPS.length + 50) + 4, y0 = Math.floor(i / cols) * (rowH + 14) + 14;
        s.fillStyle = '#ddd'; s.font = '11px sans-serif'; s.fillText(name, x0, y0 - 3);
        STEPS.forEach((p, k) => { draw(p); s.drawImage(canvas, x0 + k * cellW, y0, 96, 54); });
      });
    }
    return { problems, png: sheet.toDataURL('image/png'), renderer: gl.getParameter(gl.VERSION) };
  }, { sections, names });
  await browser.close();
  if (process.argv[2]) fs.writeFileSync(process.argv[2], Buffer.from(result.png.split(',')[1], 'base64'));
  console.log(`${names.length} geçiş, ${result.renderer}`);
  if (result.problems.length) { console.log(result.problems.join('\n')); process.exit(1); }
  console.log('tamam: hepsi derlendi, uçlar piksel piksel eşit');
})().catch((e) => { console.error(String(e)); process.exit(1); });
