// What every demo shares: canvas helpers, the app's floating controls, log line and outcome card
// (drawn after ControlsOverlay.kt, SpinnerRing.kt, LiveLog and RunSummary.kt), a touch marker and
// captions. A scene sets window.DEMO = {seconds, stills} and window.frame = (t) => {...}.
const W = 1280,
  H = 576,
  canvas = document.getElementById("c");
canvas.width = W;
canvas.height = H;
const c = canvas.getContext("2d");
const SANS = "Roboto, 'DejaVu Sans', sans-serif",
  SERIF = "'Noto Serif', 'DejaVu Serif', serif";

const cl = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x)),
  ez = (x) => {
    x = cl(x);
    return x * x * (3 - 2 * x);
  },
  seg = (t, a, b) => cl((t - a) / (b - a)),
  fade = (t, a, b, d = 0.25) => Math.min(seg(t, a, a + d), 1 - seg(t, b - d, b));

function rng(s) {
  return () => {
    s = (s * 16807) % 2147483647;
    return s / 2147483647;
  };
}
function layer(w, h, f) {
  const k = document.createElement("canvas");
  k.width = w;
  k.height = h;
  f(k.getContext("2d"), w, h);
  return k;
}
function txt(s, x, y, size, color = "#fff", align = "left", bold = false, font = SANS, g = c) {
  g.font = `${bold ? "bold " : ""}${size}px ${font}`;
  g.textAlign = align;
  g.fillStyle = color;
  g.fillText(s, x, y);
}
function box(x, y, w, h, r, fill, stroke, line = 2, g = c) {
  g.beginPath();
  g.roundRect(x, y, w, h, r);
  if (fill) {
    g.fillStyle = fill;
    g.fill();
  }
  if (stroke) {
    g.strokeStyle = stroke;
    g.lineWidth = line;
    g.stroke();
  }
}
function disc(x, y, r, fill, g = c) {
  g.fillStyle = fill;
  g.beginPath();
  g.arc(x, y, r, 0, 7);
  g.fill();
}

/** A touch at (x, y): [k] runs 0..1. */
function tap(x, y, k) {
  if (k <= 0 || k >= 1) return;
  c.strokeStyle = `rgba(255,214,92,${1 - k})`;
  c.lineWidth = 5;
  c.beginPath();
  c.arc(x, y, 14 + k * 40, 0, 7);
  c.stroke();
  disc(x, y, 13, `rgba(255,240,180,${(1 - k) * 0.75})`);
}

// --- the app's art ----------------------------------------------------------------------------
const icons = {};
async function loadArt() {
  for (const [name, a] of Object.entries(window.ART)) {
    if (!a.url) continue;
    icons[name] = new Image();
    icons[name].src = a.url;
    await icons[name].decode();
  }
}
/** One overlay_* drawable, [size] px wide, centred on (x, y). */
function icon(name, x, y, size) {
  if (icons[name]) return c.drawImage(icons[name], x - size / 2, y - size / 2, size, size);
  const a = window.ART[name];
  c.save();
  c.translate(x - size / 2, y - size / 2);
  c.scale(size / a.size, size / a.size);
  for (const p of a.paths) {
    // Android writes #AARRGGBB, a canvas reads #RRGGBBAA
    c.fillStyle = p.fill.length === 9 ? "#" + p.fill.slice(3) + p.fill.slice(1, 3) : p.fill;
    c.fill(new Path2D(p.d));
  }
  c.restore();
}

// --- the floating controls --------------------------------------------------------------------
const RING = { running: "156,194,255", paused: "230,184,92", recording: "229,57,53", claude: "255,122,26" };
const BTN = 62,
  GAP = 12,
  CX = 1222,
  CY = 58;
/** Where the n-th button under the handle sits (0 = the first). */
const buttonY = (n) => CY + (BTN + GAP) * (n + 1) + 36;

