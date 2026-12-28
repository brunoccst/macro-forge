// A page's clips and music loops, read from a folder of MP3 files (sounds.py makes them). Nothing plays before a
// click. A loop's file holds PAD seconds more at both ends (demo_sound.py), so it repeats without a seam.
// DemoSound({dir, clips: ["tap", ...], loops: {name: seconds}})
function DemoSound({ dir, clips, loops = {} }) {
  const PAD = 0.3;
  const Sound = {
    on: true,
    clips: {},
    music: null,
    wanted: null,
    async start() {
      if (this.ctx) return this.ctx.resume();
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return;
      this.ctx = new Ctx();
      this.out = this.ctx.createGain();
      this.out.gain.value = this.on ? 1 : 0;
      this.out.connect(this.ctx.destination);
      this.ctx.resume();
      await Promise.all(
        [...clips, ...Object.keys(loops)].map(async (n) => {
          try {
            const file = await (await fetch(`${dir}${n}.mp3`)).arrayBuffer();
            this.clips[n] = await new Promise((ok, no) => this.ctx.decodeAudioData(file, ok, no));
          } catch (e) {
            console.warn("no sound", n, e); // the demo plays on without it
          }
        }),
      );
      const want = this.wanted;
      this.wanted = null;
      this.tune(want);
    },
    set(on) {
      this.on = on;
      if (this.ctx) this.out.gain.setTargetAtTime(on ? 1 : 0, this.ctx.currentTime, 0.05);
    },
    play(n) {
      if (!this.clips[n] || !this.on || document.hidden) return;
      const s = this.ctx.createBufferSource();
      s.buffer = this.clips[n];
      s.connect(this.out);
      s.start();
    },
    // Which loop plays (a name of `loops`, or null); one fades into the other.
    tune(n) {
      if (n === this.wanted) return;
      this.wanted = n;
      if (!this.ctx) return;
      const now = this.ctx.currentTime;
      if (this.music) {
        this.music.gain.gain.setTargetAtTime(0, now, 0.12);
        this.music.src.stop(now + 0.8);
        this.music = null;
      }
      if (!this.clips[n]) return;
      const src = this.ctx.createBufferSource(), gain = this.ctx.createGain();
      src.buffer = this.clips[n];
      src.loop = true;
      src.loopStart = PAD;
      src.loopEnd = PAD + loops[n];
      gain.gain.setValueAtTime(0, now);
      gain.gain.setTargetAtTime(1, now, 0.12);
      src.connect(gain).connect(this.out);
      src.start(now, PAD);
      this.music = { src, gain };
    },
  };
  document.addEventListener("visibilitychange", () => {
    if (Sound.ctx) document.hidden ? Sound.ctx.suspend() : Sound.ctx.resume();
  });
  return Sound;
}
