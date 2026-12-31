'use strict';
(function (root) {
  if (typeof document === 'undefined') {
    root.NavThemes = {
      VALID_KEYS: [
        'glass', 'ink', 'orbit', 'train', 'jelly', 'flower', 'peak',
        'flame', 'leaf', 'bolt', 'lotus', 'fish', 'sunset',
      ],
      list: () => [],
    };
    return;
  }

  const { PI, sin, cos, abs, pow, exp, floor, atan2 } = Math;
  const TAU = 2 * PI;
  const CX = 333;
  const mod = (a, n) => ((a % n) + n) % n;
  const frac = (a) => a - floor(a);
  const hash = (i) => frac(sin(i * 87.32 + 34.1) * 43758.578);
  const noise = Float32Array.from({ length: 8192 }, (_, i) => hash(i + 17));
  const rnd = (i) => noise[i & 8191];
  const dpr = Math.min(2, Math.max(1.5, window.devicePixelRatio || 1));

  let c = null;

  function surface(w, h, drawFn, scale = dpr) {
    const cv = document.createElement('canvas');
    const prev = c;
    cv.width = Math.ceil(w * scale);
    cv.height = Math.ceil(h * scale);
    c = cv.getContext('2d');
    c.scale(cv.width / w, cv.height / h);
    c.lineCap = 'round';
    c.lineJoin = 'round';
    if (drawFn) drawFn();
    c = prev;
    return cv;
  }

  const stamp = (img, x, y, w, h) => c.drawImage(img, x, y, w, h);
  function gradient(g, cols) {
    cols.forEach((s, i) => g.addColorStop(i / (cols.length - 1), s));
    return g;
  }
  const grad = (x, y, u, v, ...cols) => gradient(c.createLinearGradient(x, y, u, v), cols);
  function rect(x, y, w, h, col) {
    c.fillStyle = col;
    c.fillRect(x, y, w, h);
  }
  function sky(...cols) {
    rect(0, 0, 364, 62, grad(0, 0, 0, 62, ...cols));
  }
  function fill(col) {
    c.fillStyle = col;
    c.fill();
  }
  function stroke(col, w = 1) {
    c.lineWidth = w;
    c.strokeStyle = col;
    c.stroke();
  }
  function line(x, y, u, v, col, w = 1) {
    c.beginPath();
    c.moveTo(x, y);
    c.lineTo(u, v);
    stroke(col, w);
  }
  function oval(x, y, r, col, h = r, angle = 0) {
    c.beginPath();
    c.ellipse(x, y, r, h, angle, 0, TAU);
    fill(col);
  }
  function ring(x, y, r, col, w = 1, h = r, a = 0, start = 0, end = TAU) {
    c.beginPath();
    c.ellipse(x, y, r, h, a, start, end);
    stroke(col, w);
  }
  function local(x, y, a, fn) {
    c.save();
    c.translate(x, y);
    if (a) c.rotate(a);
    fn();
    c.restore();
  }
  function add() {
    c.globalCompositeOperation = 'lighter';
  }
  function normal() {
    c.globalCompositeOperation = 'source-over';
  }

  const sprites = new Map();
  function glow(x, y, r, col, h = r, alpha = 1) {
    let s = sprites.get(col);
    if (!s) {
      s = surface(
        96,
        96,
        () =>
          rect(
            0,
            0,
            96,
            96,
            gradient(c.createRadialGradient(48, 48, 0, 48, 48, 48), [
              col,
              col + '8f',
              col + '3a',
              col + '0f',
              col + '00',
            ]),
          ),
        1,
      );
      sprites.set(col, s);
    }
    const a = c.globalAlpha;
    c.globalAlpha = a * alpha;
    stamp(s, x - r, y - h, 2 * r, 2 * h);
    c.globalAlpha = a;
  }

  function star(x, y, r, col) {
    glow(x, y, r * 3, col);
    line(x - r * 1.5, y, x + r * 1.5, y, '#fff9', 0.65);
    line(x, y - r, x, y + r, '#fff', 0.7);
    oval(x, y, 0.85, 'white');
  }

  function dust(t, n, col, vx, vy, size = 1, width = 364) {
    add();
    for (let i = 0; i < n; i++) {
      const z = 0.24 + rnd(i + 381);
      const x = mod(rnd(i) * width + t * vx * z, width);
      const y = mod(rnd(i + 90) * 72 + vy * t * z, 72) - 5;
      c.globalAlpha = 0.58 + 0.4 * sin(i * 37 + t * 2 * z);
      if (i % 8 === 0) glow(x, y, 5 * size * z, col);
      rect(x, y, z * size, z * size, col);
    }
    c.globalAlpha = 1;
    normal();
  }

  function tail(x, y, dx, dy, col, w = 1) {
    const g = grad(x - dx, y - dy, x, y, col + '00', col + '62', col);
    line(x - dx, y - dy, x, y, g, w * 2.6);
    line(x - dx * 0.65, y - dy * 0.65, x, y, g, w);
    glow(x, y, w * 5, col, w * 2);
    oval(x, y, w * 1.6, '#fff', w * 0.58, atan2(dy, dx));
  }

  function orb(col, bgBase = '#070722') {
    rect(299, 0, 65, 62, bgBase);
    glow(CX, 31, 43, col, 43, 0.86);
    oval(CX, 31, 20, bgBase + 'a0');
  }

  function base(drawFn) {
    const bg = surface(364, 62, drawFn);
    return () => stamp(bg, 0, 0, 364, 62);
  }

  function mountains(y, h, col, seed, ice = false) {
    let last = y;
    for (let x = 0; x <= 304; x += 3) {
      const a = y - h * (0.48 + 0.17 * sin(x * 0.14 + seed) + 0.26 * cos(x * 0.049 + seed) + 0.16 * rnd(seed + x));
      c.beginPath();
      c.moveTo(x, last);
      c.lineTo(x + 3, a);
      c.lineTo(x + 3, 66);
      c.lineTo(x, 66);
      fill(col);
      if (ice) line(x, last, x + 3, a, a > last ? '#61dfedbd' : '#bbcfff85', 1 + rnd(x) * 1.6);
      last = a;
    }
  }

  function water(t, y, sun, col, w = 294) {
    add();
    for (let i = 0; i < 95; i++) {
      const k = frac(rnd(310 + i) + t * 0.11);
      const x = mod(rnd(i) * w + sin(i + t) * 3, w);
      const d = abs(x - sun);
      c.globalAlpha = (0.25 + 0.7 * pow(abs(sin(t * 1.6 + i)), 3)) * (d < 14 + 30 * k ? 0.86 : 0.38);
      rect(x, y + k * (63 - y), rnd(i + 23) * (5 + 9 * k) + 0.8, 0.4 + k * 0.67, d < 10 + k * 28 ? '#ffd79f' : col);
    }
    c.globalAlpha = 1;
    normal();
  }

  // 01 水墨山水
  function inkLandscape() {
    const paper = base(() => {
      sky('#a6b2ae', '#e0dbc7', '#c2cdc4', '#5d7475');
      for (let i = 0; i < 2800; i++)
        rect(rnd(i) * 364, rnd(i + 3030) * 62, 1.4, 0.75, i % 2 ? '#37444012' : '#fff9e51a');
    });
    const layers = [0, 1, 2].map((k) =>
      surface(340, 62, () => {
        const ink = ['#6e8485', '#455f65', '#213e44'][k];
        for (let j = 0; j < 11; j++) {
          const x = 11 + j * 31 + 14 * rnd(j + 11 * k);
          const w = 14 + 24 * rnd(j + 91);
          const foot = 38 + k * 4;
          const peak = foot - (11 + 24 * rnd(j * 9 + k + 23)) * (0.3 + 0.7 * Math.min(1, abs(x - 164) / 53));
          const height = (p) =>
            foot -
            (foot - peak) * exp(-p * p * 4.8) * (1 + 0.09 * sin(p * 17 + j) + 0.07 * sin(p * 33 + k)) -
            0.95 * rnd(floor(80 * p) + j);
          c.beginPath();
          c.moveTo(x - w, foot);
          for (let a = -w; a < w; a += 0.8) c.lineTo(x + a, height(a / w));
          c.lineTo(x + w, foot);
          fill(grad(0, peak, 0, foot, ink, ink + 'c8', ink + '04'));
          for (let i = 0; i < 65; i++) {
            const p = (rnd(i + j * 68) - 0.5) * 1.28;
            const u = x + p * w;
            const v = height(p);
            line(u, v, u - 2 - rnd(i) * 4, v + (foot - v) * rnd(312 + i), i % 4 ? '#14292918' : '#f2ead036', 0.38 + rnd(i) * 0.7);
            if (k === 2 && i % 4 === 0) oval(u, v, 1.1, '#142928a3', 0.72);
          }
        }
      }),
    );
    const pine = surface(62, 62, () => {
      for (const side of [1, -1]) {
        local(31, 31, 0, () => {
          c.scale(side, 1);
          c.beginPath();
          c.moveTo(36, 25);
          c.quadraticCurveTo(24, 7, 18, 5);
          c.lineTo(11, 6);
          stroke('#152625', 1.8);
          for (let j = 0; j < 8; j++) {
            const x = 12 + 2.4 * j;
            const y = 5 + sin(j * 3) * 4 + j;
            line(x, y, x + 3, y - 8, '#26332e', 1);
            for (let i = 0; i < 22; i++) oval(x + 6 * (rnd(22 * j + i) - 0.5), y - 8 + 3 * rnd(253 + i), 1.5, '#1c332eb9', 0.87);
          }
        });
      }
    });
    return (t) => {
      paper();
      const sun = 148 + sin(t * 0.21) * 3;
      oval(sun, 16, 9, '#c1503c');
      for (let k = 0; k < 3; k++) {
        stamp(layers[k], -18 + (4 + k * 5) * sin(0.22 * t + 0.42 * k), 0, 340, 62);
        for (let j = 0; j < 4; j++) glow(mod(j * 89 + (k + 1) * t * 4, 414) - 58, 25 + k * 8 + sin(t * 0.42 + j) * 2, 71, '#faf4df', 5, 0.6);
      }
      rect(0, 43, 295, 19, grad(0, 43, 0, 62, '#96a7a8', '#536872', '#263e43'));
      for (let i = 0; i < 57; i++) {
        const x = mod(300 * rnd(230 + i) + sin(i + t) * 3, 300);
        rect(x, 44 + rnd(i) * 17, 1 + 11 * rnd(i + 813), 0.65, abs(x - sun) < 13 ? '#e991739a' : '#d9e3d781');
      }
      const bx = 135 + sin(t * 0.31) * 42;
      const by = 51 + sin(t * 1.4) * 0.65;
      local(bx, by, 0, () => {
        c.beginPath();
        c.moveTo(-14, -2);
        c.quadraticCurveTo(-1, 1, 14, -2);
        c.quadraticCurveTo(7, 5, -9, 3);
        fill('#112729');
        oval(-3, -1, 6, '#2c3733', 3.2);
        oval(6, -6, 1, '#102328');
        line(6, -4, 5, 0, '#142724', 1.8);
        line(8, -6, 12, 3, '#1c3232', 0.75);
      });
      for (let j = 0; j < 6; j++) {
        const x = mod(98 + t * 8 + j * 11, 322) - 16;
        const y = 8 + 4 * sin(t * 0.7 + j * 0.6) + rnd(j) * 6;
        const wing = 1.7 * sin(t * 3.9 + j);
        c.beginPath();
        c.moveTo(x - 3, y - wing);
        c.lineTo(x, y + 1);
        c.lineTo(x + 3, y - wing);
        stroke('#1e3434', 0.9);
      }
      rect(300, 0, 64, 62, grad(0, 0, 0, 62, '#8fa4a4', '#ede4ce', '#455b5c'));
      oval(CX, 27 + sin(t * 0.45) * 2, 16, '#b84632');
      for (let i = 0; i < 4; i++) glow(CX + sin(t * 0.6 + i) * 23, 18 + i * 7, 30, '#ede7d2', 3, 0.58);
      stamp(pine, 302, 0, 62, 62);
      for (let i = 0; i < 12; i++) rect(304 + 5 * i, 47 + sin(i * 0.45 + t * 0.8) * 3, 10, 1, '#21363977');
      for (let i = 0; i < 4; i++) rect(319 + sin(i + t) * 5, 49 + i * 2.4, 17 - i * 3, 0.8, '#e8c2a5');
    };
  }

  // 02 引力星环
  function vortex(x, y, r, t) {
    local(x, y, -0.2, () => {
      add();
      glow(0, 0, r * 2.6, '#7934ff');
      glow(0, 0, r * 2.8, '#ff6e38', r * 0.4);
      for (let j = 0; j < 12; j++) {
        const a = j * 2 + t * (1 + j * 0.09);
        const s = r * (1.04 + j * 0.044);
        ring(0, 0, s, j % 2 ? '#fff2b5' : '#ff712f', j % 3 ? 0.65 : 1.25, s * 0.93, 0, a, a + 2.1);
      }
      normal();
      oval(0, 0, r, '#05041a');
      ring(0, 0, r, '#fff9ba', 1.4);
      add();
      for (let j = 0; j < 16; j++) {
        const a = t * (1.2 + j * 0.044) + j * 7.3;
        const b = r * (1.4 + j * 0.24);
        ring(0, 0, b, j % 2 ? '#ffa341bb' : '#d051ffb0', 0.4 + rnd(20 + j), r * (0.13 + j * 0.032), 0, j % 4 === 1 ? 0 : a, j % 4 === 1 ? PI : a + 1.8);
      }
      glow(-r, 1, r, '#ff7626', 3);
      glow(r, -1, r * 1.6, '#ffad44', 3);
      normal();
    });
  }
  function galaxy() {
    const bg = base(() => {
      sky('#0a0629', '#261058', '#110728');
      add();
      for (let i = 0; i < 145; i++) {
        const x = rnd(i) * 364;
        const y = 30 + sin(x * 0.044) * 16 + (rnd(i + 163) - 0.5) * 26;
        glow(x, y, rnd(i + 12) * 20 + 2, i % 3 ? '#4824af' : '#a342cc', 3 + rnd(i + 61) * 15, 0.36);
      }
      for (let i = 0; i < 640; i++) rect(rnd(i) * 364, rnd(i + 640) * 62, 0.4 + rnd(i + 143), 0.8, '#ebdafaac');
      normal();
    });
    return (t) => {
      bg();
      dust(t, 63, '#bcb6ff', -6, 1);
      add();
      for (let j = 0; j < 3; j++) {
        const x = mod(116 * j + 50 - t * 64, 416) - 62;
        tail(x, 59 - mod(132 - x, 290) * 0.21, 51, -11, '#a395ff', 0.84);
      }
      normal();
      vortex(145 + sin(t * 0.35) * 5, 29, 15.5, t);
      orb('#6921cc');
      local(CX, 31, 0, () => {
        add();
        for (let i = 0; i < 24; i++) {
          const a = i * 3.62 + t * (i % 2 ? 0.93 : 1.22);
          const r = 11 + i * 0.95;
          ring(0, 0, r, i % 3 ? '#ab62ff' : '#ffb56c', 0.85, r * 0.86, a * 0.19, a, a + 2.65);
          glow(cos(a * 1.19) * r, sin(a * 1.19) * r, 3.5, '#a082ff');
        }
        normal();
        oval(0, 0, 12, '#10052f');
        ring(0, 0, 12, '#ffd7ae', 1.1);
      });
    };
  }

  // 03 海上列车
  function train() {
    const bg = base(() => {
      sky('#3757bb', '#f388a5', '#ffbe6d', '#445cba');
      glow(165, 24, 96, '#ffbc62', 31);
      for (let i = 0; i < 32; i++) oval(rnd(i) * 295, 5 + rnd(i + 82) * 14, 3 + rnd(31 + i) * 31, '#ffdfba69', 0.5 + rnd(i + 20) * 1.75, -0.047);
      oval(151, 23, 12, '#fff5b6');
      mountains(37, 12, '#884d7c', 51);
      rect(0, 35, 300, 27, grad(0, 35, 0, 62, '#fda582', '#546bc3', '#222c77'));
      glow(154, 41, 37, '#ffbd6b', 26);
      for (let i = 0; i < 16; i++) rect(i * 24, 40, 3, 16, '#181638');
      rect(0, 38, 300, 3, '#211939');
    });
    const cars = surface(188, 20, () => {
      for (let j = 0; j < 4; j++) {
        const x = 47 * j;
        rect(x, 4, 46, 13, '#43234b');
        rect(x + 3, 2, 36, 2, '#332443');
        rect(x, 5, 46, 7, '#f8ac77');
        rect(x, 13, 46, 1, '#f56837');
        for (let i = 0; i < 7; i++) {
          rect(x + 2 + i * 6.2, 6, 4.6, 5, i % 4 ? '#46294b' : '#fffbad');
          rect(x + 2 + i * 6.2, 9, 4.5, 1, '#ffe1a3');
        }
        rect(x + 6, 17, 33, 2, '#1a152e');
      }
      glow(186, 12, 9, '#ffd985');
    });
    return (t) => {
      bg();
      water(t, 36, 153, '#a297ff');
      const x = mod(t * 29 + 156, 345) - 188;
      stamp(cars, x, 20, 188, 20);
      stamp(cars, x + 345, 20, 188, 20);
      line(0, 13, 295, 13, '#492744', 0.85);
      for (let i = 0; i < 5; i++) {
        const p = mod(72 * i - 17 * t, 360) - 24;
        rect(p, 5, 1.6, 37, '#291b42');
        line(p - 4, 10, p + 9, 10, '#26193e', 1.4);
        line(p, 18, p + 9, 10, '#241c3b', 0.8);
      }
      for (let i = 0; i < 4; i++) {
        const bx = mod(i * 33 + t * 9, 308);
        const by = 6 + sin(i + t) * 3;
        line(bx - 3, by - 1, bx, by + 1, '#442342');
        line(bx, by + 1, bx + 3, by - 1, '#442342');
      }
      rect(300, 0, 64, 62, grad(300, 0, 300, 62, '#6e48ae', '#ff844c', '#ffb159', '#4936ac'));
      glow(CX, 30, 32, '#ffae3f');
      oval(CX, 30 + sin(t * 0.36) * 3, 16, '#fff8b1');
      rect(300, 38, 64, 24, grad(0, 38, 0, 62, '#ff804b', '#7f3378'));
      for (let i = 0; i < 14; i++) {
        const y = 39 + i * 1.6;
        const w = 11 * rnd(i + 15) + 3;
        rect(CX - w / 2 + sin(i + t * 3) * 4, y, w, 0.95, '#ffdc8d');
      }
      add();
      glow(CX, 38, 29, '#f07f24', 4, 0.7);
      for (let i = 0; i < 20; i++) {
        const a = i * 19 + t * 2.3;
        rect(304 + 3 * i + cos(a), 40 + rnd(i) * 16, 3.8, 0.7, '#ffd9a49e');
      }
      normal();
    };
  }

  // 04 深海浮光
  function medusa(x, y, r, t, col) {
    local(x, y, 0.19 * sin(t * 0.8 + x / 90), () => {
      const k = sin(t) * 0.12 + 1;
      c.scale((r / 12) * k, r / 12 / k);
      add();
      glow(0, 0, 23, col, 20, 0.72);
      for (let j = -4; j <= 4; j++) {
        const l = 17 + rnd(21 + j) * 22;
        c.beginPath();
        c.moveTo(j * 2, 0);
        for (let a = 0; a <= l; a += 2) c.lineTo(j * 2 + sin(a * 0.29 - t * 2 + j * 0.63) * a * 0.13 + a * 0.08, a);
        stroke(j % 2 ? '#9dfbffac' : col + 'e0', j % 3 ? 0.65 : 1.4);
      }
      c.beginPath();
      c.moveTo(-12, 1);
      c.bezierCurveTo(-12, -18, 12, -18, 12, 1);
      c.bezierCurveTo(6, 5, -5, 5, -12, 1);
      fill(grad(0, -13, 0, 5, '#bfffff', col + '33', col + '99'));
      stroke(col, 1.4);
      for (let j = -2; j <= 2; j++) {
        c.beginPath();
        c.moveTo(0, -13);
        c.quadraticCurveTo(j * 6, -8, j * 4, 1);
        stroke('#ffddff9c', 0.55);
      }
      ring(0, 1, 12, '#cfffff', 1, 2.5);
      normal();
    });
  }
  function sea() {
    const bg = base(() => {
      sky('#087dc1', '#053187', '#081043', '#04092b');
      for (let i = 0; i < 24; i++) {
        const x = rnd(i) * 330;
        c.beginPath();
        c.moveTo(x, -1);
        c.lineTo(x + 4, -1);
        c.lineTo(x - 8, 65);
        c.lineTo(x - 35, 65);
        fill(grad(0, 0, 0, 62, '#64ffff40', '#00adff00'));
      }
      for (let i = 0; i < 67; i++) {
        const x = rnd(i) * 302;
        line(x, 65, x + sin(i) * 5, 57 - rnd(i + 82) * 14, '#031438bc', 1 + rnd(i + 1) * 5);
      }
    });
    return (t) => {
      bg();
      orb('#1347cb', '#041544');
      for (let i = 0; i < 6; i++) {
        const x = mod(11 + i * 52 - t * 5, 335) - 19;
        medusa(x, 23 + 12 * sin(i * 4 - t * 0.86), [7, 13, 6, 11, 8, 13][i], t * 2.5 + i, i % 2 ? '#ff46cf' : '#1efbff');
      }
      medusa(CX, 24 + sin(t * 2) * 3, 18, t * 2.35, '#4cc9fb');
      dust(t, 66, '#72eafd', -2, -12, 1.35);
      for (let j = 0; j < 15; j++) {
        const x = rnd(j + 56) * 364 + sin(t + j) * 3;
        const y = mod(j * 12 - t * (6 + j * 0.5), 69) - 4;
        ring(x, y, 1 + rnd(j) * 1.5, '#a1fbff91', 0.55);
      }
    };
  }

  // 05 落樱神社
  function petal(x, y, r, a, col) {
    local(x, y, a, () => {
      c.scale(r, 0.35 * r + 0.6 * r * abs(sin(a * 1.43)));
      c.beginPath();
      c.moveTo(-1, 0);
      c.quadraticCurveTo(0.2, -1.25, 1, -0.24);
      c.lineTo(0.7, 0);
      c.quadraticCurveTo(1.45, 0.82, -0.24, 0.54);
      fill(col);
    });
  }
  function sakura() {
    const bg = base(() => {
      sky('#712361', '#de5a91', '#ffa9a3', '#5d2879');
      glow(142, 25, 76, '#ffdaa2', 35);
      oval(151, 23, 16, '#fff1cb');
      mountains(56, 28, '#99477f', 2);
      mountains(69, 31, '#422052', 84);
      for (let i = 0; i < 9; i++) {
        const x = i * 36;
        line(x, 0, x + 16, -2, '#381338', 5);
        for (let j = 0; j < 54; j++) {
          const a = x + rnd(i * 54 + j) * 39;
          const b = rnd(i * 54 + j + 27) * (6 + 12 * pow(cos(x * 0.024), 2));
          oval(a, b, 1 + rnd(j) * 3, ['#c03266', '#f366a0', '#ffabc2', '#9e245c'][j % 4], 1 + rnd(j) * 2);
        }
      }
      for (const x of [133, 159]) {
        line(x, 16, x + (x > 145 ? 2 : -2), 58, '#441734', 5);
        line(x - 1, 16, x + (x > 145 ? 1 : -3), 58, '#ef4737', 2);
      }
      line(126, 26, 166, 26, '#601639', 3);
      line(146, 18, 146, 26, '#51143f', 3);
      line(122, 17, 170, 17, '#a12534', 4);
      c.beginPath();
      c.moveTo(119, 12);
      c.quadraticCurveTo(146, 18, 173, 12);
      stroke('#381438', 3.5);
      for (let x = 0; x < 300; x += 13) {
        rect(x, 49, 2, 18, '#401635');
        glow(x + 1, 49, 5, '#ff644e');
        rect(x, 47, 2, 4, '#ffdd94');
      }
      line(0, 55, 297, 55, '#7d2246', 3);
    });
    return (t) => {
      bg();
      orb('#e34384', '#6b1049');
      local(CX, 31, t * 0.35, () => {
        add();
        for (let i = 0; i < 5; i++) {
          c.rotate(TAU / 5);
          c.beginPath();
          c.moveTo(0, 0);
          c.bezierCurveTo(-18, -13, -10, -27, -3, -27);
          c.lineTo(0, -24);
          c.lineTo(3, -27);
          c.bezierCurveTo(14, -27, 16, -12, 0, 0);
          fill(grad(0, 0, 0, -27, '#5f0334', '#f15270a0', '#ffb9a5'));
          stroke('#ffbecb', 0.7);
        }
        normal();
      });
      for (let i = 0; i < 47; i++) {
        const z = 0.44 + rnd(142 + i);
        const x = mod(rnd(i) * 381 + t * 17 * z + sin(i + t) * 4, 381) - 6;
        const y = mod(rnd(i + 60) * 74 + t * 14 * z, 74) - 6;
        petal(x, y, 2.9 * z, t * (2 + z) + i, i % 3 ? '#ffe2ea' : '#ff6396');
      }
      dust(t, 26, '#ffdda4', 8, 5);
    };
  }

  // 06 极光雪境
  function aurora() {
    const bg = base(() => {
      sky('#040939', '#073e68', '#3078a0');
      for (let i = 0; i < 220; i++) rect(rnd(i) * 364, rnd(414 + i) * 39, 1, 0.8, '#c0faffb0');
    });
    const curtains = ['#704aff', '#27fdb7'].map((col) =>
      surface(
        14,
        38,
        () => {
          c.transform(1, 0, -0.28, 1, 10, 0);
          rect(0, 0, 2.65, 37, grad(0, 0, 0, 37, col + '00', col + '39', col + '80', col + '00'));
        },
        2,
      ),
    );
    const hills = surface(364, 62, () => {
      mountains(58, 28, '#3268a0', 42, true);
      mountains(67, 26, '#14295c', 7, true);
      for (let i = 0; i < 100; i++) {
        const x = rnd(i) * 300;
        const y = 46 + 14 * rnd(105 + i);
        c.beginPath();
        c.moveTo(x - 2, 64);
        c.lineTo(x, y);
        c.lineTo(x + 2.5, 64);
        fill('#0b173d');
      }
    });
    return (t) => {
      bg();
      add();
      for (let k = 0; k < 2; k++) {
        const clr = k ? '#27fdb7' : '#704aff';
        for (let i = 0; i < 302; i += 2) {
          const a = i * 0.036 + t * 0.62 + k * 1.24;
          const y = 22 + sin(a) * 9 + sin(a * 2 + t * 0.65) * 6 + sin(i * 0.07 - t * 1.35) * 4;
          c.globalAlpha = 0.46 + 0.48 * rnd(i);
          stamp(curtains[k], i, y - 35, 14, 38);
          if (i % 6 === 0) glow(i, y - 4, 12, clr, 8, 0.4);
        }
      }
      c.globalAlpha = 1;
      const x = mod(261 - t * 48, 422) - 70;
      tail(x, 39 - x * 0.11, -55, 15, '#8deeff', 0.82);
      normal();
      stamp(hills, 0, 0, 364, 62);
      orb('#08949b', '#061648');
      add();
      for (let i = 0; i < 8; i++) {
        const a = t * 0.5 + i * 0.785;
        ring(CX, 31, 25, i % 2 ? '#25ffb9' : '#667aff', 1.2, 10, a);
        glow(CX + 25 * cos(a), 31 + 25 * sin(a), 7, '#34fab1');
      }
      star(CX, 31, 7, '#5cfff8');
      normal();
      dust(t, 42, '#acfff9', -5, 7, 1.35);
    };
  }

  // 07 金龙流焰
  function dragon() {
    const bg = base(() => {
      sky('#271009', '#120e0c', '#352015');
      for (let i = 0; i < 44; i++) {
        const x = rnd(i) * 300;
        const y = rnd(i + 50) * 22 + (i % 2 ? 41 : -5);
        const r = 4 + rnd(i + 89) * 11;
        for (let k = 0; k < 3; k++) ring(x, y, r + k * 2, '#e4a24477', 0.72, r * 0.69 + k * 2, 0, PI, TAU);
        line(x - r - 3, y, x + r + 7, y, '#e1a24f75', 0.6);
      }
    });
    const head = surface(54, 36, () => {
      for (const s of [-1, 1]) {
        line(29, 18, 9, 17 + s * 14, '#f9b74f', 1.6);
        line(17, 17 + s * 9, 14, 17 + s * 15, '#ffcb64', 1.5);
        c.beginPath();
        c.moveTo(44, 18);
        c.bezierCurveTo(54, 17 + s * 16, 23, 7 + s * 10, 5, 18 + s * 11);
        stroke('#ffcc67', 0.85);
        for (let j = 0; j < 4; j++) line(27 + j * 3, 18 + s * 3, 8 + j * 4, 18 + s * (j + 5), '#f29a20', 2);
      }
      oval(29, 18, 10, '#ffb332', 7);
      oval(37, 18, 8, '#ffe098', 4);
      for (let j = 0; j < 5; j++) {
        line(28 + j, 16, 11 + j * 2, 5 - j * 0.6, '#ffdf8f', 1.1);
        line(28 + j, 19, 8 + j * 3, 29 - j * 0.8, '#fa8213', 1.2);
      }
      line(24, 12, 34, 15, '#fff9b7', 2);
      oval(42, 16, 1.25, '#8f3e0d');
      c.beginPath();
      c.moveTo(42, 19);
      c.bezierCurveTo(52, 24, 36, 36, 22, 29);
      stroke('#ffec9e', 0.92);
      line(36, 20, 45, 20, '#60200c', 1.5);
      oval(32, 15, 2, '#8e1708');
      oval(33, 15, 0.95, 'white');
    });
    return (t) => {
      bg();
      const x = 211 + sin(t * 0.55) * 43;
      const wave = (p) => 29 + 13 * sin(p * 0.048 + t * 1.6) + 5 * sin(p * 0.086 + t * 2);
      for (let j = 0; j < 2; j++) {
        c.beginPath();
        for (let i = 0; i <= 216; i += 3) c.lineTo(x - i, wave(x - i) + j * 3);
        stroke(j ? '#e99812' : '#9c420a', j ? 5 : 9);
      }
      add();
      for (let i = 216; i >= 0; i -= 3) {
        const u = x - i;
        const y = wave(u);
        const r = 1 + 4 * (1 - i / 225);
        glow(u, y, 12, '#f3860b', 11, 0.19);
        ring(u, y, r, '#ffd060', 0.95, r * 0.8, 0.7, -1, 2);
        line(u, y - r * 0.65, u - 5, y - r * 1.7, '#ffe077', 1);
      }
      normal();
      local(x, wave(x), atan2(wave(x + 3) - wave(x - 3), 6) * 0.67, () => stamp(head, -31, -21, 63, 42));
      for (let j = 0; j < 4; j++) {
        const u = x - 35 - j * 44;
        const s = j % 2 ? 1 : -1;
        local(u, wave(u), 0.25 * sin(t * 2 + j), () => {
          line(0, 0, -4, s * 7, '#ffaf21', 2.8);
          line(-4, s * 7, 4, s * 12, '#ffcf47', 2);
          for (let l = 0; l < 3; l++) line(4, s * 12, 7 + l * 1.5, s * (9 + 2 * l), '#ffe294', 1);
        });
      }
      orb('#a65709', '#230f07');
      add();
      for (let j = 0; j < 3; j++) {
        for (let i = 0; i < 16; i++) {
          const a = t * 1.1 + (j * TAU) / 3 + i * 0.114;
          const r = 24 - i * 0.57;
          glow(CX + cos(a) * r, 31 + sin(a) * r, 6 - i * 0.2, '#ff940e', 5, 0.63);
        }
      }
      ring(CX, 31, 14, '#fdba45', 1.3);
      glow(CX, 31, 18, '#ffaa2b');
      normal();
      dust(t, 60, '#ffd165', 12, -8, 1.4);
    };
  }

  // 08 森间萤火
  function forest() {
    const bg = base(() => {
      sky('#052c34', '#188659', '#0c3b2c');
      glow(149, 17, 108, '#ade34a', 51, 0.77);
      for (let i = 0; i < 34; i++) {
        const x = rnd(i) * 301;
        line(x, -2, x - 7, 64, i < 19 ? '#10534994' : '#062f2ee6', 1 + rnd(32 + i) * 6);
        line(x - 2, 22, x + 12, 2, '#064c3b9f', 2);
      }
      for (let i = 0; i < 8; i++) {
        const x = i * 39;
        c.beginPath();
        c.moveTo(x, 0);
        c.lineTo(x + 6, 0);
        c.lineTo(x - 18, 61);
        c.lineTo(x - 54, 60);
        fill(grad(0, 0, 0, 60, '#dfff8750', '#baff5500'));
      }
      for (let i = 0; i < 590; i++) {
        const x = rnd(i) * 301;
        const y = i % 2 ? 51 + 17 * rnd(111 + i) + 5 * sin(x * 0.12) : rnd(800 + i) * 14 - 3;
        oval(x, y, 1 + 5 * rnd(i + 92), ['#042722', '#0c4c35', '#578333', '#1b6944', '#8dc339'][i % 5], 1 + 1.4 * rnd(i + 22), i);
      }
    });
    return (t) => {
      bg();
      orb('#1d9643', '#07372e');
      local(CX, 31, t * 0.22, () => {
        for (let i = 0; i < 7; i++) {
          c.rotate(TAU / 7);
          c.beginPath();
          c.moveTo(0, 0);
          c.quadraticCurveTo(-13, -18, 0, -28);
          c.quadraticCurveTo(15, -10, 0, 0);
          fill(grad(0, 0, 0, -28, '#005633', '#3ca84c', '#d4f558'));
          line(0, 0, 0, -26, '#c7f559', 0.7);
        }
      });
      add();
      for (let i = 0; i < 44; i++) {
        const x = rnd(i) * 364 + sin(t * 0.72 + i * 3) * 13;
        const y = rnd(82 + i) * 64 + cos(t * 0.83 + i) * 7;
        const r = 1 + 0.87 * sin(t * (1 + rnd(i)) + i * 2);
        glow(x, y, r * 6, '#aeff20', r * 6, 0.72);
        oval(x, y, r * 0.87, '#fffba1');
        if (i % 5 === 0) {
          oval(x - 2, y - 2, 2.3, '#faffba88', 1, sin(t * 13));
          oval(x + 2, y - 2, 2.3, '#faffba88', 1, -sin(t * 13));
        }
      }
      normal();
      dust(t, 40, '#ccff9f', 2, -4);
    };
  }

  // 09 熔岩雷暴
  function bolt(x, y, u, v, k, col) {
    const dx = u - x;
    const dy = v - y;
    c.beginPath();
    c.moveTo(x, y);
    for (let i = 1; i < 13; i++) {
      const a = i / 13;
      c.lineTo(x + dx * a + 8 * (rnd(k + i) - 0.5), y + dy * a + 5 * (rnd(k + 33 + i) - 0.5));
    }
    c.lineTo(u, v);
    stroke(col + '4a', 5);
    stroke(col, 1.7);
    stroke('#fff3d9', 0.68);
  }
  function lava() {
    const bg = base(() => {
      sky('#290d30', '#bf2917', '#ff5a00', '#580e09');
      glow(146, 25, 66, '#ffa507', 30);
      mountains(63, 32, '#590d17', 46);
      for (let i = 0; i < 70; i++) oval(rnd(i) * 308, 2 + rnd(210 + i) * 10, 18, '#260b1f6a', 6 + rnd(i + 41) * 5);
      c.beginPath();
      c.moveTo(45, 66);
      c.lineTo(134, 25);
      c.lineTo(157, 25);
      c.lineTo(241, 64);
      fill('#230d18');
      for (let i = 0; i < 32; i++) {
        const x = 129 + rnd(i) * 32;
        line(x, 25, x + (x - 145) * 4, 66, i % 3 ? '#b5230b' : '#ff6610', 1 + rnd(i) * 3);
      }
      for (let i = 0; i < 200; i++) oval(rnd(i) * 300, 53 + 10 * rnd(i + 72), 3 + rnd(i) * 4, '#200e19c0', 2, i);
    });
    return (t) => {
      bg();
      add();
      glow(145, 26, 29, '#ff5706', 12 + sin(t * 4) * 4);
      const tick = floor(t * 8);
      for (let i = 0; i < 3; i++) {
        const x = [48, 137, 258][i];
        c.globalAlpha = 0.46 + 0.49 * sin(t * 5 + i * 3);
        bolt(x + 6, -2, x - 15, 37, tick * 123 + i * 41, '#ff7331');
      }
      c.globalAlpha = 1;
      for (let i = 0; i < 56; i++) {
        const a = frac(rnd(21 + i) + t * 0.54);
        const v = rnd(i + 66) * 31 + 14;
        const x = 144 + (rnd(i + 11) - 0.5) * 216 * a;
        const y = 26 - a * v * 2.1 + 104 * a * a;
        tail(x, y, (x - 144) * 0.05, (-v + 104 * a) * 0.08, '#ff4904', 0.65 + rnd(i) * 0.54);
      }
      normal();
      orb('#eb320a', '#480914');
      add();
      for (let j = 0; j < 6; j++) {
        const a = (j * TAU) / 6 + t * 0.9;
        bolt(CX + 10 * cos(a), 31 + 10 * sin(a), CX + 28 * cos(a + 0.47), 31 + 28 * sin(a + 0.47), tick * 67 + j * 15, '#ff5416');
      }
      ring(CX, 31, 13, '#ff8530', 2);
      normal();
      dust(t, 55, '#ff8535', 14, -24, 1.55);
    };
  }

  // 10 莲灯夜渡
  function lotusRiver() {
    const shore = base(() => {
      sky('#142138', '#385169', '#b38176', '#122f40');
      oval(144, 17, 12, '#fae7c7');
      glow(144, 17, 30, '#ffdfad', 27, 0.35);
      for (let i = 0; i < 85; i++) rect(rnd(i) * 295, rnd(i + 90) * 25, 0.9, 0.8, '#ffebc394');
      mountains(42, 21, '#364452', 6);
      for (let j = 0; j < 12; j++) {
        const x = j * 27;
        const y = 31 - rnd(j) * 6;
        const floors = j === 3 || j === 8 ? 4 : j === 6 ? 2 : 1;
        for (let f = 0; f < floors; f++) {
          const h = y - 6 * f;
          const s = 15 - f * 2;
          rect(x - s * 0.65, h, s * 1.32, 10, '#192738');
          for (let q = 0; q < 5; q++) rect(x + s * (q - 2) * 0.24, h + 1.7, 1.6, 3.4, q % 3 ? '#d48a4d' : '#fee49a');
          c.beginPath();
          c.moveTo(x - s, h - 2);
          c.quadraticCurveTo(x - s * 0.56, h + 1, x, h - 5);
          c.quadraticCurveTo(x + s * 0.56, h + 1, x + s, h - 2);
          c.lineTo(x + s * 0.7, h + 1);
          c.lineTo(x - s * 0.7, h + 1);
          fill('#0d1e2c');
          stroke('#d79e648a', 0.5);
          if (f === floors - 1) line(x, h - 5, x, h - 8, '#192530', 1);
        }
      }
      rect(0, 36, 295, 26, grad(0, 36, 0, 62, '#294656', '#1f3443', '#0a2731'));
      for (let i = 0; i < 90; i++) {
        const x = rnd(i) * 296;
        rect(x, 37 + 20 * rnd(i + 89), 2 + 7 * rnd(205 + i), 0.66, i % 4 ? '#88afb74f' : '#ffbb6a5a');
      }
    });
    const flower = surface(62, 62, () => {
      for (let k = 0; k < 2; k++) {
        for (let i = 0; i < 8; i++) {
          local(31, 31, (i * PI) / 4 + (k * PI) / 8, () => {
            const r = k ? 20 : 29;
            c.beginPath();
            c.moveTo(0, 1);
            c.quadraticCurveTo(-14, -r * 0.6, 0, -r);
            c.quadraticCurveTo(14, -r * 0.6, 0, 1);
            fill(grad(0, 0, 0, -r, k ? '#e78036' : '#904238', k ? '#efaa63' : '#e57964', k ? '#ffecaf' : '#ffccb3'));
            stroke('#ffdeb8b2', 0.7);
          });
        }
      }
    });
    return (t) => {
      shore();
      for (let i = 0; i < 11; i++) {
        const x = mod(9 + 29 * i + t * (2 + rnd(i) * 4), 323) - 16;
        const y = 38 + 16 * rnd(i + 29) + 1.2 * sin(1.6 * t + i);
        const s = 0.48 + 0.58 * rnd(i + 85);
        local(x, y, 0.08 * sin(t + i), () => {
          c.scale(s, s);
          glow(0, 3, 8, '#ff9d46', 12, 0.6);
          for (let j = -2; j <= 2; j++) oval(2.3 * j, 0, 5, j % 2 ? '#db6860' : '#ffb482', 2, -PI / 2 + j * 0.65);
          glow(0, -5, 12, '#ffad42', 12, 0.66 + 0.23 * sin(3 * t + i));
          oval(0, -5, 1.5, '#fff1be', 2.7);
          for (let j = 0; j < 5; j++) rect(-3 + sin(j + t * 3) * 2, 3 + j * 1.8, 5, 0.8, '#ffe08fa4');
        });
      }
      for (let i = 0; i < 8; i++) {
        const x = mod(rnd(i + 35) * 304 + sin(i + t * 0.42) * 7, 304);
        const y = 32 - mod(i * 16 + t * (1 + 2 * rnd(i)), 40);
        glow(x, y, 9, '#ff9940', 10, 0.55);
        oval(x, y, 2, '#ee8d4e', 2.9);
        rect(x - 1.3, y + 1, 2.6, 1.6, '#ffe29d');
      }
      rect(300, 0, 64, 62, '#183643');
      local(CX, 31, t * 0.16, () => {
        const s = 56 + sin(t * 1.6) * 3;
        stamp(flower, -s / 2, -s / 2, s, s);
      });
      glow(CX, 31, 17, '#ffca68', 17, 0.86 + 0.14 * sin(t * 3));
      dust(t, 23, '#ebc987', 2, -7, 1.2);
    };
  }

  // 11 双鲤幻池
  function koi(x, y, r, a, t, col) {
    local(x, y, a, () => {
      c.scale(r, r);
      const bend = sin(t * 4) * 6;
      add();
      glow(0, 0, 28, col, 15, 0.74);
      normal();
      c.beginPath();
      c.moveTo(-9, 0);
      c.lineTo(-23, bend - 6);
      c.lineTo(-21, bend);
      c.lineTo(-24, bend + 6);
      fill(col + 'cd');
      for (const s of [-1, 1]) oval(2, s * 6, 6, col + 'aa', 2.8, -s * 0.86);
      c.beginPath();
      c.moveTo(-18, bend);
      c.bezierCurveTo(-4, -2, 3, -10, 11, -5);
      c.bezierCurveTo(19, 0, 11, 7, 5, 6);
      c.quadraticCurveTo(-5, 5, -18, bend);
      fill(grad(1, -6, 0, 6, col, '#ffebd4', col));
      stroke(col, 0.86);
      oval(7, 0, 4.7, col, 4);
      oval(-3, -1, 3, col);
      oval(11, -2, 1, '#10132c');
      oval(11, 2, 1, '#10132c');
    });
  }
  function pond() {
    const bg = base(() => {
      sky('#132057', '#01496c', '#041939');
      for (let i = 0; i < 55; i++) {
        const x = rnd(i) * 364;
        const y = rnd(76 + i) * 62;
        ring(x, y, 6 + rnd(i + 22) * 20, '#28d8ff40', 0.75, 4 + rnd(i) * 5, i, 0.1, 2.5);
      }
      for (let i = 0; i < 22; i++) {
        const x = rnd(i) * 299;
        const y = i % 2 ? 59 : 1;
        const r = 5 + rnd(i) * 12;
        c.beginPath();
        c.moveTo(x, y);
        c.arc(x, y, r, i, i + 5.7);
        fill('#146677');
        stroke('#57d2c7', 0.5);
      }
    });
    return (t) => {
      bg();
      for (let j = 0; j < 5; j++) {
        const dir = j % 2 ? -1 : 1;
        const x = mod(64 * j + t * 24 * dir, 356) - 33;
        const y = 29 + sin(j * 1.64 + t * 1.3) * 14;
        koi(x, y, 0.86 + 0.44 * rnd(j), dir < 0 ? PI - 0.38 * cos(j * 1.64 + t * 1.3) : 0.38 * cos(j * 1.64 + t * 1.3), t + j, j % 2 ? '#0be6ff' : '#ff463c');
      }
      orb('#088daf', '#04183a');
      for (let i = 0; i < 2; i++) {
        const a = t * 1.24 + i * PI;
        koi(CX + cos(a) * 18, 31 + sin(a) * 18, 0.81, a + 1.57, t, i ? '#13f4fa' : '#ff5c3d');
      }
      add();
      for (let i = 0; i < 6; i++) {
        const a = frac(i * 0.45 + t * 0.44);
        ring(i * 52 + 14, rnd(i) * 56, 24 * a, '#57dff498', 1 - a * 0.9, a * 10);
      }
      normal();
      dust(t, 44, '#6effec', -5, -6);
    };
  }

  // 12 落日音浪
  function synth() {
    const bg = base(() => {
      sky('#280767', '#bd1590', '#ff542a', '#210248');
      for (let i = 0; i < 131; i++) rect(rnd(i) * 364, rnd(i + 75) * 26, 1, 0.8, '#fff9');
      glow(146, 23, 64, '#ff4b11', 32);
      oval(146, 24, 21, grad(0, 3, 0, 40, '#ffe05c', '#ff6192', '#ff1a64'));
      for (let i = 0; i < 6; i++) rect(125, 17 + i * 3.5, 42, 0.65 + i * 0.25, '#b41b72');
      for (let j = 0; j < 2; j++) {
        let y = 34;
        for (let i = 0; i < 300; i += 9) {
          const h = 32 - (0.2 + rnd(i + 28 * j) * 0.8) * Math.min(abs(i - 145) * 0.36, 25 - j * 6);
          c.beginPath();
          c.moveTo(i, y);
          c.lineTo(i + 9, h);
          c.lineTo(i + 9, 36);
          c.lineTo(i, 36);
          fill(j ? '#1a054d' : '#471278');
          stroke(j ? '#ca42ff' : '#ff58b8', 0.76);
          y = h;
        }
      }
      rect(0, 34, 300, 28, grad(0, 34, 0, 62, '#ff2c88', '#6015aa', '#18083c'));
      for (let i = -20; i <= 20; i++) line(146 + i * 2.7, 34, 146 + i * 20, 63, '#ea4bff', 0.82);
    });
    return (t) => {
      bg();
      add();
      for (let i = 0; i < 8; i++) {
        const a = frac(i * 0.125 + t * 0.42);
        rect(0, 34 + 28 * a * a, 298, 0.5 + a, '#f23fff');
      }
      for (let j = 0; j < 2; j++) {
        const d = j ? 1 : -1;
        const a = frac(t * 0.66 + j * 0.5);
        const x = 146 + d * (22 + 126 * a * a);
        tail(x, 35 + 24 * a * a, d * a * 79, a * 13, '#53bcff', 1.1);
      }
      normal();
      orb('#9422d7', '#390667');
      add();
      for (let j = 0; j < 4; j++) {
        const a = frac(t * 0.38 + j * 0.25);
        ring(CX, 31, 9 + a * 23, j % 2 ? '#04bfff' : '#ff2884', 1.9 - a);
      }
      for (let j = 0; j < 3; j++) {
        const a = t * -1.3 + (j * TAU) / 3;
        star(CX + 21 * cos(a), 31 + 21 * sin(a), 2.2, '#ff568d');
      }
      normal();
    };
  }

  function renderHit(h) {
    const { x, y, color, kind, age, seed } = h;
    const u = age / 0.84;
    const a = 1 - u;
    const r = 4 + 56 * (1 - a * a);
    c.save();
    add();
    c.globalAlpha = a;
    if (kind === 'ink') {
      normal();
      glow(x, y, 26, '#243739', 22, 0.55 * a);
      ring(x, y, r, '#233b41a8', 1.5 * a + 0.3, r * 0.56);
      ring(x, y, r * 0.83, '#fffce3bc', 0.9, r * 0.45);
    } else {
      glow(x, y, 31 * a + 12, color);
      ring(x, y, r, color, a * 2 + 0.4, kind === 'water' || kind === 'lotus' ? r * 0.58 : r);
    }
    if (kind === 'water' || kind === 'sun' || kind === 'grid') {
      ring(x, y, r * 0.66, '#fffce8', 1, kind === 'water' ? r * 0.4 : r * 0.66);
    }
    for (let j = 0; j < 22; j++) {
      const angle = TAU * (j / 22 + rnd(j + seed) * 0.035);
      const v = (0.4 + rnd(j + seed + 32)) * r;
      const dx = cos(angle) * v;
      const dy = sin(angle) * v;
      const px = x + dx;
      const py = y + dy + (kind === 'gold' || kind === 'petals' ? 32 * u * u : 0);
      if (kind === 'arc' && j % 4 === 0 && u < 0.48) bolt(x, y, px, py, seed + floor(u * 12) + j, color);
      else if (kind === 'petals') petal(px, py, 4, a * 6 + j, j % 2 ? '#ffe1df' : color);
      else if (kind === 'water') ring(px, py, 1 + 2 * rnd(j), '#b2ffff', 0.9);
      else if (kind === 'stars' || kind === 'snow' || kind === 'sun') star(px, py, 2 * a, color);
      else if (kind === 'ink') oval(px, y + dy * 0.65, 1 + 2 * rnd(seed + j), j % 5 ? '#172e36cb' : '#aa4230', 0.55 + 1.1 * a, angle);
      else if (kind === 'lotus') {
        if (j % 2) petal(px, py, 3.8, a * 4 + angle, '#f8a27b');
        else {
          glow(px, py, 7, '#f5ad55');
          oval(px, py, 1.1, '#fff1bf', 1.8);
        }
      } else if (kind === 'fly') {
        glow(px, py, 7, color);
        oval(px, py, 1.45, '#ffffcc');
      } else {
        line(px, py, px - dx * 0.22, py - dy * 0.22, color, 1.6);
        oval(px, py, 1, 'white');
      }
    }
    add();
    if (x < 300) ring(CX, 31, 6 + u * 27, color, 3 * a + 0.4);
    else glow(292 - u * 320, 30, 37, color, 52, 0.56);
    c.restore();
  }

  const hexToRgb = (hex) => hex.slice(1).match(/../g).map((s) => parseInt(s, 16)).join(',');

  const DYNAMIC_THEMES = [
    ['水墨山水', 'ink', '#a6c4ba', inkLandscape, 'ink'],
    ['引力星环', 'orbit', '#b28cff', galaxy, 'stars'],
    ['海上列车', 'train', '#ffa573', train, 'sun'],
    ['深海浮光', 'jelly', '#4ad9fc', sea, 'water'],
    ['落樱神社', 'flower', '#ff8ab9', sakura, 'petals'],
    ['极光雪境', 'peak', '#55e7c9', aurora, 'snow'],
    ['金龙流焰', 'flame', '#ffb344', dragon, 'gold'],
    ['森间萤火', 'leaf', '#96e575', forest, 'fly'],
    ['熔岩雷暴', 'bolt', '#ff7253', lava, 'arc'],
    ['莲灯夜渡', 'lotus', '#e5a578', lotusRiver, 'lotus'],
    ['双鲤幻池', 'fish', '#42d9d0', pond, 'water'],
    ['落日音浪', 'sunset', '#f383ed', synth, 'grid'],
  ].map(([name, id, color, build, effect]) => ({
    id,
    name,
    color,
    rgb: hexToRgb(color),
    build,
    effect,
    draw: null,
  }));

  const THEME_MAP = new Map(DYNAMIC_THEMES.map((t) => [t.id, t]));
  const ALL_PRESETS = [
    { id: 'glass', name: '液态玻璃', isDefault: true, color: '#8ca2c8', rgb: '140,162,200' },
    ...DYNAMIC_THEMES.map(({ id, name, color, rgb }) => ({ id, name, isDefault: false, color, rgb })),
  ];

  function ensureDraw(theme) {
    if (!theme) return null;
    if (!theme.draw) theme.draw = theme.build();
    return theme.draw;
  }

  let stageCv = null;
  let stageCtx = null;
  function ensureStage() {
    if (!stageCv) {
      stageCv = document.createElement('canvas');
      stageCv.width = Math.ceil(364 * dpr);
      stageCv.height = Math.ceil(62 * dpr);
      stageCtx = stageCv.getContext('2d');
      stageCtx.scale(stageCv.width / 364, stageCv.height / 62);
      stageCtx.lineCap = 'round';
      stageCtx.lineJoin = 'round';
    }
    return stageCv;
  }

  function renderStage(theme, t, hits, dt) {
    const drawFn = ensureDraw(theme);
    if (!drawFn) return null;
    ensureStage();
    const prev = c;
    c = stageCtx;
    c.save();
    drawFn(t);
    if (hits && hits.length) {
      for (let j = hits.length - 1; j >= 0; j--) {
        const h = hits[j];
        h.age += dt;
        if (h.age >= 0.84) hits.splice(j, 1);
        else renderHit(h);
      }
    }
    c.restore();
    c = prev;
    return stageCv;
  }

  function roundedRectPath(ctx, x, y, w, h, r) {
    const rad = Math.min(r, w / 2, h / 2);
    ctx.beginPath();
    ctx.moveTo(x + rad, y);
    ctx.arcTo(x + w, y, x + w, y + h, rad);
    ctx.arcTo(x + w, y + h, x, y + h, rad);
    ctx.arcTo(x, y + h, x, y, rad);
    ctx.arcTo(x, y, x + w, y, rad);
    ctx.closePath();
  }

  const orbCache = new Map();
  function buildOrbBitmap(themeId) {
    if (orbCache.has(themeId)) return orbCache.get(themeId);
    let bmp;
    if (themeId === 'glass') {
      bmp = surface(
        70,
        70,
        () => {
          const g = c.createLinearGradient(8, 6, 62, 66);
          g.addColorStop(0, '#eef4ff');
          g.addColorStop(0.5, '#d5e2f5');
          g.addColorStop(1, '#b6c7e2');
          rect(0, 0, 70, 70, g);
          glow(24, 22, 26, '#ffffff', 22, 0.9);
          glow(48, 52, 24, '#6d95ff', 22, 0.25);
          ring(35, 35, 22, '#ffffffcc', 1.4);
          oval(35, 35, 13, '#ffffff55');
          const shine = c.createRadialGradient(23, 14, 1, 33, 31, 40);
          shine.addColorStop(0, '#ffffffb0');
          shine.addColorStop(0.5, '#ffffff00');
          shine.addColorStop(0.84, '#00000018');
          shine.addColorStop(1, '#ffffff90');
          rect(0, 0, 70, 70, shine);
          ring(35, 35, 34.4, '#ffffffaa', 1.2);
        },
        2,
      );
    } else {
      const theme = THEME_MAP.get(themeId);
      if (!theme) return null;
      const st = renderStage(theme, 1.65, null, 0);
      bmp = surface(
        70,
        70,
        () => {
          c.drawImage(st, 302 * dpr, 0, 62 * dpr, 62 * dpr, 0, 0, 70, 70);
          const shine = c.createRadialGradient(23, 14, 1, 33, 31, 40);
          shine.addColorStop(0, '#ffffff60');
          shine.addColorStop(0.5, '#ffffff00');
          shine.addColorStop(0.84, '#00000032');
          shine.addColorStop(1, '#fff6');
          rect(0, 0, 70, 70, shine);
          ring(35, 35, 34.4, '#ffffff6e', 1);
        },
        2,
      );
    }
    orbCache.set(themeId, bmp);
    return bmp;
  }

  // Real <nav> + Preview dock runtime state
  let sceneTime = 1.65;
  let rafId = 0;
  let lastFrame = 0;
  let nextFrame = 0;

  const realState = {
    navEl: null,
    canvas: null,
    ctx: null,
    theme: null,
    paused: false,
    hits: [],
    geom: null,
  };

  let previewState = null;

  const isReducedMotion = () =>
    typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;

  function measureRealNav() {
    const { navEl, canvas } = realState;
    if (!navEl || !canvas) return null;
    const track = navEl.querySelector('.navTrack');
    const addBtn = navEl.querySelector('.quickAdd');
    if (!track || !addBtn) return null;
    const cRect = canvas.getBoundingClientRect();
    const tRect = track.getBoundingClientRect();
    const aRect = addBtn.getBoundingClientRect();
    if (cRect.width < 10 || cRect.height < 10) return null;
    const w = Math.round(cRect.width);
    const h = Math.round(cRect.height);
    const bw = Math.ceil(w * dpr);
    const bh = Math.ceil(h * dpr);
    if (canvas.width !== bw || canvas.height !== bh) {
      canvas.width = bw;
      canvas.height = bh;
    }
    realState.geom = {
      w,
      h,
      pill: {
        x: tRect.left - cRect.left,
        y: tRect.top - cRect.top,
        w: tRect.width,
        h: tRect.height,
        rect: tRect,
      },
      add: {
        x: aRect.left - cRect.left,
        y: aRect.top - cRect.top,
        w: aRect.width,
        h: aRect.height,
        rect: aRect,
      },
    };
    return realState.geom;
  }

  function blitToRealNav(dt = 0) {
    if (!realState.theme || !realState.canvas || !realState.ctx) return;
    const geom = realState.geom || measureRealNav();
    if (!geom) return;
    const st = renderStage(realState.theme, sceneTime, realState.hits, dt);
    if (!st) return;
    const ctx = realState.ctx;
    ctx.save();
    ctx.setTransform(realState.canvas.width / geom.w, 0, 0, realState.canvas.height / geom.h, 0, 0);
    ctx.clearRect(0, 0, geom.w, geom.h);
    // Clip & blit left capsule (.navTrack)
    ctx.save();
    roundedRectPath(ctx, geom.pill.x, geom.pill.y, geom.pill.w, geom.pill.h, geom.pill.h / 2);
    ctx.clip();
    ctx.drawImage(st, 0, 0, 294 * dpr, 62 * dpr, geom.pill.x, geom.pill.y, geom.pill.w, geom.pill.h);
    ctx.restore();
    // Clip & blit right circle (.quickAdd)
    ctx.save();
    roundedRectPath(ctx, geom.add.x, geom.add.y, geom.add.w, geom.add.h, geom.add.h / 2);
    ctx.clip();
    ctx.drawImage(st, 302 * dpr, 0, 62 * dpr, 62 * dpr, geom.add.x, geom.add.y, geom.add.w, geom.add.h);
    ctx.restore();
    ctx.restore();
  }

  function blitToPreview(dt = 0) {
    if (!previewState || !previewState.theme || !previewState.ctx) return;
    const st = renderStage(previewState.theme, sceneTime, previewState.hits, dt);
    if (!st) return;
    const ctx = previewState.ctx;
    const cw = previewState.canvas.width;
    const ch = previewState.canvas.height;
    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.clearRect(0, 0, cw, ch);
    ctx.drawImage(st, 0, 0, cw, ch);
    ctx.restore();
  }

  function shouldAnimate() {
    if (document.hidden || isReducedMotion()) return false;
    if (previewState && previewState.theme && !previewState.paused) return true;
    if (realState.theme && !realState.paused) return true;
    return false;
  }

  function stopLoop() {
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
    lastFrame = 0;
  }

  function tick(nowMs) {
    rafId = 0;
    if (!shouldAnimate()) return;
    if (!lastFrame || nowMs >= nextFrame - 0.9) {
      nextFrame = (!lastFrame || nowMs - nextFrame > 16 ? nowMs : nextFrame) + 1000 / 60;
      const dt = lastFrame ? Math.min(0.067, (nowMs - lastFrame) / 1000) : 0;
      lastFrame = nowMs;
      sceneTime += dt;
      if (previewState && previewState.theme && !previewState.paused) {
        blitToPreview(dt);
      } else if (realState.theme && !realState.paused) {
        blitToRealNav(dt);
      }
    }
    rafId = requestAnimationFrame(tick);
  }

  function syncLoop() {
    stopLoop();
    if (shouldAnimate()) {
      rafId = requestAnimationFrame(tick);
    }
  }

  document.addEventListener('visibilitychange', () => {
    if (document.hidden) stopLoop();
    else syncLoop();
  });

  window.addEventListener('resize', () => {
    if (realState.navEl && realState.theme) {
      realState.geom = null;
      measureRealNav();
      blitToRealNav(0);
    }
  });

  function mountRealNav(navEl, themeId, paused = false) {
    if (!navEl) return;
    realState.navEl = navEl;
    const theme = THEME_MAP.get(themeId) || null;
    const switched = realState.theme !== theme;
    realState.theme = theme;
    realState.paused = !!paused;
    if (switched) realState.hits.length = 0;

    let canvas = navEl.querySelector('.navThemeCanvas');
    if (!theme) {
      navEl.classList.remove('hasCanvasTheme');
      navEl.style.removeProperty('--nav-rgb');
      if (canvas) canvas.hidden = true;
      syncLoop();
      return;
    }

    if (!canvas) {
      canvas = document.createElement('canvas');
      canvas.className = 'navThemeCanvas';
      canvas.setAttribute('aria-hidden', 'true');
      navEl.insertBefore(canvas, navEl.firstChild);
    }
    canvas.hidden = false;
    realState.canvas = canvas;
    realState.ctx = canvas.getContext('2d');
    navEl.classList.add('hasCanvasTheme');
    navEl.style.setProperty('--nav-rgb', theme.rgb);
    realState.geom = null;
    // Measure & paint immediately; schedule one post-layout measure if width wasn't ready yet
    if (measureRealNav()) {
      blitToRealNav(0);
    } else {
      requestAnimationFrame(() => {
        if (measureRealNav()) blitToRealNav(0);
      });
    }
    syncLoop();
  }

  function triggerRealHit(e, btnEl) {
    if (!realState.theme || realState.paused || isReducedMotion()) return;
    const geom = measureRealNav();
    if (!geom) return;
    const pRect = btnEl ? btnEl.getBoundingClientRect() : null;
    const cx = e && e.clientX ? e.clientX : pRect ? pRect.left + pRect.width / 2 : geom.pill.rect.left + geom.pill.rect.width / 2;
    const cy = e && e.clientY ? e.clientY : pRect ? pRect.top + pRect.height / 2 : geom.pill.rect.top + geom.pill.rect.height / 2;
    const inAdd = btnEl && btnEl.classList.contains('quickAdd');
    let x;
    let y;
    if (inAdd) {
      x = 302 + ((cx - geom.add.rect.left) / Math.max(1, geom.add.rect.width)) * 62;
      y = ((cy - geom.add.rect.top) / Math.max(1, geom.add.rect.height)) * 62;
    } else {
      x = ((cx - geom.pill.rect.left) / Math.max(1, geom.pill.rect.width)) * 294;
      y = ((cy - geom.pill.rect.top) / Math.max(1, geom.pill.rect.height)) * 62;
    }
    if (realState.hits.length >= 5) realState.hits.shift();
    realState.hits.push({
      x: Math.max(0, Math.min(364, x)),
      y: Math.max(0, Math.min(62, y)),
      color: realState.theme.color,
      kind: realState.theme.effect,
      age: 0,
      seed: floor(sceneTime * 149),
    });
  }

  function mountPreview(hostEl, themeId, paused = false, initialTab = 0) {
    unmountPreview();
    if (!hostEl) return;
    const theme = THEME_MAP.get(themeId) || null;
    const names = ['概览', '日历', '报告', '钱包'];
    const icoKeys = ['list-todo', 'calendar-days', 'chart-no-axes-column', 'wallet'];
    const getIcon = (k) =>
      typeof icon === 'function' ? icon(k) : typeof root.icon === 'function' ? root.icon(k) : '';

    hostEl.innerHTML = '';
    const dock = document.createElement('div');
    dock.className = 'navPreviewDock' + (theme ? ' is-canvas' : ' is-glass');
    if (theme) dock.style.setProperty('--nav-rgb', theme.rgb);
    dock.style.setProperty('--sel', String(initialTab));

    const cv = document.createElement('canvas');
    cv.className = 'navPreviewCanvas';
    cv.width = Math.ceil(364 * dpr);
    cv.height = Math.ceil(62 * dpr);
    cv.hidden = !theme;
    dock.appendChild(cv);

    const pill = document.createElement('div');
    pill.className = 'navPrevPill';
    const lens = document.createElement('i');
    lens.className = 'navPrevLens';
    pill.appendChild(lens);

    const tabBtns = names.map((label, i) => {
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'navPrevTab' + (i === initialTab ? ' is-on' : '');
      b.innerHTML = getIcon(icoKeys[i]) + '<span>' + label + '</span>';
      pill.appendChild(b);
      return b;
    });
    dock.appendChild(pill);

    const addBtn = document.createElement('button');
    addBtn.type = 'button';
    addBtn.className = 'navPrevAdd';
    addBtn.setAttribute('aria-label', '记一笔');
    addBtn.innerHTML = getIcon('plus');
    dock.appendChild(addBtn);

    hostEl.appendChild(dock);

    const state = {
      hostEl,
      dock,
      canvas: cv,
      ctx: cv.getContext('2d'),
      theme,
      paused: !!paused,
      tab: initialTab,
      hits: [],
    };
    previewState = state;

    const handleTap = (e, idx, btnEl) => {
      if (idx < 4) {
        state.tab = idx;
        dock.style.setProperty('--sel', String(idx));
        tabBtns.forEach((tb, j) => tb.classList.toggle('is-on', j === idx));
      }
      if (!state.theme || state.paused || isReducedMotion()) return;
      const box = cv.getBoundingClientRect();
      const p = btnEl.getBoundingClientRect();
      const cx = e && e.clientX ? e.clientX : p.left + p.width / 2;
      const cy = e && e.clientY ? e.clientY : p.top + p.height / 2;
      const x = ((cx - box.left) * 364) / Math.max(1, box.width);
      const y = ((cy - box.top) * 62) / Math.max(1, box.height);
      if (state.hits.length >= 5) state.hits.shift();
      state.hits.push({
        x: Math.max(0, Math.min(364, x)),
        y: Math.max(0, Math.min(62, y)),
        color: state.theme.color,
        kind: state.theme.effect,
        age: 0,
        seed: floor(sceneTime * 149),
      });
    };

    tabBtns.forEach((b, i) => {
      b.addEventListener('click', (e) => handleTap(e, i, b));
    });
    addBtn.addEventListener('click', (e) => handleTap(e, 4, addBtn));

    if (theme) blitToPreview(0);
    syncLoop();
  }

  function updatePreview(themeId, paused) {
    if (!previewState) return;
    const theme = THEME_MAP.get(themeId) || null;
    previewState.theme = theme;
    previewState.paused = !!paused;
    previewState.hits.length = 0;
    previewState.dock.classList.toggle('is-canvas', !!theme);
    previewState.dock.classList.toggle('is-glass', !theme);
    previewState.canvas.hidden = !theme;
    if (theme) {
      previewState.dock.style.setProperty('--nav-rgb', theme.rgb);
      blitToPreview(0);
    } else {
      previewState.dock.style.removeProperty('--nav-rgb');
    }
    syncLoop();
  }

  function unmountPreview() {
    if (!previewState) return;
    previewState = null;
    // Resume real nav if it uses a dynamic theme
    if (realState.theme) blitToRealNav(0);
    syncLoop();
  }

  function renderOrb(canvasEl, themeId) {
    if (!canvasEl) return;
    const bmp = buildOrbBitmap(themeId);
    if (!bmp) return;
    canvasEl.width = bmp.width;
    canvasEl.height = bmp.height;
    const ctx = canvasEl.getContext('2d');
    ctx.clearRect(0, 0, canvasEl.width, canvasEl.height);
    ctx.drawImage(bmp, 0, 0);
  }

  root.NavThemes = {
    VALID_KEYS: ALL_PRESETS.map((p) => p.id),
    list: () => ALL_PRESETS,
    nameOf: (id) => ALL_PRESETS.find((p) => p.id === id)?.name || '液态玻璃',
    mountRealNav,
    triggerRealHit,
    mountPreview,
    updatePreview,
    unmountPreview,
    renderOrb,
  };
})(globalThis);
