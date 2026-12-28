// What the demos of this folder share, under one name so that no scene's own names clash with it:
// the app's pages on a phone held upright, a few controls, the starter game's die and the pointer of a hand.
const M = {
  BG: "#0A0E18",
  CARD: "#121A2B",
  ALT: "#1A2440",
  LINE: "#28344F",
  TEXT: "#EEF0F4",
  MUTED: "#97A3BC",
  ACCENT: "#B4C8F0",
  GOOD: "#6FCF97",
  BAD: "#EB5757",
  AMBER: "#E6B85C",

  /** A plain dark backdrop. */
  back() {
    c.fillStyle = "#05070d";
    c.fillRect(0, 0, W, H);
  },
  /** A card of the app, or any rounded panel. */
  card(x, y, w, h, fill = M.CARD, stroke) {
    box(x, y, w, h, 16, fill, stroke, 2);
  },
  /** Text broken into lines of at most [max] px; returns the next line's y. */
  wrap(s, x, y, size, max, color = M.MUTED) {
    c.font = `${size}px ${SANS}`;
    let line = "";
    for (const w of s.split(" ")) {
      if (c.measureText(line + w).width > max && line) {
        txt(line, x, y, size, color);
        y += size * 1.35;
        line = "";
      }
      line += w + " ";
    }
    txt(line, x, y, size, color);
    return y + size * 1.35;
  },
  toggle(x, y, on) {
    box(x, y - 11, 42, 22, 11, on ? "#3a5590" : M.LINE);
    disc(x + (on ? 31 : 11), y, 10, on ? M.ACCENT : M.MUTED);
  },
  button(x, y, w, h, label, primary = false) {
    if (primary) {
      box(x, y, w, h, h / 2, "#c9d4ea");
      box(x + 3, y + 3, w - 6, h - 6, h / 2, "#182656");
      box(x + 5, y + 5, w - 10, h - 10, h / 2, "#F7F6F2");
    } else box(x, y, w, h, h / 2, M.ALT);
    txt(label, x + w / 2, y + h / 2 + 6, 16, primary ? "#0A1230" : M.TEXT, "center", true);
  },
  field(x, y, w, value) {
    box(x, y, w, 36, 10, M.ALT, M.LINE);
    txt(value, x + w / 2, y + 24, 17, M.TEXT, "center");
  },
  /** A phone held upright at [x], [w] wide; [f] draws its page. */
  phone(x, w, f) {
    box(x - 12, 74, w + 24, H, 34, "#1c2233", "#3b4666", 3);
    c.save();
    c.beginPath();
    c.roundRect(x, 86, w, H - 86, 22);
    c.clip();
    c.fillStyle = M.BG;
    c.fillRect(x, 86, w, H - 86);
    f();
    c.restore();
  },
  /** A window with a title bar (a file, a computer's page). */
  pane(x, y, w, h, title) {
    box(x, y, w, h, 14, "#0D1426", "#3b4666", 2);
    for (let i = 0; i < 3; i++) disc(x + 22 + i * 18, y + 22, 5, ["#EB5757", "#E6B85C", "#6FCF97"][i]);
    txt(title, x + 82, y + 28, 16, M.MUTED);
  },
  /** The log, newest at the bottom: [rows] are [time the row appears, text, colour]. */
  log(t, x, y, rows, size = 15, gap = 26) {
    const shown = rows.filter((r) => t >= r[0]);
    shown.slice(-8).forEach(([at, s, color], i) => {
      c.save();
      c.globalAlpha = seg(t, at, at + 0.2);
      c.font = `${size}px 'DejaVu Sans Mono', monospace`;
      c.textAlign = "left";
      c.fillStyle = color || M.TEXT;
      c.fillText(s, x, y + i * gap);
      c.restore();
    });
  },
  /** The starter game's die, [spin] 0..1 while it rolls. */
  die(x, y, value, spin = 0, s = 1) {
    c.save();
    c.translate(x, y);
    c.rotate(spin * Math.PI * 2);
    c.scale(s, s);
    box(-42, -42, 84, 84, 16, "#fbf6e9", "#20172f", 4);
    const at = {
      1: [[0, 0]],
      2: [[-1, -1], [1, 1]],
      3: [[-1, -1], [0, 0], [1, 1]],
      4: [[-1, -1], [1, -1], [-1, 1], [1, 1]],
      5: [[-1, -1], [1, -1], [0, 0], [-1, 1], [1, 1]],
      6: [[-1, -1], [1, -1], [-1, 0], [1, 0], [-1, 1], [1, 1]],
    }[value];
    for (const [dx, dy] of at) disc(dx * 22, dy * 22, 8, "#20172f");
    c.restore();
  },
  /** A chest of the starter game, its foot at (x, y). */
  chest(x, y, open = false) {
    box(x - 34, y - 40, 68, 40, 6, "#8a5a2e", "#20172f", 3);
    box(x - 34, y - (open ? 72 : 56), 68, open ? 18 : 20, 8, "#a9713b", "#20172f", 3);
    box(x - 7, y - 42, 14, 16, 3, "#ffd65c", "#20172f", 2);
    if (open) disc(x, y - 46, 10, "rgba(255,230,140,.9)");
  },
  /** A hand's finger at (x, y): what the user does by hand. */
  finger(x, y, down = 0) {
    c.save();
    c.translate(x, y + (1 - down) * 8);
    c.rotate(-0.45);
    box(-13, -2, 26, 74, 13, "#f5c9a0", "#20172f", 3);
    box(-22, 48, 52, 52, 20, "#f5c9a0", "#20172f", 3);
    c.restore();
  },
  /** A position that goes through [keys] = [time, x, y], easing between them. */
  path(t, keys) {
    let i = 0;
    while (i < keys.length - 2 && t > keys[i + 1][0]) i++;
    const [a, ax, ay] = keys[i],
      [b, bx, by] = keys[i + 1],
      k = ez(seg(t, a, b));
    return [ax + (bx - ax) * k, ay + (by - ay) * k];
  },
};
