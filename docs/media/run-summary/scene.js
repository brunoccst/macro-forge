// The end-of-run message, its Statistics button, and the macro's page of Statistics.
window.DEMO = { seconds: 16, stills: [3, 6.5, 9.5, 13.6] };

function column(x, base, h, color) {
  box(x, base - h, 20, h, 4, color);
}
function statistics(t) {
  M.back();
  M.phone(390, 500, () => {
    const up = ez(seg(t, 8.6, 10.2)) * 260;
    c.save();
    c.translate(0, -up);
    txt("‹  All macros", 414, 122, 16, M.ACCENT, "left", true);
    M.card(406, 140, 468, 226);
    txt("roll-until-six", 428, 176, 21, M.TEXT, "left", true);
    txt("Basic", 428, 198, 14, M.MUTED);
    [["Runs", "24"], ["Time spent", "3m 02s"], ["Average run", "7s"], ["Longest run", "14s"], ["Ended by itself", "92%"], ["Started by Claude", "3"]]
      .forEach(([k, v], i) => {
        const x = 428 + (i % 3) * 148,
          y = 216 + Math.floor(i / 3) * 68;
        box(x, y, 136, 58, 10, M.ALT);
        txt(v, x + 12, y + 28, 22, M.TEXT, "left", true);
        txt(k, x + 12, y + 48, 13, M.MUTED);
      });
    txt("RUNS PER DAY · LAST 30 DAYS", 414, 394, 13, M.MUTED, "left", true);
    M.card(406, 406, 468, 130);
    const r = rng(7),
      grow = ez(seg(t, 6, 7.2));
    for (let i = 0; i < 16; i++) column(426 + i * 28, 520, (18 + r() * 80) * grow, "#6f8fd6");
    txt("HOW THE RUNS ENDED", 414, 566, 13, M.MUTED, "left", true);
    M.card(406, 578, 468, 190);
    const g2 = ez(seg(t, 9.8, 11));
    [["Ended by itself", 22, "22 · 92%", M.GOOD], ["Stopped by you", 1, "1 · 4%", M.ACCENT], ["Got stuck", 1, "1 · 4%", M.BAD]].forEach(([k, n, v, col], i) => {
      const y = 612 + i * 52;
      txt(k, 428, y, 15, M.TEXT);
      txt(v, 852, y, 15, M.MUTED, "right");
      box(428, y + 10, 424, 12, 6, M.ALT);
      box(428, y + 10, Math.max(12, (424 * n) / 22) * g2, 12, 6, col);
    });
    c.restore();
  });
}

window.frame = (t) => {
  if (t >= 5.6) {
    statistics(t);
    return caption(t < 9 ? "Statistics keeps every run of each macro" : "How long they take, and how they ended");
  }
  c.drawImage(meadow, 0, 0);
  hero(470, 495, 0, 0, 1.15);
  const running = t < 2;
  M.die(640, 300, t < 0.7 ? 2 : t < 1.4 ? 4 : 6, t < 2 ? (t * 1.4) % 1 : 0);
  controls(t, { state: running ? "running" : null, open: running ? 0 : ez(seg(t, 2, 2.3)), macro: "roll-until-six" });
  if (running) logLine("roll a die");
  outcome(seg(t, 2.2, 2.6), "Quest Macros", "Roll until six finished (3s)", ["Result: a six after 4 rolls", "Time went to: roll a die 3s (96%)"]);
  // the card's Statistics button
  tap(695, 362, seg(t, 4.8, 5.3));
  caption(t < 2.2 ? "A macro is running" : "When it ends, one card says how it went", 1, 540);
};
