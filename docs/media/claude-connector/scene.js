// Claude playing the starter game through the phone connector: a chat on the left, the phone on the right.
window.DEMO = { seconds: 17, stills: [2.4, 6.2, 10.4, 15.5] };

const GX = 470,
  GY = 100,
  S = 0.61; // the phone's screen inside the picture
// what the chat shows, and when
const CHAT = [
  [0.6, "me", "Roll the die until you get a six."],
  [2.0, "tool", "screenshot"],
  [3.6, "claude", "I see the Roll button. Tapping it."],
  [4.6, "tool", "tap"],
  [6.4, "tool", "read_text  →  You rolled 2"],
  [7.6, "tool", "tap"],
  [9.4, "tool", "read_text  →  You rolled 5"],
  [10.6, "tool", "tap"],
  [12.4, "tool", "read_text  →  You rolled 6"],
  [13.8, "claude", "Done: a six on the third roll."],
];
const ROLLS = [
  [5.0, 2],
  [8.0, 5],
  [11.0, 6],
];
function bubble(kind, s, y) {
  const tool = kind === "tool",
    me = kind === "me",
    size = tool ? 15 : 18;
  c.font = `${size}px ${tool ? "'DejaVu Sans Mono', monospace" : SANS}`;
  const w = c.measureText(s).width + (tool ? 46 : 30),
    h = tool ? 28 : 38,
    x = me ? 418 - w : 30;
  if (tool) {
    box(x, y, w, h, 8, "#1b2030", "#343c55", 1);
    disc(x + 16, y + h / 2, 4, "#FF7A1A");
    txt(s, x + 28, y + 19, size, "#c5cde0", "left", false, "'DejaVu Sans Mono', monospace");
  } else {
    box(x, y, w, h, 16, me ? "#3a4a7a" : "#252b3d");
    txt(s, x + 15, y + 25, size, "#fff");
  }
  return h + 9;
}
function die(x, y, n, spin) {
  c.save();
  c.translate(x, y);
  c.rotate(spin);
  box(-60, -60, 120, 120, 20, "#fffaf0", "#3a2b20", 5);
  const d = { 1: [[0, 0]], 2: [[-1, -1], [1, 1]], 3: [[-1, -1], [0, 0], [1, 1]] };
  d[4] = [...d[2], [1, -1], [-1, 1]];
  d[5] = [...d[4], [0, 0]];
  d[6] = [...d[4], [-1, 0], [1, 0]];
  for (const [a, b] of d[n]) disc(a * 31, b * 31, 11, "#c2402e");
  c.restore();
}
function game(t) {
  c.drawImage(meadow, 0, 0);
  hero(330, 500, 0, 0, 1.15);
  let n = 1,
    spin = 0,
    said = "";
  for (const [at, v] of ROLLS) {
    if (t < at) continue;
    const k = seg(t, at, at + 0.6);
    n = k < 1 ? 1 + (Math.floor(k * 14) % 6) : v;
    spin = (1 - ez(k)) * 7;
    said = k < 1 ? "" : `You rolled ${v}`;
  }
  die(640, 250, n, spin);
  if (said) {
    box(500, 350, 280, 56, 14, "rgba(20,24,40,.85)", "#fff", 2);
    txt(said, 640, 387, 27, "#fff", "center", true);
  }
  box(930, 420, 200, 76, 38, "#e2702f", "#5b2a10", 5);
  txt("Roll", 1030, 470, 34, "#fff", "center", true);
  for (const [at] of ROLLS) tap(1030, 458, seg(t, at - 0.35, at + 0.15));
  const claude = t >= 2;
  controls(t, { state: claude ? "claude" : null, open: claude ? 1 - ez(seg(t, 2, 2.25)) : 1, macro: "pick a macro" });
}
window.frame = (t) => {
  c.fillStyle = "#0b0e17";
  c.fillRect(0, 0, W, H);
  txt("Claude", 30, 44, 24, "#fff", "left", true, SERIF);
  txt("with your phone connector", 134, 44, 15, "#97A3BC");
  const shown = CHAT.filter(([at]) => t >= at);
  const height = shown.reduce((sum, [, kind]) => sum + (kind === "tool" ? 37 : 47), 0);
  c.save();
  c.beginPath();
  c.rect(0, 62, 448, H - 92);
  c.clip();
  let y = 70 - Math.max(0, height - (H - 110));
  for (const [at, kind, s] of shown) {
    c.globalAlpha = seg(t, at, at + 0.25);
    y += bubble(kind, s, y);
  }
  c.restore();
  box(GX - 12, GY - 12, W * S + 24, H * S + 24, 22, "#1c2233", "#3b4666", 3);
  c.save();
  c.translate(GX, GY);
  c.scale(S, S);
  c.beginPath();
  c.roundRect(0, 0, W, H, 20);
  c.clip();
  game(t);
  c.restore();
  txt("Claude  →  your relay  →  your phone", GX + (W * S) / 2, GY + H * S + 50, 17, "#97A3BC", "center");
  if (t >= 2) txt("Orange ring: Claude is controlling the game", GX + (W * S) / 2, GY + H * S + 82, 19, "#FF9B4D", "center", true);
};
