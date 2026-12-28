// Films the clickable page itself (docs/try): a visitor's taps, frame by frame, and the sounds the page reported.
// `node docs/media/clickable-menu/record.js` writes docs/media/clickable-menu.webp, .mp4 and -1..-4.jpg.
// Needs Playwright, ffmpeg, and Python with numpy and scipy.
const { chromium } = require("playwright");
const { execFileSync } = require("child_process");
const fs = require("fs");
const os = require("os");
const path = require("path");

const root = path.resolve(__dirname, "../..");
const out = __dirname;
const FPS = 24;
const SECONDS = 19;
// [second, what to tap]; "8" is the option's button of that name
const TAPS = [[0.9, "badge"], [2.2, "pill"], [3.4, "list"], [4.6, "home"], [6.6, "8"], [8.2, "home"], [9.6, "play"]];
const STILLS = [3.0, 6.0, 12.4, 17.5];

(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "demo-"));
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1280, height: 576 } });
  await page.goto("file://" + path.join(root, "try/index.html") + "?film&seed=443");
  await page.addStyleTag({
    content: `main { max-width: none; padding: 0 } main > :not(#demo) { display: none } .stage { border-radius: 0 !important }
      .page-ctl { display: none !important }
      #touch { position: fixed; width: 54px; height: 54px; margin: -27px; border-radius: 50%; border: 5px solid #ffd65c;
        background: #fff0b4aa; pointer-events: none; z-index: 20; }`,
  });
  await page.evaluate(() => document.querySelector("[data-id=begin]").click());
  await page.evaluate(() => document.body.insertAdjacentHTML("beforeend", '<div id="touch" hidden></div>'));
  const where = (what) =>
    what === "8" ? page.getByRole("button", { name: "8", exact: true }) : page.locator(what === "list" ? "[data-id=list] button" : `[data-id=${what}]`);

  let tap = null, still = 0;
  for (let i = 0; i < SECONDS * FPS; i++) {
    const t = i / FPS;
    if (TAPS.length && t >= TAPS[0][0]) {
      const target = where(TAPS.shift()[1]);
      const b = await target.boundingBox();
      tap = { at: t, x: b.x + b.width / 2, y: b.y + b.height / 2 };
      await target.click({ force: true });
      await page.evaluate(() => window.filming.tap());
    }
    await page.evaluate(({ tap, t, dt }) => {
      window.filming.step(dt);
      const el = document.getElementById("touch");
      el.hidden = !tap || t - tap.at > 0.4;
      if (tap) Object.assign(el.style, { left: tap.x + "px", top: tap.y + "px", opacity: 1 - (t - tap.at) / 0.4 });
    }, { tap, t, dt: 1 / FPS });
    const file = path.join(tmp, String(i).padStart(4, "0") + ".jpg");
    await page.screenshot({ path: file, type: "jpeg", quality: 93 });
    if (t >= STILLS[still]) fs.copyFileSync(file, path.join(tmp, `still${++still}.jpg`));
  }
  const heard = [...(await page.evaluate(() => window.filming.heard)), [SECONDS, "end"]];
  await browser.close();

  const ff = (...a) => execFileSync("ffmpeg", ["-v", "error", "-y", ...a], { stdio: "inherit" });
  const frames = ["-framerate", String(FPS), "-i", path.join(tmp, "%04d.jpg")];
  const json = path.join(tmp, "heard.json"), wav = path.join(tmp, "sound.wav");
  fs.writeFileSync(json, JSON.stringify(heard));
  execFileSync("python3", [path.join(root, "try/sounds.py"), "mix", json, wav], {
    stdio: "inherit",
    env: { ...process.env, PYTHONDONTWRITEBYTECODE: "1" },
  });
  ff(...frames, "-vf", "fps=12,scale=800:-1:flags=lanczos", "-c:v", "libwebp_anim", "-q:v", "60",
    "-compression_level", "5", "-loop", "0", out + ".webp");
  ff(...frames, "-i", wav, "-vf", "scale=960:-2", "-c:v", "libx264", "-crf", "26", "-preset", "slow",
    "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", "-shortest", out + ".mp4");
  STILLS.forEach((_, i) =>
    ff("-i", path.join(tmp, `still${i + 1}.jpg`), "-vf", "scale=640:-1:flags=lanczos", "-q:v", "4", `${out}-${i + 1}.jpg`));
  fs.rmSync(tmp, { recursive: true });
})();
