// A purchase popup is on screen: Claude's tap is refused, and a macro stops without tapping there.
window.DEMO = { seconds: 17, stills: [2.6, 6.2, 11.2, 15.6] };

function shop(k) {
  if (k <= 0) return;
  c.save();
  c.globalAlpha = k;
  c.fillStyle = "rgba(10,8,25,.55)";
  c.fillRect(0, 0, W, H);
  box(380, 100, 520, 370, 22, "#3a2b55", "#ffd65c", 4);
  txt("Gem Shop", 640, 148, 30, "#ffe9a8", "center", true, SERIF);
  disc(856, 136, 20, "#c25b45");
  txt("✕", 856, 144, 22, "#fff", "center", true);
  for (let i = 0; i < 9; i++) disc(590 + (i % 5) * 26, 205 + Math.floor(i / 5) * 24, 13, "#6fe3d6");
  txt("Purchase 120 Gems", 640, 292, 24, "#fff", "center", true);
  box(440, 340, 180, 62, 31, "#59477a");
  txt("Cancel", 530, 379, 22, "#fff", "center", true);
  box(660, 340, 180, 62, 31, "#e2702f", "#20172f", 3);
  txt("Purchase", 750, 379, 22, "#fff", "center", true);
  c.restore();
}
function shield(x, y, k) {
  if (k <= 0) return;
  c.save();
  c.translate(x, y);
  c.scale(ez(k) * (1 + 0.15 * Math.sin(cl(k) * Math.PI)), ez(k));
  c.beginPath();
  c.moveTo(0, -46);
  c.lineTo(40, -30);
  c.quadraticCurveTo(38, 28, 0, 48);
  c.quadraticCurveTo(-38, 28, -40, -30);
  c.closePath();
  c.fillStyle = "#EB5757";
  c.fill();
  c.strokeStyle = "#fff";
  c.lineWidth = 5;
  c.stroke();
  txt("✕", 0, 14, 40, "#fff", "center", true);
  c.restore();
}

window.frame = (t) => {
  c.drawImage(meadow, 0, 0);
  hero(250, 495, 0, 0, 1.15);
  shop((t < 9.4 ? seg(t, 0.6, 1) : 1) * (1 - seg(t, 12, 12.3)));
  const claude = t < 8.2;
  controls(t, {
    state: claude ? "claude" : t >= 9.4 && t < 12.6 ? "running" : null,
    open: claude ? 1 - ez(seg(t, 1.2, 1.5)) : t >= 9.4 && t < 12.6 ? 1 - ez(seg(t, 9.4, 9.7)) : 1,
    macro: "roll-until-six",
  });
  if (claude) {
    // what Claude asked for, and the app's answer
    if (t >= 2) {
      box(40, 100, 300, 58, 16, "rgba(13,20,38,.95)", "#ff7a1a", 2);
      txt("Claude: tap “Purchase”", 62, 136, 20, "#fff");
    }
    if (t >= 4) {
      box(40, 176, 310, 146, 16, "rgba(13,20,38,.95)", M.BAD, 2);
      M.wrap("Refused by the app: the screen offers a purchase ('purchase'); this app never buys anything. Close it with its X/Cancel or Back", 60, 208, 17, 275, "#ffd0d0");
    }
    tap(750, 371, seg(t, 3.2, 3.7));
    shield(750, 371, seg(t, 3.55, 3.95) * (1 - seg(t, 7.8, 8.2)));
    if (t >= 3.6) logLine("SAFETY (Claude): refused: the screen offers a purchase");
    caption(t < 2 ? "A purchase popup is on the screen" : "Claude asks to tap it: the app says no", 1);
  } else {
    if (t >= 9.6 && t < 10.8) logLine("roll-until-six: roll a die");
    else if (t >= 10.8 && t < 13) logLine("SAFETY: refused a blind tap on the purchase popup");
    shield(750, 371, seg(t, 10.8, 11.2) * (1 - seg(t, 11.8, 12.1)));
    tap(530, 371, seg(t, 11.5, 11.95));
    tap(856, 136, seg(t, 12.05, 12.5));
    outcome(seg(t, 13, 13.4), "Quest Macros", "Roll until six: safety stop (4s)", [
      "Why: safety stop: the shop or a purchase popup",
      "was on screen (no tap made there)",
    ], false);
    caption(t < 10.8 ? "A macro meets the same popup" : t < 13 ? "It cancels, closes the shop and stops" : "Nothing was bought", 1);
  }
};
