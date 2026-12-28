// What a macro expects is not there: it saves a screenshot, searches, and says so at the end.
window.DEMO = { seconds: 18, stills: [3.6, 5.4, 9.4, 16.4] };

const SPOT = 560,
  REAL = 930;
window.frame = (t) => {
  c.drawImage(meadow, 0, 0);
  // the chest is not where the macro has it stored
  M.chest(REAL, 470, t >= 11.6);
  const [x] = M.path(t, [[1, 200, 0], [3.2, SPOT - 120, 0], [6.6, SPOT - 120, 0], [8, 380, 0], [10.8, REAL - 70, 0]]);
  const walking = (t > 1 && t < 3.2) || (t > 6.6 && t < 10.8);
  hero(x, 495, t * 12, walking ? 1 : 0, 1.15);
  if (t >= 3.2 && t < 8) {
    c.setLineDash([10, 9]);
    box(SPOT - 40, 420, 80, 56, 10, null, t > 3.7 ? M.BAD : "#fff", 3);
    c.setLineDash([]);
    txt(t > 3.7 ? "not there" : "stored spot", SPOT, 405, 19, "#fff", "center", true);
  }
  // searching: the circle of what is in view
  if (t >= 6.8 && t < 10.8) {
    c.strokeStyle = "rgba(255,214,92,.8)";
    c.lineWidth = 4;
    c.beginPath();
    c.arc(x, 430, 70 + ((t * 90) % 90), 0, 7);
    c.stroke();
  }
  controls(t, { state: t >= 0.6 && t < 12.6 ? "running" : null, open: t < 12.6 ? 1 - ez(seg(t, 0.6, 0.9)) : ez(seg(t, 12.6, 12.9)), macro: "chest-run" });
  // the saved screenshot, after the flash
  if (t >= 4.3 && t < 7.2) {
    const k = ez(seg(t, 4.3, 4.8));
    c.save();
    c.globalAlpha = 1 - seg(t, 6.8, 7.2);
    c.translate(40, 90 + (1 - k) * 60);
    box(0, 0, 340, 190, 10, "#fff");
    c.drawImage(meadow, 0, 0, W, H, 8, 8, 324, 146);
    txt("missing-chest-run.jpg", 14, 178, 16, "#0A1230", "left", true);
    c.restore();
  }
  if (t >= 4 && t < 4.35) {
    c.fillStyle = `rgba(255,255,255,${1 - seg(t, 4, 4.35)})`;
    c.fillRect(0, 0, W, H);
  }
  tap(REAL, 450, seg(t, 11.3, 11.75));
  if (t < 12.8)
    logLine(t < 0.8 ? "" : t < 3.8 ? "chest-run: walking to the stored chest spot"
      : t < 6.6 ? "FALLBACK (discovery): the chest is not at its stored spot [screenshot]"
      : t < 11 ? "chest-run: looking around for the chest" : "chest-run: opening the chest");
  outcome(seg(t, 13.2, 13.6), "Quest Macros", "Chest run finished (11s)", [
    "Result: the chest is open",
    "Fell back to discovery: the chest is not at its",
    "stored spot (saved for fixing)",
    "Counted: chests 1",
  ]);
  caption(t < 3.6 ? "The macro walks to where the chest should be" : t < 6.6 ? "Not there: it saves a picture of the screen"
    : t < 13.2 ? "Then it searches" : "And the report says so, to be fixed", 1, 540);
};
