// A run played by hand is recorded, named, and replayed like any macro.
window.DEMO = { seconds: 20, stills: [4, 9.4, 12.6, 18.8] };

const ROLL = [640, 440],
  CHEST = [430, 470],
  DIE = [640, 250];
function scene(t, rolls, open) {
  c.drawImage(meadow, 0, 0);
  hero(250, 495, 0, 0, 1.15);
  M.chest(CHEST[0], CHEST[1], open);
  M.button(ROLL[0] - 80, ROLL[1] - 28, 160, 56, "Roll", true);
  let v = 2,
    spin = 0;
  for (const [at, value] of rolls) {
    if (t >= at + 0.45) v = value;
    else if (t >= at) spin = seg(t, at, at + 0.45);
  }
  M.die(DIE[0], DIE[1], v, spin);
}
function naming(t) {
  M.back();
  M.card(340, 130, 600, 330, "#1E272C");
  M.wrap("Recorded 3 moves in 6s, 4 text lines, 0 map views.", 370, 178, 19, 540, M.TEXT);
  txt("Tapped: Roll › Roll", 370, 212, 19, M.TEXT);
  txt("Name it, e.g. <dungeon>-map-1. Claude reads it from the phone by that name.", 370, 254, 15, M.MUTED);
  box(370, 280, 540, 48, 8, M.ALT, M.ACCENT);
  const name = "meadow-walk".slice(0, Math.floor(seg(t, 8.2, 9.3) * 11));
  txt(name + ((t * 3) % 1 < 0.6 ? "|" : ""), 388, 311, 20, M.TEXT);
  M.button(660, 376, 110, 46, "Discard");
  M.button(790, 376, 120, 46, "Save", true);
  tap(850, 399, seg(t, 9.7, 10.2));
}
function mine(t) {
  M.back();
  M.phone(440, 400, () => {
    txt("☰  Quest Macros", 460, 120, 19, M.TEXT, "left", true, SERIF);
    M.button(456, 140, 120, 38, "My macros", true);
    txt("▪ MY MACROS", 464, 216, 13, M.MUTED, "left", true);
    M.card(456, 230, 368, 96);
    txt("replay-meadow-walk", 476, 266, 18, M.TEXT, "left", true);
    txt("Recorded run · 6 s, 3 moves", 476, 296, 15, M.MUTED);
    if (t >= 11.9) M.button(456, 344, 368, 50, "✓  Selected", true);
    else M.button(456, 344, 368, 50, "Select this macro");
  });
  tap(640, 369, seg(t, 11.6, 12.1));
}

window.frame = (t) => {
  if (t >= 7.6 && t < 10.4) {
    naming(t);
    return caption("Then give the run a name");
  }
  if (t >= 10.4 && t < 12.6) {
    mine(t);
    return caption("It is listed as a recorded run");
  }
  const replay = t >= 12.6;
  scene(t, replay ? [[14.1, 3], [15.9, 6]] : [[3.5, 5], [5.1, 1]], replay ? t >= 17.2 : t >= 6.4);
  const recording = !replay && t >= 1.4 && t < 7.3;
  const running = replay && t >= 13 && t < 18;
  controls(t, {
    state: recording ? "recording" : running ? "running" : null,
    open: running ? 1 - ez(seg(t, 13, 13.3)) : 1,
    macro: replay ? "replay-meadow-walk" : "roll-until-six",
  });
  if (!replay) {
    tap(CX, buttonY(4), seg(t, 1, 1.45));
    tap(CX, buttonY(-0.6), seg(t, 6.9, 7.35));
    if (recording) logLine("recording: make your moves, then ⏹");
    const [x, y] = M.path(t, [
      [1.6, 900, 640], [3.2, ROLL[0] + 14, ROLL[1]], [4.4, ROLL[0] + 14, ROLL[1]], [4.8, ROLL[0] + 14, ROLL[1]],
      [5.3, ROLL[0] + 14, ROLL[1]], [6.1, CHEST[0] + 14, CHEST[1] - 20], [6.8, CHEST[0] + 14, CHEST[1] - 20], [7.5, 900, 660],
    ]);
    for (const [at, px, py] of [[3.3, ...ROLL], [4.9, ...ROLL], [6.2, CHEST[0], CHEST[1] - 20]]) tap(px, py, seg(t, at, at + 0.45));
    if (t > 1.6 && t < 7.3) M.finger(x, y, 1);
    caption(t < 1.4 ? "Press the camera button to record" : "Play it once by hand: every touch is kept");
  } else {
    tap(CX, buttonY(0), seg(t, 12.8, 13.25));
    for (const [at, px, py] of [[13.9, ...ROLL], [15.7, ...ROLL], [17, CHEST[0], CHEST[1] - 20]]) tap(px, py, seg(t, at, at + 0.45));
    if (running)
      logLine(t < 13.5 ? "replay 'meadow-walk': move 1 of 3: waiting for 'Roll' near (50%, 76%)"
        : t < 15.3 ? "replay 'meadow-walk': move 1 of 3: tap at (50%, 76%) on 'Roll'"
        : t < 16.6 ? "replay 'meadow-walk': move 2 of 3: tap at (50%, 76%) on 'Roll'"
        : "replay 'meadow-walk': move 3 of 3: tap at (34%, 78%)");
    outcome(seg(t, 18.1, 18.5), "Quest Macros", "Replay meadow walk finished (5s)", ["Result: replayed the recorded run 'meadow-walk' 1 time(s)", "Counted: moves 3, rounds 1"]);
    caption(t < 18.1 ? "▶ plays the same touches back" : "Done, without you", 1, 540);
  }
};
