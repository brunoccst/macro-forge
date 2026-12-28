// The macro's file beside what each of its lines does on screen, round by round.
window.DEMO = { seconds: 18, stills: [2.4, 5.4, 10.6, 15.6] };

const CODE = [
  "name: roll-until-six",
  "description: Rolls until a six.",
  "group: basic",
  "params:",
  "  max_rolls: {default: 20}",
  "setup:",
  "  - set: {rolls: 0}",
  "unknown:",
  "  - roll_die: true",
  '  - set: {rolls: "rolls + 1"}',
  '  - if: "roll == 6"',
  '    then: [{stop: "a six after {rolls} rolls"}]',
  '  - if: "rolls >= max_rolls"',
  '    then: [{stop: "no six in {rolls} rolls"}]',
];
// [time, the lines it is on, what that means]
const STEPS = [
  [0, [0, 1, 2], "A name, a description and a group put it in the app"],
  [2, [3, 4], "params: become the options you can change"],
  [3.8, [5, 6], "setup runs once: the count starts at 0"],
  [5, [8], "roll_die is the game's own step"],
  [6.2, [9], "count the roll"],
  [7, [10, 11], "not a six: go on"],
  [8, [8], "it repeats until something stops it"],
  [9, [9], "count the roll"],
  [9.7, [10, 11], "not a six: go on"],
  [10.4, [8], "one more"],
  [11.6, [9], "count the roll"],
  [12.4, [10, 11], "a six: stop, and say so"],
];
const ROLLS = [[5.2, 3], [8.2, 5], [10.6, 6]];

window.frame = (t) => {
  c.drawImage(meadow, 0, 0);
  hero(700, 495, 0, 0, 1.15);
  let v = 1,
    spin = 0,
    count = 0;
  for (const [at, value] of ROLLS) {
    if (t >= at + 0.6) v = value;
    else if (t >= at) spin = seg(t, at, at + 0.6);
    if (t >= at + 1) count++;
  }
  M.die(900, 290, v, spin, 1.2);
  if (t >= 3.8) {
    M.card(800, 380, 200, 50, "rgba(13,20,38,.92)");
    txt(`rolls = ${count}`, 900, 412, 21, "#fff", "center", true);
  }
  const running = t >= 3.8 && t < 14;
  controls(t, { state: running ? "running" : null, open: running ? 0 : t >= 14 ? ez(seg(t, 14, 14.3)) : 1, macro: "roll-until-six" });
  if (running) logLine(t < 5 ? "roll-until-six: starting" : "roll a die");
  M.pane(24, 76, 560, 470, "starter/macros/basic/roll-until-six.yaml");
  const step = STEPS.filter((s) => t >= s[0]).pop();
  CODE.forEach((s, i) => {
    const y = 134 + i * 29;
    const on = t < 12.4 + 2 && step[1].includes(i);
    if (on) box(36, y - 19, 536, 27, 6, "rgba(255,214,92,.22)", "rgba(255,214,92,.8)", 1.5);
    c.font = "16px 'DejaVu Sans Mono', monospace";
    c.textAlign = "left";
    c.fillStyle = on ? "#fff" : M.MUTED;
    c.fillText(s, 50, y);
  });
  outcome(seg(t, 14.4, 14.8), "Quest Macros", "Roll until six finished (6s)", ["Result: a six after 3 rolls"]);
  if (t < 14.4) caption(step[2], 1, 800);
};
