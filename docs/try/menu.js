// The app's floating controls, clickable, over a game drawn by the page: the round handle, the macro picker, the
// app's screen with the macro's options, start / pause / stop / restart, the live log and the outcome card (drawn
// after ControlsOverlay.kt, LiveLog and RunSummary.kt). It knows no game: a page gives it everything below and
// loads menu.css. Needs no library and no build.
//
// DemoMenu(element, {
//   appName, lead: the app screen's heading line ("Macros · Basic"),
//   macro, description: the one macro that plays here,
//   groups: [[group, [macro, ...]]] for the picker, tabs: ["In use", ...]; other names are shown greyed out,
//   options: [{key, name, help, value, choices: [[value, label], ...]}],
//   art: {dir, ext}: the overlay_bubble/_play/_pause/_stop/_restart/_home pictures,
//   screen: {width, height, label}: the canvas the game is drawn on,
//   music: the loop heard between runs,
//   draw(ctx, run, T, t): paints it; run is null between runs, T the run's clock, t the world's,
//   build(options): a run: {length (s), sounds: [[at, clip]], log(T), music(T) -> loop name,
//                   hold(T) -> where a pause or stop may freeze it, result(T, stopped) -> {title, lines, stat}},
//   sound: DemoSound(...) from sound.js, or anything with start(), set(on), play(clip), tune(loop) and `on`,
//   done: the clip played when a run finishes,
//   manual: true to drive the clock yourself with step(seconds), as a film does.
// }) returns {step}.
function DemoMenu(root, config) {
  const ICON = {
    loud: '<svg viewBox="0 0 24 24"><path d="M4 9v6h4l5 4V5L8 9zM16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12"/></svg>',
    quiet: '<svg viewBox="0 0 24 24"><path d="M4 9v6h4l5 4V5L8 9zM17 9.5l5 5M22 9.5l-5 5"/></svg>',
    grow: '<svg viewBox="0 0 24 24"><path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"/></svg>',
    close: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
  };
  const art = (name) => `${config.art.dir}overlay_${name}.${config.art.ext}`;
  const Sound = config.sound;
  const MACRO = config.macro;
  root.classList.add("demo-menu");
  root.innerHTML = SHELL;
  const $ = (name) => root.querySelector(`[data-id="${name}"]`);
  const stage = $("stage"), over = $("over"), badge = $("badge"), menu = $("menu"), picker = $("picker"), app = $("app");
  const canvas = $("canvas"), ctx = canvas.getContext("2d");
  canvas.width = config.screen.width;
  canvas.height = config.screen.height;
  canvas.setAttribute("aria-label", config.screen.label);
  stage.style.setProperty("--ratio", config.screen.width / config.screen.height);
  $("slot").style.setProperty("--ratio", config.screen.width / config.screen.height);
  for (const img of root.querySelectorAll("img[data-art]")) img.src = art(img.dataset.art);
  $("lead").textContent = config.lead;
  $("title").textContent = MACRO;
  $("about").textContent = config.description;
  const options = Object.fromEntries(config.options.map((o) => [o.key, o.value]));
  const past = [];
  let selected = null, tab = config.tabs[0], begun = false, folded = true;
  let run = null, T = 0, played = 0, world = 0, state = "idle", settleTo = null; // state: idle, running, paused
  let turned = false, tipUntil = 0, noteUntil = 0, note = "";

  // --- running a macro ---------------------------------------------------------------------------
  function start() {
    if (!selected) return say("Pick a macro first");
    hideEnd();
    showApp(false);
    run = config.build({ ...options });
    T = 0;
    played = -1;
    settleTo = null;
    state = "running";
    tipUntil = world + 3.5;
    fold(true);
    refresh();
  }
  function pause() {
    state = state === "paused" ? "running" : "paused";
    settleTo = state === "paused" ? run.hold(T) : null;
    refresh();
  }
  function finish(stopped) {
    const r = run.result(T, stopped);
    past.unshift(`${stopped ? "■" : "✓"} ${r.stat}`);
    state = "idle";
    settleTo = stopped ? run.hold(T) : null;
    if (!stopped && config.done) Sound.play(config.done);
    $("endApp").textContent = config.appName;
    $("endTitle").textContent = r.title;
    $("endLines").replaceChildren(...r.lines.map((l) => el("p", l, l[0] === "•" ? "dot" : "")));
    $("end").hidden = false;
    fold(false);
    refresh();
  }
  function hideEnd() {
    $("end").hidden = true;
  }

  function step(dt) {
    world += dt;
    if (state === "running" || (settleTo !== null && T < settleTo)) {
      T = Math.min(T + dt, settleTo ?? run.length);
      for (const [at, name] of run.sounds) if (at > played && at <= T) Sound.play(name);
      played = T;
    }
    if (begun) Sound.tune(run ? run.music(T) : config.music);
    if (state === "running" && T >= run.length) finish(false);
    // once a run is over and its message is closed, the game is as it was before
    if (state === "idle" && run && $("end").hidden) run = null, T = 0, settleTo = null;
    if (app.hidden) config.draw(ctx, run, T, world);
    const log = state === "idle" ? "" : run.log(T);
    if ($("log").textContent !== log) $("log").textContent = log;
    $("log").hidden = !log || !app.hidden;
    tip();
  }
  let last = 0;
  function frame(now) {
    requestAnimationFrame(frame);
    if (document.hidden || now - last < 15) return;
    const dt = Math.min(0.1, (now - last) / 1000);
    last = now;
    step(dt);
  }

  // --- the floating menu ---------------------------------------------------------------------------
  function fold(f) {
    folded = f;
    if (f) picker.hidden = true;
    menu.classList.add("away");
    if (f) setTimeout(() => folded && (menu.hidden = true), 200);
    else {
      menu.hidden = false;
      menu.offsetHeight; // so that it slides from the badge
      menu.classList.remove("away");
    }
    badge.setAttribute("aria-expanded", String(!f));
    fit();
  }
  // The buttons stay on the screen: more columns when there is little height left under the badge.
  function fit() {
    const free = stage.clientHeight - over.offsetTop - 50 - 42;
    let cols = 1;
    while (cols < 4 && Math.ceil(4 / cols) * 52 > free) cols++;
    menu.style.setProperty("--cols", cols);
    menu.style.setProperty("--listH", Math.max(84, Math.min(free - 56, stage.clientHeight * 0.55)) + "px");
  }
  function refresh() {
    over.classList.toggle("running", state !== "idle");
    over.classList.toggle("paused", state === "paused");
    $("play").firstChild.src = art(state === "running" ? "pause" : "play");
    $("play").setAttribute("aria-label", state === "running" ? "Pause" : state === "paused" ? "Resume" : "Start");
    $("pill").textContent = "▸ " + (selected || "pick a macro");
    $("grid").hidden = !picker.hidden;
    $("select").textContent = selected ? "✓  Selected" : "Select this macro";
    $("selectHint").textContent = selected
      ? "This is the macro the floating ▶ starts. Its options save as you change them. ⇄ brings the game back."
      : "The floating buttons over the game then start, pause and stop it.";
    $("stats").replaceChildren(...(past.length ? past.slice(0, 5).map((p) => el("li", p)) : [el("li", "No runs yet. Start the macro with ▶ on the floating buttons.")]));
    drawPicker();
    drawOptions();
    fit();
  }
  function el(tag, text = "", cls = "") {
    const e = document.createElement(tag);
    e.textContent = text;
    if (cls) e.className = cls;
    return e;
  }
  function button(text, on, click) {
    const b = el("button", text, on ? "on" : "");
    b.type = "button";
    b.onclick = click;
    return b;
  }
  function drawPicker() {
    $("tabs").replaceChildren(...config.tabs.map((t) => button(t, t === tab, () => ((tab = t), refresh()))));
    const shown = tab === config.tabs[0] ? config.groups : config.groups.filter(([g]) => g.includes(tab));
    $("list").replaceChildren(
      ...shown.flatMap(([g, names]) => [
        ...(tab === config.tabs[0] ? [el("p", g)] : []),
        ...names.map((n) => {
          const b = button(`${n === selected ? "●" : "○"} ${n}${n === MACRO ? "" : "  ·  not in demo"}`, n === selected, () => pick());
          b.disabled = n !== MACRO;
          return b;
        }),
      ]),
    );
  }
  function pick() {
    selected = MACRO;
    picker.hidden = true;
    refresh();
  }
  function drawOptions() {
    $("options").replaceChildren(
      ...config.options.map((o) => {
        const row = el("div", "", "opt"), seg = el("div", "", "seg");
        seg.setAttribute("role", "group");
        seg.setAttribute("aria-label", o.name);
        for (const [v, text] of o.choices) {
          const b = button(text, false, () => {
            options[o.key] = v;
            seg.childNodes.forEach((x) => x.setAttribute("aria-pressed", String(x === b)));
          });
          b.setAttribute("aria-pressed", String(options[o.key] === v));
          seg.append(b);
        }
        row.append(el("b", o.name), seg, el("small", o.help));
        return row;
      }),
    );
  }
  function showApp(on) {
    app.hidden = !on;
    if (on) app.scrollTop = 0;
  }

  // --- the yellow hints (the demo's, not the app's) -------------------------------------------------
  function say(text) {
    note = text;
    noteUntil = world + 2.5;
  }
  function tip() {
    let text = "", at = null;
    if (!begun) text = "";
    else if (world < noteUntil) text = note;
    else if (!app.hidden) at = folded ? null : $("home");
    else if (!$("end").hidden) text = "";
    else if (state === "paused") [text, at] = folded ? ["Paused", null] : ["▶ carries on, ■ stops it", $("play")];
    else if (state === "running") {
      if (!folded) text = "Pause, stop or restart it";
      else if (world < tipUntil) text = "The menu folds away while it plays. Tap the round button to pause or stop.";
    } else if (folded) [text, at] = ["Tap the round button to open the menu", badge];
    else if (!picker.hidden) text = `Choose ${MACRO}`;
    else if (!selected) [text, at] = ["Tap “pick a macro”", $("pill")];
    else [text, at] = [past.length ? "▶ runs it again, ⇄ opens its options" : "Tap ▶ to start, or ⇄ for its options", $("play")];
    if ($("tip").textContent !== text) $("tip").textContent = text;
    for (const b of [badge, $("pill"), $("play"), $("home")]) b.classList.toggle("show", b === at);
  }

  // --- buttons ----------------------------------------------------------------------------------------
  $("pill").onclick = () => {
    if (state !== "idle") return say("Stop the macro before choosing another");
    picker.hidden = !picker.hidden;
    refresh();
  };
  $("play").onclick = () => (state === "idle" ? start() : pause());
  $("stop").onclick = () => (state === "idle" ? say("Nothing is running") : finish(true));
  $("restart").onclick = start;
  $("home").onclick = () => {
    picker.hidden = true;
    hideEnd();
    showApp(app.hidden);
    refresh();
  };
  $("select").onclick = () => state === "idle" && pick();
  $("endOk").onclick = hideEnd;
  $("endStats").onclick = () => (hideEnd(), showApp(true));

  const cl = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));

  // Drag the badge to move the menu; a tap without a drag folds or unfolds it.
  let drag = null, dragged = false;
  badge.onpointerdown = (e) => {
    drag = { x: e.clientX, y: e.clientY, right: stage.clientWidth - over.offsetLeft - over.offsetWidth, top: over.offsetTop };
    dragged = false;
    badge.setPointerCapture(e.pointerId);
  };
  badge.onpointermove = (e) => {
    if (!drag) return;
    let dx = e.clientX - drag.x, dy = e.clientY - drag.y;
    if (turned) [dx, dy] = [dy, -dx];
    if (Math.hypot(dx, dy) > 6) dragged = true;
    if (dragged) place(drag.right - dx, drag.top + dy);
  };
  badge.onpointerup = badge.onpointercancel = () => {
    drag = null;
    if (dragged) place(null, over.offsetTop, true);
  };
  badge.onclick = () => (dragged ? (dragged = false) : fold(!folded));
  function place(right, top, settle) {
    if (right !== null) over.style.right = cl(right, 0, stage.clientWidth - 50) + "px";
    // room for the name and one row of buttons stays under the badge
    over.style.top = cl(top, 0, stage.clientHeight - (settle && !folded ? 50 + 42 + 56 : 50)) + "px";
    fit();
    $("tip").style.top = over.offsetTop + 6 + "px";
    const fromRight = stage.clientWidth - over.offsetLeft - over.offsetWidth;
    $("tip").style.right = Math.min(fromRight + 62, stage.clientWidth - 260) + "px";
  }

  // --- full screen, sideways on a phone held upright --------------------------------------------------
  const small = () => $("slot").clientWidth < 640 || matchMedia("(pointer: coarse)").matches;
  function layout() {
    const full = document.body.classList.contains("demo-full");
    root.classList.toggle("full", full);
    const w = innerWidth, h = innerHeight;
    turned = full && h > w;
    const long = turned ? h : w, short = turned ? w : h;
    const ratio = config.screen.width / config.screen.height;
    const sw = Math.min(long, short * ratio);
    stage.style.setProperty("--w", sw + "px");
    stage.style.setProperty("--h", sw / ratio + "px");
    stage.style.setProperty("--turn", turned ? "90deg" : "0deg");
    $("full").innerHTML = full ? ICON.close : ICON.grow;
    $("full").setAttribute("aria-label", full ? "Leave full screen" : "Full screen");
    if (begun) $("gate").hidden = full || !small();
    $("gateNote").textContent = small() ? "Fills the screen. Turn your phone sideways. Has sound." : "Has sound.";
    fit();
  }
  async function goFull(on) {
    document.body.classList.toggle("demo-full", on);
    layout();
    // the page fills its window either way; the browser's own full screen is a bonus where it is allowed
    try {
      if (on) {
        await $("phone").requestFullscreen({ navigationUI: "hide" });
        await screen.orientation.lock("landscape");
      } else if (document.fullscreenElement) await document.exitFullscreen();
    } catch (e) {
      console.info("no browser full screen here:", e.message);
    }
    layout();
  }
  document.addEventListener("fullscreenchange", () => {
    if (!document.fullscreenElement) document.body.classList.remove("demo-full");
    layout();
  });
  addEventListener("keydown", (e) => e.key === "Escape" && document.body.classList.contains("demo-full") && goFull(false));
  addEventListener("resize", layout);
  $("begin").onclick = () => {
    begun = true;
    $("gate").hidden = true;
    $("pageCtl").hidden = false;
    Sound.start();
    if (small()) goFull(true);
  };
  $("full").onclick = () => {
    const leave = document.body.classList.contains("demo-full");
    if (leave && state === "running" && small()) pause();
    goFull(!leave);
  };
  function mute(on) {
    Sound.set(!on);
    $("mute").innerHTML = on ? ICON.quiet : ICON.loud;
    $("mute").setAttribute("aria-pressed", String(on));
    $("mute").setAttribute("aria-label", on ? "Sound is off" : "Sound is on");
  }
  $("mute").onclick = () => mute(Sound.on);


  mute(false);
  refresh();
  layout();
  Promise.all([...root.querySelectorAll("img")].map((i) => i.decode().catch(() => {}))).then(layout);
  if (!config.manual) requestAnimationFrame(frame);
  return { step };
}

