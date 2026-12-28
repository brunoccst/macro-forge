// Films a demo: node tools/demo/film.js docs/media/<name> [--art <folder with the overlay_* drawables>]
// The demo folder holds scene.js (window.DEMO and frame(t)) and sound.py (its music, using demo_sound.py here).
// A file ../shared/art.js, when there is one, is loaded before the scene: what a repository's demos share.
// Writes next to the folder: <name>.webp (no sound), <name>.mp4 (with sound) and <name>-1.jpg, -2.jpg, ...
// Needs Playwright, ffmpeg, and Python with numpy and scipy.
const { chromium } = require("playwright");
const { execFileSync } = require("child_process");
const fs = require("fs");
const os = require("os");
const path = require("path");

const args = process.argv.slice(2);
const at = args.indexOf("--art");
const art = at < 0 ? path.join(__dirname, "../../android/core/src/main/res/drawable-nodpi") : args.splice(at, 2)[1];
const demo = path.resolve(args[0] || "");
const out = path.join(path.dirname(demo), path.basename(demo));
const FPS = 24;

// the app's overlay buttons, from the drawables the app itself uses: pictures, or Android vector XML
function overlayArt(dir) {
  const icons = {};
  for (const file of fs.readdirSync(dir)) {
    const m = /^overlay_(\w+)\.(xml|webp|png)$/.exec(file);
    if (!m) continue;
    const data = fs.readFileSync(path.join(dir, file));
    if (m[2] !== "xml") {
      icons[m[1]] = { url: `data:image/${m[2]};base64,${data.toString("base64")}` };
      continue;
    }
    const xml = data.toString();
    const attr = (s, name) => (new RegExp(`android:${name}="([^"]*)"`).exec(s) || [])[1];
    icons[m[1]] = {
      size: Number(attr(xml, "viewportWidth")),
      paths: [...xml.matchAll(/<path\b[^>]*>/g)].map(([p]) => ({ d: attr(p, "pathData"), fill: attr(p, "fillColor") })),
    };
  }
  return icons;
}

(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "demo-"));
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.setContent('<!doctype html><meta charset="utf-8"><canvas id="c"></canvas>');
  await page.evaluate((icons) => (window.ART = icons), overlayArt(art));
  await page.addScriptTag({ path: path.join(__dirname, "kit.js") });
  const shared = path.join(demo, "..", "shared", "art.js");
  if (fs.existsSync(shared)) await page.addScriptTag({ path: shared });
  await page.addScriptTag({ path: path.join(demo, "scene.js") });
  await page.evaluate(() => loadArt());
  const { seconds, stills } = await page.evaluate(() => window.DEMO);
  const shoot = async (t, file) => {
    const url = await page.evaluate((t) => film(t), t);
    fs.writeFileSync(file, Buffer.from(url.split(",")[1], "base64"));
  };
  const count = Math.round(seconds * FPS);
  for (let i = 0; i < count; i++) await shoot(i / FPS, path.join(tmp, String(i).padStart(4, "0") + ".jpg"));
  for (const [i, t] of stills.entries()) await shoot(t, path.join(tmp, `still${i + 1}.jpg`));
  await browser.close();

  const ff = (...a) => execFileSync("ffmpeg", ["-v", "error", "-y", ...a], { stdio: "inherit" });
  const frames = ["-framerate", String(FPS), "-i", path.join(tmp, "%04d.jpg")];
  const wav = path.join(tmp, "sound.wav");
  execFileSync("python3", [path.join(demo, "sound.py"), wav], {
    stdio: "inherit",
    env: { ...process.env, PYTHONPATH: __dirname, PYTHONDONTWRITEBYTECODE: "1" },
  });
  ff(...frames, "-vf", "fps=12,scale=800:-1:flags=lanczos", "-c:v", "libwebp_anim", "-q:v", "60",
    "-compression_level", "5", "-loop", "0", out + ".webp");
  ff(...frames, "-i", wav, "-vf", "scale=960:-2", "-c:v", "libx264", "-crf", "26", "-preset", "slow",
    "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", "-shortest", out + ".mp4");
  stills.forEach((_, i) =>
    ff("-i", path.join(tmp, `still${i + 1}.jpg`), "-vf", "scale=640:-1:flags=lanczos", "-q:v", "4", `${out}-${i + 1}.jpg`));
  fs.rmSync(tmp, { recursive: true });
})();