function stateRing(t, state) {
  const col = RING[state];
  if (!col) return;
  const r = BTN / 2 + 4;
  c.lineCap = "butt";
  c.lineWidth = 6;
  c.strokeStyle = `rgba(${col},${state === "paused" ? 1 : 0.25})`;
  c.beginPath();
  c.arc(CX, CY, r, 0, 7);
  c.stroke();
  if (state === "paused") return;
  for (let i = 0; i < 30; i++) {
    c.strokeStyle = `rgba(${col},${i / 30})`;
    const a = t * Math.PI * 2 + i * 0.16;
    c.beginPath();
    c.arc(CX, CY, r, a, a + 0.18);
    c.stroke();
  }
}
function pill(label, right, y) {
  c.font = `bold 19px ${SERIF}`;
  const w = c.measureText(label).width + 40;
  box(right - w, y - 21, w, 42, 21, "#c9d4ea");
  box(right - w + 3, y - 18, w - 6, 36, 18, "#182656");
  box(right - w + 5, y - 16, w - 10, 32, 16, "#F7F6F2");
  txt(label, right - w / 2, y + 6, 17, "#182656", "center", true, SERIF);
}
/**
 * The controls: the round handle with its state ring and, [open] 0..1 of the way out, the selected
 * macro's name and the buttons. [state] is null, running, paused, recording or claude.
 */
function controls(t, { state = null, open = 1, macro = "pick a macro", playing = false } = {}) {
  if (open > 0) {
    const names = state === "recording" ? ["record_stop"] : [playing ? "pause" : "play", "stop", "restart", "home", "record"];
    c.save();
    c.globalAlpha = 0.95 * cl(open);
    c.translate(0, -(1 - ez(open)) * 90);
    if (state !== "recording") pill("▸ " + macro, CX + BTN / 2, CY + BTN / 2 + 30);
    names.forEach((n, i) => icon(n, CX, buttonY(state === "recording" ? i - 0.6 : i), BTN));
    c.restore();
  }
  stateRing(t, state);
  icon("bubble", CX, CY, BTN);
}
/** The live log: what the running macro is doing, at the bottom right. */
function logLine(s) {
  if (!s) return;
  c.font = `18px ${SANS}`;
  const w = c.measureText(s).width + 28;
  box(W - 12 - w, H - 46, w, 34, 10, "rgba(10,18,48,.82)");
  txt(s, W - 26, H - 23, 18, "#fff", "right");
}
/** The end-of-run card; [k] 0..1 fades it in, [ok] false draws it in the colour of a run that failed. */
function outcome(k, app, title, lines, ok = true) {
  const accent = ok ? "#6FCF97" : "#EB5757";
  if (k <= 0) return;
  c.save();
  c.fillStyle = `rgba(3,6,18,${0.45 * ez(k)})`;
  c.fillRect(0, 0, W, H);
  c.globalAlpha = ez(k);
  const h = 176 + lines.length * 34,
    x = 340,
    y = (H - h) / 2 + (1 - ez(k)) * 24;
  box(x, y, 600, h, 20, "#0D1426", accent, 3);
  txt(app, x + 30, y + 36, 17, "#B4C8F0");
  // a long title gets smaller, so that it stays inside the card
  c.font = `bold 24px ${SANS}`;
  txt(title, x + 30, y + 72, Math.min(24, (24 * 540) / c.measureText(title).width), accent, "left", true);
  lines.forEach((l, i) => txt(l, x + 30, y + 110 + i * 34, 19, "#EEF0F4"));
  box(x + 270, y + h - 62, 170, 42, 21, "#1A2440");
  txt("Statistics", x + 355, y + h - 35, 18, "#B4C8F0", "center", true);
  box(x + 454, y + h - 62, 116, 42, 21, "#F7F6F2", "#182656", 3);
  txt("OK", x + 512, y + h - 35, 18, "#0A1230", "center", true);
  c.restore();
}
/** A line at the top that says what the viewer is looking at. */
function caption(s, k = 1, x = W / 2) {
  if (k <= 0) return;
  c.save();
  c.globalAlpha = k;
  c.font = `bold 24px ${SANS}`;
  const w = c.measureText(s).width + 48;
  box(x - w / 2, 16, w, 46, 23, "rgba(8,12,26,.86)", "rgba(180,200,240,.6)", 1.5);
  txt(s, x, 47, 24, "#fff", "center", true);
  c.restore();
}
/** One frame as a JPEG: the scene, then the line every demo carries. */
function film(t) {
  c.setTransform(1, 0, 0, 1, 0, 0);
  c.globalAlpha = 1;
  c.globalCompositeOperation = "source-over";
  window.frame(t);
  txt("Mock-up drawn for this project, not a real game", 14, H - 10, 13, "rgba(255,255,255,.75)");
  return canvas.toDataURL("image/jpeg", 0.93);
}

