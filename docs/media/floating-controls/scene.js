// The floating buttons over the game, and what each colour of the ring round the handle means.
window.DEMO = { seconds: 16, stills: [2.9, 6.6, 9.9, 13.2] };

// taps: [time, x, y]
const TAPS = [
  [1.2, CX, buttonY(0)], // start
  [4.6, CX, CY], // open the buttons
  [5.6, CX, buttonY(0)], // pause
  [7.6, CX, buttonY(1)], // stop
  [11.6, CX, buttonY(4)], // record
];
window.frame = (t) => {
  c.drawImage(meadow, 0, 0);
  const walking = t > 8.6 && t < 10.8 ? 1 : t > 12.4 && t < 14.6 ? 1 : 0;
  const x = 360 + 240 * seg(t, 8.6, 10.8) + 160 * seg(t, 12.4, 14.6);
  hero(x, 495, t * 9, walking, 1.15);

  let state = null,
    open = 1,
    playing = false,
    log = "",
    say = "Idle: no ring";
  if (t >= 1.35) {
    state = "running";
    playing = true;
    open = 1 - ez(seg(t, 1.35, 1.6));
    log = "roll-until-six: starting";
    say = "Blue: a macro is running";
  }
  if (t >= 2.6) log = "roll a die";
  if (t >= 4.75) open = ez(seg(t, 4.75, 5));
  if (t >= 5.75) {
    state = "paused";
    playing = false;
    say = "Amber: paused";
  }
  if (t >= 7.75) {
    state = null;
    open = 1;
    log = "";
    say = "Stopped: no ring again";
  }
  if (t >= 8.5) {
    state = "claude";
    open = 1 - ez(seg(t, 8.5, 8.75));
    say = "Orange: Claude is controlling the game";
  }
  if (t >= 10.9) {
    state = null;
    open = ez(seg(t, 10.9, 11.15));
    say = "Idle: the buttons come back";
  }
  if (t >= 11.75) {
    state = "recording";
    say = "Red: recording a run you play by hand";
  }
  if (t > 12.2 && t < 14.8) for (const at of [12.4, 13.5]) tap(420 + (at - 12.4) * 200, 500, seg(t, at, at + 0.45));
  controls(t, { state, open, playing, macro: "roll-until-six" });
  logLine(log);
  for (const [at, tx, ty] of TAPS) tap(tx, ty, seg(t, at - 0.15, at + 0.3));
  caption(say, 1, 560);
};
