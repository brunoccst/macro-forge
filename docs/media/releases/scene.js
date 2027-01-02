// A release is published, the releases page is cleaned up to two entries, and the download link gets the new app.
window.DEMO = { seconds: 16, stills: [1.5, 6.2, 8.4, 14.6] };

const ENTRIES = [
  // name, what it holds, when it leaves (0: it stays)
  ["v1.1.0", "official · app + macros", 0],
  ["Dev build: main", "app + logic + macros", 0],
  ["v1.0.0", "older official release", 7.2],
  ["Dev build: closed-branch", "its pull request is closed", 5.6],
  ["Dev build: old-idea", "no pull request", 6.1],
  ["Macros: closed-branch", "its pull request is closed", 6.6],
];
function row(t, [name, what, gone], i, y) {
  const k = gone ? 1 - ez(seg(t, gone, gone + 0.6)) : 1;
  if (k <= 0) return 0;
  const isNew = name === "v1.1.0",
    show = isNew ? ez(seg(t, 2.6, 3.2)) : 1;
  if (show <= 0) return 0;
  c.save();
  c.globalAlpha = k * show;
  box(76, y, 520, 46, 10, isNew ? "rgba(111,207,151,.18)" : "#1A2440");
  txt(name, 92, y + 29, 18, isNew ? "#6FCF97" : "#EEF0F4", "left", true);
  txt(what, 580, y + 29, 15, gone && t > gone - 0.6 ? "#EB5757" : "#B4C8F0", "right");
  if (isNew) {
    box(190, y + 12, 66, 22, 11, "#6FCF97");
    txt("Latest", 223, y + 28, 13, "#0A1230", "center", true);
  }
  c.restore();
  return 54 * k * show;
}
window.frame = (t) => {
  M.back();
  M.pane(50, 92, 572, 420, "Releases");
  let y = 150;
  ENTRIES.forEach((e, i) => (y += row(t, e, i, y)));
  M.pane(700, 92, 530, 420, "README.md");
  txt("Pocket Quest", 724, 178, 28, "#EEF0F4", "left", true);
  M.button(724, 206, 360, 54, "⬇  Download the Android app", true);
  tap(900, 233, seg(t, 9, 9.6));
  const got = ez(seg(t, 9.6, 10.2));
  if (got > 0) {
    c.save();
    c.globalAlpha = got;
    box(724, 300, 482, 132, 14, "#0D1426", "#6FCF97", 2);
    txt("quest-macros.apk", 748, 340, 20, "#EEF0F4", "left", true);
    txt("from v1.1.0, the latest official release", 748, 374, 17, "#6FCF97");
    txt("its macros come from the same release", 748, 406, 17, "#B4C8F0");
    c.restore();
  }
  caption(
    t < 2.6 ? "The releases page before" : t < 5.4 ? "A new official release carries its app and its macros"
      : t < 9 ? "The cleanup leaves the latest release and the dev build" : "The download button always gets the latest"
  );
};