// --- Pocket Quest, the made-up starter game ---------------------------------------------------
const meadow = layer(W, H, (g) => {
  const sky = g.createLinearGradient(0, 0, 0, 300);
  sky.addColorStop(0, "#5aa9e6");
  sky.addColorStop(1, "#cdeeff");
  g.fillStyle = sky;
  g.fillRect(0, 0, W, H);
  const r = rng(11);
  g.fillStyle = "rgba(255,255,255,.85)";
  for (let i = 0; i < 7; i++) {
    const x = r() * W,
      y = 40 + r() * 130;
    for (let k = 0; k < 4; k++) disc(x + k * 30, y - (k % 3) * 9, 22 + r() * 14, "rgba(255,255,255,.8)", g);
  }
  for (const [base, amp, col] of [
    [300, 60, "#8fc79a"],
    [340, 44, "#6fb36f"],
    [380, 24, "#58a24f"],
  ]) {
    g.fillStyle = col;
    g.beginPath();
    g.moveTo(0, H);
    for (let x = 0; x <= W; x += 40) g.lineTo(x, base + Math.sin(x / 170 + base) * amp);
    g.lineTo(W, H);
    g.fill();
  }
  g.fillStyle = "#d9b877";
  g.beginPath();
  g.moveTo(0, 470);
  g.bezierCurveTo(400, 430, 850, 505, W, 450);
  g.lineTo(W, 520);
  g.bezierCurveTo(850, 570, 400, 495, 0, 535);
  g.fill();
  for (let i = 0; i < 220; i++) {
    const x = r() * W,
      y = 400 + r() * 170;
    disc(x, y, 2 + r() * 2.5, ["#fff6b0", "#ffffff", "#ffb3c7", "#3f8a3c"][i % 4], g);
  }
  // a cottage and two trees
  box(840, 270, 150, 110, 6, "#f2e2c4", "#6b4a32", 3, g);
  g.fillStyle = "#c25b45";
  g.beginPath();
  g.moveTo(820, 276);
  g.lineTo(915, 196);
  g.lineTo(1010, 276);
  g.fill();
  box(895, 318, 40, 62, 18, "#7a5236", null, 0, g);
  for (const x of [130, 1100]) {
    box(x - 10, 300, 20, 90, 4, "#7a5236", null, 0, g);
    for (const [dx, dy, rad] of [
      [0, -20, 52],
      [-34, 14, 36],
      [34, 14, 36],
    ])
      disc(x + dx, 290 + dy, rad, "#3f8f45", g);
  }
});
/** The starter game's hero, feet at (x, y); [walk] makes it step, [ph] is the step's phase. */
function hero(x, y, ph = 0, walk = 0, s = 1) {
  c.save();
  c.translate(x, y);
  c.scale(s, s);
  c.fillStyle = "rgba(0,0,0,.22)";
  c.beginPath();
  c.ellipse(0, 4, 34, 8, 0, 0, 7);
  c.fill();
  const sw = Math.sin(ph) * walk * 11,
    bob = Math.abs(Math.cos(ph)) * walk * 4;
  box(-18 + sw, -30, 14, 32, 6, "#4a3b68", "#20172f", 2.5);
  box(4 - sw, -30, 14, 32, 6, "#4a3b68", "#20172f", 2.5);
  box(-24, -82 - bob, 48, 58, 16, "#e2702f", "#20172f", 2.5);
  disc(0, -108 - bob, 30, "#f5c9a0");
  c.fillStyle = "#5b3420";
  c.beginPath();
  c.arc(0, -114 - bob, 32, Math.PI * 0.92, Math.PI * 2.08);
  c.fill();
  disc(-9, -104 - bob, 3.5, "#20172f");
  disc(13, -104 - bob, 3.5, "#20172f");
  c.restore();
}
