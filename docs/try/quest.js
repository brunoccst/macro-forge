// The page's game: Pocket Quest, the made-up starter game, and its roll-until-six macro. menu.js is the part that
// knows no game; this file is what a page of another game would replace.
{
  const W = 1280, H = 576, DIE = { x: 660, y: 330 }, ROLL = 1.3, INTRO = 0.9, OUTRO = 0.5;
  // `?seed=` fixes the rolls, for the film; a visitor gets new ones each run
  const seed = +new URLSearchParams(location.search).get("seed") || 0;
  const manual = new URLSearchParams(location.search).has("film");
  const cl = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
  const rng = (s) => () => (s = (s * 16807) % 2147483647) / 2147483647;

  function box(g, x, y, w, h, r, fill, stroke, line = 2) {
    g.beginPath();
    g.roundRect(x, y, w, h, r);
    if (fill) (g.fillStyle = fill), g.fill();
    if (stroke) (g.strokeStyle = stroke), (g.lineWidth = line), g.stroke();
  }
  function disc(g, x, y, r, fill) {
    g.fillStyle = fill;
    g.beginPath();
    g.arc(x, y, r, 0, 7);
    g.fill();
  }
  function txt(g, s, x, y, size, color = "#fff", align = "left", bold = false) {
    g.font = `${bold ? "bold " : ""}${size}px Roboto, system-ui, sans-serif`;
    g.textAlign = align;
    g.fillStyle = color;
    g.fillText(s, x, y);
  }

  // the background is painted once
  const meadow = document.createElement("canvas");
  meadow.width = W;
  meadow.height = H;
  {
    const g = meadow.getContext("2d"), r = rng(11);
    const sky = g.createLinearGradient(0, 0, 0, 300);
    sky.addColorStop(0, "#5aa9e6");
    sky.addColorStop(1, "#cdeeff");
    g.fillStyle = sky;
    g.fillRect(0, 0, W, H);
    for (let i = 0; i < 7; i++) {
      const x = r() * W, y = 40 + r() * 130;
      for (let k = 0; k < 4; k++) disc(g, x + k * 30, y - (k % 3) * 9, 22 + r() * 14, "rgba(255,255,255,.8)");
    }
    for (const [base, amp, col] of [[300, 60, "#8fc79a"], [340, 44, "#6fb36f"], [380, 24, "#58a24f"]]) {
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
    for (let i = 0; i < 220; i++) disc(g, r() * W, 400 + r() * 170, 2 + r() * 2.5, ["#fff6b0", "#ffffff", "#ffb3c7", "#3f8a3c"][i % 4]);
    box(g, 920, 270, 150, 110, 6, "#f2e2c4", "#6b4a32", 3);
    g.fillStyle = "#c25b45";
    g.beginPath();
    g.moveTo(900, 276);
    g.lineTo(995, 196);
    g.lineTo(1090, 276);
    g.fill();
    box(g, 975, 318, 40, 62, 18, "#7a5236");
    for (const x of [130, 1150]) {
      box(g, x - 10, 300, 20, 90, 4, "#7a5236");
      for (const [dx, dy, rad] of [[0, -20, 52], [-34, 14, 36], [34, 14, 36]]) disc(g, x + dx, 290 + dy, rad, "#3f8f45");
    }
  }

  function hero(g, x, y, t, jump) {
    const bob = Math.sin(t * 2.4) * 2 - jump * 34;
    g.fillStyle = "rgba(0,0,0,.22)";
    g.beginPath();
    g.ellipse(x, y + 4, 40, 9, 0, 0, 7);
    g.fill();
    box(g, x - 21, y - 35, 16, 37, 6, "#4a3b68", "#20172f", 2.5);
    box(g, x + 5, y - 35, 16, 37, 6, "#4a3b68", "#20172f", 2.5);
    box(g, x - 28, y - 95 + bob, 56, 68, 18, "#e2702f", "#20172f", 2.5);
    disc(g, x, y - 125 + bob, 34, "#f5c9a0");
    g.fillStyle = "#5b3420";
    g.beginPath();
    g.arc(x, y - 132 + bob, 36, Math.PI * 0.92, Math.PI * 2.08);
    g.fill();
    disc(g, x - 10, y - 120 + bob, 4, "#20172f");
    disc(g, x + 15, y - 120 + bob, 4, "#20172f");
  }

  const PIPS = { 1: [4], 2: [0, 8], 3: [0, 4, 8], 4: [0, 2, 6, 8], 5: [0, 2, 4, 6, 8], 6: [0, 2, 3, 5, 6, 8] };
  function die(g, value, spin, lift, gold) {
    g.save();
    g.translate(DIE.x, DIE.y - lift);
    g.rotate(spin);
    box(g, -58, -58, 116, 116, 22, gold ? "#ffe9a3" : "#fbf7ef", "#20172f", 5);
    for (const p of PIPS[value]) disc(g, ((p % 3) - 1) * 32, (Math.floor(p / 3) - 1) * 32, 11, "#20172f");
    g.restore();
  }

  function draw(g, run, T, t) {
    g.drawImage(meadow, 0, 0);
    let value = 1, spin = 0, lift = 0, jump = 0, tap = 0, rolled = 0;
    if (run) {
      const i = Math.floor((T - INTRO) / ROLL), u = T - INTRO - i * ROLL;
      if (i >= run.rolls.length) (rolled = run.rolls.length), (value = run.rolls[rolled - 1]);
      else if (i >= 0) {
        tap = cl(u / 0.4);
        const fly = cl((u - 0.2) / 0.6);
        rolled = i + (fly >= 1 ? 1 : 0);
        value = fly <= 0 ? (i ? run.rolls[i - 1] : 1) : fly < 1 ? 1 + (Math.floor(u * 18) % 6) : run.rolls[i];
        spin = fly < 1 ? fly * Math.PI * 2 : 0;
        lift = Math.sin(Math.PI * fly) * 130;
      }
      if (value === 6 && !spin && rolled) jump = Math.abs(Math.sin(t * 7));
    }
    hero(g, 440, 500, t, jump);
    g.fillStyle = "rgba(0,0,0,.2)";
    g.beginPath();
    g.ellipse(DIE.x, DIE.y + 74, 70 - lift / 5, 14, 0, 0, 7);
    g.fill();
    die(g, value, spin, lift, value === 6 && !spin && rolled > 0);
    box(g, DIE.x - 80, 432, 160, 56, 28, "#f7f6f2", "#182656", 4);
    txt(g, "Roll", DIE.x, 469, 27, "#182656", "center", true);
    box(g, 26, 22, 200, 46, 23, "rgba(8,12,26,.6)");
    txt(g, `Pocket Quest · rolls ${rolled}`, 126, 52, 19, "#fff", "center", true);
    if (tap > 0 && tap < 1) {
      g.strokeStyle = `rgba(255,214,92,${1 - tap})`;
      g.lineWidth = 5;
      g.beginPath();
      g.arc(DIE.x, 460, 14 + tap * 40, 0, 7);
      g.stroke();
      disc(g, DIE.x, 460, 13, `rgba(255,240,180,${(1 - tap) * 0.75})`);
    }
    txt(g, "Mock-up drawn for this project, not a real game", 14, H - 10, 13, "rgba(255,255,255,.75)");
  }

  let runs = 0;
  function build({ max_rolls }) {
    const r = rng(seed ? seed + runs++ : 1 + Math.floor(Math.random() * 2147483000));
    r(), r();
    const rolls = [];
    while (rolls.length < max_rolls && rolls.at(-1) !== 6) rolls.push(1 + Math.floor(r() * 6));
    const won = rolls.at(-1) === 6;
    const length = INTRO + rolls.length * ROLL + OUTRO;
    const sounds = rolls.flatMap((v, i) => [[INTRO + i * ROLL, "tap"], [INTRO + i * ROLL + 0.2, "roll"]]);
    sounds.push([INTRO + rolls.length * ROLL - 0.45, won ? "six" : "none"]);
    const log = (T) => (T < INTRO ? "roll-until-six: starting" : "roll a die");
    const secs = (T) => `${Math.floor(T)}s`;
    return {
      rolls,
      length,
      sounds,
      log,
      music: () => "meadow",
      // a die in the air lands before a pause or a stop takes hold
      hold(T) {
        const i = Math.floor((T - INTRO) / ROLL), u = T - INTRO - i * ROLL;
        return i >= 0 && i < rolls.length && u < 0.8 ? INTRO + i * ROLL + 0.8 : T;
      },
      result(T, stopped) {
        const why = won ? `a six after ${rolls.length} rolls` : `no six in ${rolls.length} rolls`;
        const title = `Roll until six ${stopped ? "stopped by you" : "finished"} (${secs(T)})`;
        const lines = stopped ? ["Why: stop requested", `Where: doing "${log(T)}"`] : [`Result: ${why}`];
        lines.push("Got: nothing read");
        return { title, lines, stat: `${secs(T)} · ${stopped ? "stopped by you" : why}` };
      },
    };
  }

  // the film drives the clock itself and notes what would be heard, and when
  const heard = [];
  let clock = 0, playing = null;
  const recorder = {
    on: true,
    start() {},
    set(on) { this.on = on; },
    play: (name) => heard.push([clock, name]),
    tune: (name) => name !== playing && heard.push([clock, "tune", (playing = name)]),
  };

  const menu = DemoMenu(document.getElementById("demo"), {
    appName: "Quest Macros",
    lead: "Macros · Basic",
    macro: "roll-until-six",
    description: "Rolls the starter game's die until a six comes up.",
    groups: [["Basic", ["roll-until-six"]]],
    tabs: ["In use", "Basic"],
    options: [{ key: "max_rolls", name: "Max rolls", help: "rolls at most", value: 20, choices: [[3, "3"], [8, "8"], [20, "20"]] }],
    art: { dir: "art/", ext: "svg" },
    screen: { width: W, height: H, label: "A made-up game: a hero and a die in a meadow" },
    draw,
    build,
    done: "done",
    music: "meadow",
    sound: manual ? recorder : DemoSound({ dir: "sound/", clips: ["tap", "roll", "six", "none", "done"], loops: { meadow: 9.6 } }),
    manual,
  });
  if (manual) window.filming = { heard, tap: () => heard.push([clock, "tap"]), step: (dt) => ((clock += dt), menu.step(dt)) };
}
