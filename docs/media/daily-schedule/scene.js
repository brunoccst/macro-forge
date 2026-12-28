// The daily schedule is switched on in the settings; the next day the macro starts by itself.
window.DEMO = { seconds: 17, stills: [3.4, 6.4, 9.6, 15.2] };

function settings(t) {
  M.back();
  M.phone(420, 440, () => {
    txt("☰  System · Settings", 440, 120, 19, M.TEXT, "left", true, SERIF);
    M.card(436, 136, 408, 440);
    const on = t >= 1.6;
    txt("Daily schedule", 456, 172, 18, M.TEXT, "left", true);
    M.toggle(780, 166, on);
    M.wrap("Runs a macro every day a few minutes after the game's daily reset, with its own saved options.", 456, 198, 13, 370);
    txt("Macro to run", 456, 260, 14, M.TEXT, "left", true);
    M.field(456, 270, 368, t >= 3.2 ? "roll-until-six  ▾" : "choose  ▾");
    txt("Daily reset (UTC)", 456, 338, 14, M.TEXT, "left", true);
    M.field(456, 348, 368, "00:00");
    txt("Minutes after the reset", 456, 414, 14, M.TEXT, "left", true);
    M.field(456, 424, 368, "10");
    txt(on ? "Next run: Tue 00:10 (your time)." : "Off.", 456, 494, 15, on ? M.GOOD : M.MUTED);
  });
  tap(801, 166, seg(t, 1.3, 1.8));
  tap(640, 288, seg(t, 2.9, 3.4));
}
function clock(t) {
  M.back();
  const k = seg(t, 5, 8);
  const minutes = Math.round(19 * 60 + ez(k) * (5 * 60 + 10)) % 1440;
  const two = (n) => String(n).padStart(2, "0");
  txt(`${two(Math.floor(minutes / 60))}:${two(minutes % 60)}`, 640, 280, 120, M.TEXT, "center", true);
  txt(k < 0.96 ? "Monday" : "Tuesday", 640, 330, 26, M.MUTED, "center");
  box(340, 390, 600, 12, 6, M.ALT);
  box(340, 390, 600 * ez(k), 12, 6, M.ACCENT);
  const reset = 340 + 600 * (300 / 310);
  box(reset - 2, 376, 4, 40, 2, M.AMBER);
  txt("daily reset", reset, 446, 16, M.AMBER, "center");
}

window.frame = (t) => {
  if (t < 4.6) {
    settings(t);
    return caption("Turn on the daily schedule and pick a macro");
  }
  if (t < 8.6) {
    clock(t);
    return caption("Nobody touches the phone");
  }
  c.drawImage(meadow, 0, 0);
  hero(470, 495, 0, 0, 1.15);
  const running = t >= 9.6 && t < 12.6;
  const rolls = Math.floor(seg(t, 10, 12.4) * 3);
  if (t >= 10) M.die(640, 300, [3, 5, 2, 6][rolls], rolls < 3 ? (t * 1.3) % 1 : 0);
  controls(t, { state: running ? "running" : null, open: running ? 1 - ez(seg(t, 9.6, 9.9)) : 1, macro: "roll-until-six" });
  if (t >= 8.9 && t < 11) {
    box(330, 90, 620, 74, 18, "rgba(13,20,38,.96)", M.ACCENT, 2);
    txt("Quest Macros", 356, 118, 15, M.ACCENT);
    txt("Scheduled roll-until-six started", 356, 146, 20, "#fff", "left", true);
  }
  if (t >= 9 && t < 13) logLine(t < 10 ? "schedule: starting roll-until-six" : "roll a die");
  outcome(seg(t, 13, 13.4), "Quest Macros", "Roll until six finished (3s)", ["Result: a six after 4 rolls"]);
  if (t >= 11) caption(t < 13 ? "It runs on its own" : "And the result waits for you", 1, 540);
};