const SHELL = `
<div class="slot" data-id="slot">
  <div class="phone" data-id="phone">
    <div class="stage" data-id="stage">
      <canvas data-id="canvas" role="img"></canvas>

      <section class="app" data-id="app" aria-label="The app's options" hidden>
        <div class="col">
          <p class="muted" data-id="lead"></p>
          <h2 data-id="title"></h2>
          <p data-id="about"></p>
          <button class="bezel" data-id="select" type="button">Select this macro</button>
          <p class="muted small" data-id="selectHint"></p>
          <h3>Statistics</h3>
          <ul data-id="stats"></ul>
        </div>
        <div class="col card" data-id="options"></div>
      </section>

      <div class="log" data-id="log" hidden></div>

      <section class="end" data-id="end" role="dialog" aria-label="How the run went" hidden>
        <p class="brand" data-id="endApp"></p>
        <h2 data-id="endTitle"></h2>
        <div class="lines" data-id="endLines"></div>
        <div class="row"><button type="button" data-id="endStats">Statistics</button><button type="button" class="bezel" data-id="endOk">OK</button></div>
      </section>

      <div class="tip" data-id="tip" role="status"></div>

      <div class="over" data-id="over">
        <button class="badge" data-id="badge" type="button" aria-label="Floating controls" aria-expanded="false"><i class="ring"></i><img data-art="bubble" alt="" draggable="false"></button>
        <div class="menu" data-id="menu" hidden>
          <button class="pill" data-id="pill" type="button"></button>
          <div class="picker" data-id="picker" hidden><div class="tabs" data-id="tabs"></div><div class="list" data-id="list"></div></div>
          <div class="grid" data-id="grid">
            <button type="button" data-id="play" aria-label="Start"><img data-art="play" alt="" draggable="false"></button>
            <button type="button" data-id="stop" aria-label="Stop"><img data-art="stop" alt="" draggable="false"></button>
            <button type="button" data-id="restart" aria-label="Restart"><img data-art="restart" alt="" draggable="false"></button>
            <button type="button" data-id="home" aria-label="Switch between the app and the game"><img data-art="home" alt="" draggable="false"></button>
          </div>
        </div>
      </div>

      <div class="page-ctl" data-id="pageCtl" hidden>
        <button type="button" data-id="mute" aria-pressed="false" aria-label="Sound"></button>
        <button type="button" data-id="full" aria-label="Full screen"></button>
      </div>

      <div class="gate" data-id="gate"><button class="bezel" data-id="begin" type="button">Try the demo</button><p data-id="gateNote"></p></div>
    </div>
  </div>
</div>
`;
