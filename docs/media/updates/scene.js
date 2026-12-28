// A changed macro, and then changed logic, reach the phone from GitHub with no install.
window.DEMO = { seconds: 18, stills: [3.4, 7.6, 11.2, 15.8] };

function packet(t, a, label) {
  const k = seg(t, a, a + 1.4);
  if (k <= 0 || k >= 1) return;
  const x = 500 + ez(k) * 250,
    y = 250 - Math.sin(k * Math.PI) * 80;
  box(x - 62, y - 22, 124, 44, 10, "#e2702f", "#fff", 2);
  txt(label, x, y + 6, 16, "#fff", "center", true);
}
window.frame = (t) => {
  M.back();
  const logic = t >= 9;
  M.pane(50, 110, 520, 360, logic ? "StarterPlugin.kt" : "roll-until-six.yaml");
  const code = (s, y, color = M.TEXT) => {
    c.font = "17px 'DejaVu Sans Mono', monospace";
    c.textAlign = "left";
    c.fillStyle = color;
    c.fillText(s, 76, y);
  };
  if (!logic) {
    code("name: roll-until-six", 180);
    code("params:", 214);
    const changed = t >= 1.4;
    if (changed) box(66, 228, 488, 30, 6, "rgba(111,207,151,.18)");
    code(`  max_rolls: {default: ${changed ? 30 : 20}}`, 248, changed ? M.GOOD : M.TEXT);
    code("unknown:", 282);
    code("  - roll_die: true", 316);
  } else {
    const changed = t >= 9.9;
    code('"roll_die" -> {', 180);
    if (changed) box(66, 194, 488, 30, 6, "rgba(111,207,151,.18)");
    code('  status("rolling the die")', 214, changed ? M.GOOD : M.BG);
    code('  vars["roll"] = (1..6).random()', 248);
    code("}", 282);
  }
  M.button(70, 396, 200, 48, (t >= 2.6 && !logic) || t >= 10.9 ? "✓  Pushed" : "Push to GitHub", true);
  tap(170, 420, seg(t, 2.2, 2.7));
  tap(170, 420, seg(t, 10.5, 11));
  M.pane(700, 110, 530, 360, "Quest Macros · System → Log");
  M.log(t, 724, 178, logic
    ? [
        [12.6, "loading the logic of a new build…", M.MUTED],
        [13.4, "logic: now using the logic pack", M.TEXT],
        [13.5, "  0.0.42-dev (main@9c1e7aa)", M.TEXT],
        [14.4, "loaded: no app install needed", M.GOOD],
        [15.4, "roll-until-six: rolling the die", M.ACCENT],
      ]
    : [
        [4.6, "downloading the macros…", M.MUTED],
        [5.6, "macros updated to main@4f2a9d1", M.GOOD],
        [6.2, "  (4 macros)", M.GOOD],
        [7.2, "roll-until-six: starting", M.ACCENT],
        [7.9, "  Max rolls: 30", M.ACCENT],
      ], 17, 34);
  packet(t, 3, "macro pack");
  packet(t, 11.2, "logic pack");
  caption(t < 3 ? "Change a macro and push it" : t < 9 ? "The phone downloads it: nothing to install"
    : t < 12.6 ? "The app's logic updates the same way" : "The next run uses the new code");
};
