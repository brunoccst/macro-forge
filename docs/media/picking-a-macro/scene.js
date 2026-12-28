// Picking a macro on the app's Macros page, setting its option, and running it over the game.
window.DEMO = { seconds: 17, stills: [2.2, 6.6, 9, 15.2] };

const PX = 440,
  PW = 400; // the phone held upright, in the middle
const BG = "#0A0E18",
  CARD = "#121A2B",
  ALT = "#1A2440",
  TEXT = "#EEF0F4",
  MUTED = "#97A3BC",
  ACCENT = "#B4C8F0";

const wrap = (s, x, y, size, max, color) => {
  c.font = `${size}px ${SANS}`;
  let line = "";
  for (const w of s.split(" ")) {
    if (c.measureText(line + w).width > max && line) {
      txt(line, x, y, size, color);
      y += size * 1.35;
      line = "";
    }
    line += w + " ";
  }
  txt(line, x, y, size, color);
};
function toggle(x, y, on) {
  box(x, y - 11, 42, 22, 11, on ? "#3a5590" : "#28344F");
  disc(x + (on ? 31 : 11), y, 10, on ? ACCENT : MUTED);
}
function bezel(x, y, w, h, label) {
  box(x, y, w, h, h / 2, "#c9d4ea");
  box(x + 3, y + 3, w - 6, h - 6, h / 2, "#182656");
  box(x + 5, y + 5, w - 10, h - 10, h / 2, "#F7F6F2");
  txt(label, x + w / 2, y + h / 2 + 6, 17, "#0A1230", "center", true);
}
function phone(f) {
  c.fillStyle = "#05070d";
  c.fillRect(0, 0, W, H);
  box(PX - 12, 74, PW + 24, H, 34, "#1c2233", "#3b4666", 3);
  c.save();
  c.beginPath();
  c.roundRect(PX, 86, PW, H - 86, 22);
  c.clip();
  c.fillStyle = BG;
  c.fillRect(PX, 86, PW, H - 86);
  f();
  c.restore();
}
function list(t) {
  txt("☰  Quest Macros", PX + 20, 120, 19, TEXT, "left", true, SERIF);
  box(PX + 16, 136, PW - 32, 42, 21, CARD);
  txt("Search macros", PX + 40, 163, 16, MUTED);
  let x = PX + 16;
  const tab = t < 1.3 ? 0 : 2;
  ["In use", "My macros", "Basic"].forEach((s, i) => {
    const w = [84, 116, 76][i];
    if (i === tab) bezel(x, 192, w, 38, s);
    else {
      box(x, 192, w, 38, 19, ALT);
      txt(s, x + w / 2, 217, 16, TEXT, "center", true);
    }
    x += w + 8;
  });
  txt("▪ BASIC", PX + 24, 264, 13, MUTED, "left", true);
  box(PX + 16, 278, PW - 32, 108, 18, CARD);
  txt("roll-until-six", PX + 34, 312, 18, TEXT, "left", true);
  wrap("Rolls the starter game's die until a six comes up.", PX + 34, 340, 14, 270, MUTED);
  toggle(PX + PW - 72, 332, true);
}
function detail(t) {
  const typed = t >= 6.2;
  txt("‹  Back", PX + 22, 118, 17, ACCENT, "left", true);
  box(PX + 16, 132, PW - 32, 116, 18, CARD);
  txt("roll-until-six", PX + 34, 168, 21, TEXT, "left", true);
  txt("Basic", PX + 34, 190, 14, MUTED);
  wrap("Rolls the starter game's die until a six comes up.", PX + 34, 216, 14, 330, MUTED);
  txt("OPTIONS", PX + 24, 282, 13, MUTED, "left", true);
  const help = t >= 4.6;
  box(PX + 16, 296, PW - 32, help ? 92 : 66, 18, CARD);
  txt("Max rolls", PX + 34, 336, 18, TEXT, "left", true);
  txt("ⓘ", PX + 130, 336, 18, help ? ACCENT : MUTED);
  if (help) txt("rolls at most", PX + 34, 370, 14, MUTED);
  const focus = t > 5.4 && t < 6.8;
  box(PX + PW - 122, 310, 86, 38, 10, ALT, focus ? ACCENT : "#28344F");
  txt((typed ? "8" : t > 5.8 ? "" : "20") + (focus && (t * 3) % 1 < 0.6 ? "|" : ""), PX + PW - 79, 336, 18, TEXT, "center");
  const chosen = t >= 7.8;
  bezel(PX + 16, 404, PW - 32, 50, chosen ? "✓  Selected" : "Select this macro");
  wrap(
    chosen ? "This is the macro the floating ▶ starts." : "The floating buttons then start, pause and stop it.",
    PX + 24, 480, 14, PW - 48, MUTED,
  );
  if (t > 8 && t < 9.9) {
    c.globalAlpha = fade(t, 8, 9.9);
    box(PX + 22, 508, PW - 44, 56, 16, "#2a3350");
    wrap("roll-until-six selected: start it with ▶ on the floating buttons.", PX + 38, 532, 14, PW - 76, TEXT);
    c.globalAlpha = 1;
  }
}
function game(t) {
  c.drawImage(meadow, 0, 0);
  hero(470, 495, 0, 0, 1.15);
  const run = t >= 11.4 && t < 13.9;
  const n = Math.min(4, 1 + Math.floor(Math.max(0, t - 12) / 0.45));
  controls(t, {
    state: run ? "running" : null,
    open: run ? 1 - ez(seg(t, 11.4, 11.65)) : t >= 13.9 ? ez(seg(t, 13.9, 14.15)) : 1,
    playing: run,
    macro: "roll-until-six",
  });
  if (run) logLine(t < 12 ? "roll-until-six: starting" : `roll a die`);
  tap(CX, buttonY(0), seg(t, 11.1, 11.55));
  outcome(seg(t, 14.1, 14.5), "Quest Macros", "Roll until six finished (3s)", ["Result: a six after 4 rolls"]);
  caption(t < 11.4 ? "Back in the game: ▶ starts the macro you picked" : t < 14.1 ? "It runs by itself" : "Then it says how it went", 1, 540);
}

window.frame = (t) => {
  if (t >= 10) return game(t);
  phone(() => (t < 2.9 ? list(t) : detail(t)));
  const step = t < 2.9 ? "Pick a macro" : t < 7.2 ? "Set its options" : "Select it";
  caption(step);
  tap(PX + 278, 211, seg(t, 1.1, 1.6));
  tap(PX + 150, 320, seg(t, 2.6, 3.1));
  tap(PX + 138, 330, seg(t, 4.35, 4.85));
  tap(PX + PW - 79, 329, seg(t, 5.2, 5.7));
  tap(PX + 200, 429, seg(t, 7.55, 8.05));
};
