// Checks the helper that uses the screen, mouse and keyboard (hold/src/bin/hands.rs, docs/spec/pc_use.md PCU-I8–I10) against a real
// Notepad with a made-up file: what is typed, clicked and dragged is read back from the file, and a hand on the mouse stops it.
//   node scripts/hands/check.mjs <quring-hands.exe> [--lock]
// `--lock` locks the PC at the end, which nothing here can undo, to see that a locked one is neither looked at nor used.
// It takes the mouse and the keyboard of the PC it runs on for about a minute, so run it where nobody works. Elsewhere than on Windows:
// HANDS_VIA is the program that runs Windows programs, HANDS_MOVE a command that moves the mouse as a person would (`{x}` `{y}`).
import { spawn, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, realpathSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { inflateSync } from "node:zlib";

const exe = process.argv[2];
if (!exe) throw new Error("usage: check.mjs <quring-hands.exe>");
const via = process.env.HANDS_VIA;
const start = (program, args, stdio) => (via ? spawn(via, [program, ...args], { stdio }) : spawn(program, args, { stdio }));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** One run of the helper: its answer, its picture's size in bytes, and how long it took. */
function hands(request, { stopAfter, during, closed = () => false } = {}) {
  return new Promise((resolve, reject) => {
    const child = start(exe, [], ["pipe", "pipe", "ignore"]);
    let all = Buffer.alloc(0);
    const asked = [];
    const at = Date.now();
    child.on("error", reject);
    child.stdout.on("data", (b) => {
      all = Buffer.concat([all, b]);
      // What it asks before its answer: which paths are in a closed place.
      for (let end; all.subarray(0, 7).toString() === '{"ask":' && (end = all.indexOf(10)) >= 0; all = all.subarray(end + 1)) {
        const { ask, no } = JSON.parse(all.subarray(0, end));
        asked.push(...ask);
        child.stdin.write(`${JSON.stringify({ no, closed: ask.map(closed) })}\n`);
      }
    });
    child.stdin.on("error", () => undefined);
    child.stdin.write(`${JSON.stringify({ most: 1568, ...request })}\n`);
    if (stopAfter) setTimeout(() => child.stdin.end(), stopAfter);
    during?.();
    child.on("close", () => {
      const end = all.indexOf(10);
      if (end < 0) return reject(new Error("the helper did not answer"));
      resolve({ ...JSON.parse(all.subarray(0, end)), png: all.subarray(end + 1), ms: Date.now() - at, asked });
    });
  });
}

function moveAsAPerson(x, y) {
  if (process.env.HANDS_MOVE) return void spawnSync(process.env.HANDS_MOVE.replace("{x}", x).replace("{y}", y), { shell: true });
  const code = `Add-Type -Name M -Namespace W -MemberDefinition '[DllImport("user32.dll")] public static extern void mouse_event(uint f,int x,int y,uint d,System.UIntPtr e);'; [W.M]::mouse_event(1,40,30,0,[System.UIntPtr]::Zero)`;
  spawnSync("powershell", ["-NoProfile", "-Command", code]);
}

/** A window like the app's bar: before all others in the lower right corner, and in no picture. */
async function standBar() {
  const code = `Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type -Name D -Namespace W -MemberDefinition '[DllImport("user32.dll")] public static extern bool SetWindowDisplayAffinity(System.IntPtr w, uint how);'
$f = New-Object Windows.Forms.Form -Property @{ FormBorderStyle = 'None'; StartPosition = 'Manual'; ShowInTaskbar = $false; TopMost = $true }
$a = [Windows.Forms.Screen]::PrimaryScreen.WorkingArea
$f.SetBounds($a.Right - 396, $a.Bottom - 100, 380, 84)
$f.Add_Shown({ [Console]::WriteLine("up " + [W.D]::SetWindowDisplayAffinity($f.Handle, 0x11)) })
[Windows.Forms.Application]::Run($f)`;
  const child = spawn("powershell", ["-NoProfile", "-EncodedCommand", Buffer.from(code, "utf16le").toString("base64")], { stdio: ["ignore", "pipe", "ignore"] });
  const said = await Promise.race([new Promise((r) => child.stdout.once("data", (b) => r(String(b).trim()))), new Promise((r) => child.once("close", () => r("ended"))), sleep(20_000).then(() => "late")]);
  return { child, up: said === "up True", said };
}

/** The colours of a picture of the helper's: every row holds each byte as its difference from the pixel to the left. */
function colours(png) {
  const [wide, high] = [png.readUInt32BE(16), png.readUInt32BE(20)];
  const rows = inflateSync(png.subarray(41, 41 + png.readUInt32BE(33)));
  const line = wide * 3 + 1;
  for (let y = 0; y < high; y++) for (let i = y * line + 4; i < (y + 1) * line; i++) rows[i] = (rows[i] + rows[i - 3]) & 255;
  return { wide, high, at: (x, y) => rows.subarray(y * line + 1 + x * 3, y * line + 4 + x * 3) };
}

/** How many pixels right around a point are others than before. */
function changed(before, after, { x, y }) {
  const [a, b] = [colours(before), colours(after)];
  if (a.wide !== b.wide || a.high !== b.high) return -1;
  let n = 0;
  for (let v = Math.max(0, y - 150); v < Math.min(a.high, y + 150); v++) for (let h = Math.max(0, x - 200); h < Math.min(a.wide, x + 200); h++) if (!a.at(h, v).equals(b.at(h, v))) n++;
  return n;
}

/** Windows that show a made-up closed folder (PCU-I13): which of them are known for it, and that those are left alone. */
async function places() {
  const home = mkdtempSync(join(tmpdir(), "places-"));
  const win = (p) => (via ? `Z:${p.replaceAll("/", "\\")}` : p);
  const shut = join(home, "closed one");
  const open = join(home, "open one");
  for (const d of [shut, open]) mkdirSync(d);
  for (const [d, f] of [[shut, "inside.txt"], [open, "outside.txt"]]) writeFileSync(join(d, f), "\uFEFFmade up\r\n");
  // The app's own judge is tested where it is; here a path in the made-up folder is closed. As there, real places are compared: the
  // folder for temporary files may be named by its short name (RUNNER~1), and a window tells the long one.
  const real = (p) => {
    try {
      return realpathSync.native(p).toLowerCase();
    } catch {
      return p.toLowerCase();
    }
  };
  const head = real(win(shut));
  const closed = (p) => real(p) === head || real(p).startsWith(`${head}\\`);
  const ask = (request, more) => hands({ places: true, ...request }, { closed, ...more });
  const running = [];
  const run = (program, args) => running.push(start(program, args, "ignore"));
  const find = async (title, not = "") => {
    for (let i = 0; i < 24; i++) {
      const w = (await hands({ look: {} })).windows?.find((v) => title.test(v.title) && v.window !== not);
      if (w) return w.window;
      await sleep(500);
    }
    throw new Error(`no window ${title}`);
  };
  /** Neither pictured nor pressed, by itself or on the whole screen, and not named. */
  const left = async (what, window) => {
    const free = await hands({ look: { window } });
    const one = await ask({ look: { window } });
    const whole = await ask({ look: {} });
    const pressed = await ask({ area: free.area, window, steps: [{ do: "click", x: 40, y: 40 }] });
    const all = { one: one.unseen, whole: whole.unseen, pressed: pressed.why, done: pressed.done, named: one.windows?.some((w) => w.window === window), asked: one.asked };
    // Wine tells neither the command line of a program nor the folder of an explorer window.
    if (via) return console.log(`told  ${what}: not to be seen here`);
    is(what, one.unseen === "closed_place" && one.png.length === 0 && whole.unseen === "closed_place" && whole.png.length === 0 && pressed.why === "closed_place" && pressed.done === 0 && !all.named, all);
  };
  const end = async () => {
    for (const c of running.splice(0)) {
      if (!via) spawnSync("taskkill", ["/pid", String(c.pid), "/t", "/f"], { stdio: "ignore" });
      c.kill();
    }
    if (via) spawnSync(via, ["taskkill", "/f", "/im", "notepad.exe"], { stdio: "ignore" });
    await sleep(700);
  };
  try {
    run("notepad", [win(join(open, "outside.txt"))]);
    const free = await find(/outside/);
    const seen = await ask({ look: { window: free } });
    is("a window with an open file is looked at", seen.png.length > 0 && !seen.unseen, { ...seen, png: seen.png.length });
    const middle = { x: Math.round(seen.area.size[0] / 2), y: Math.round(seen.area.size[1] / 2) };
    is("and is typed into", (await ask({ area: seen.area, window: free, steps: [{ do: "click", ...middle }, { do: "type", text: "made up" }] })).done === 2);
    const named = await ask({ area: seen.area, window: free, steps: [{ do: "type", text: win(shut).slice(0, 9) }, { do: "type", text: win(shut).slice(9) }] });
    is("the closed folder's path is not typed, in pieces neither", named.why === "closed_place" && named.done === 0, { ...named, png: 0 });

    // The window of opening a file, from the open Notepad.
    // What was typed is saved first: otherwise a window that asks about it comes up instead.
    await hands({ window: free, steps: [{ do: "key", keys: "ctrl+s" }, { do: "wait", ms: 1000 }, { do: "key", keys: "ctrl+o" }, { do: "wait", ms: 2500 }] });
    const dialog = (await hands({ look: {} })).windows.find((w) => w.program.toLowerCase() === "notepad.exe" && w.window !== free)?.window;
    if (dialog) {
      await hands({ steps: [{ do: "type", text: `${win(shut)}\n` }, { do: "wait", ms: 2000 }] });
      if (via) {
        const there = await ask({ look: { window: dialog } });
        console.log(`told  the window that opens a file, at the closed folder: ${there.unseen ?? "a picture"}, asked ${JSON.stringify(there.asked.filter((p) => /one/.test(p)))}`);
      } else await left("a window that opens a file, at the closed folder, is left alone", dialog);
      // Opened there: what Notepad then tells is only the file's name.
      await hands({ steps: [{ do: "type", text: "inside.txt\n" }, { do: "wait", ms: 2000 }] });
      const inside = await ask({ look: { window: free } });
      console.log(`told  a file opened from within a program: ${inside.unseen ?? "a picture, for no path is told"}, title ${JSON.stringify((await hands({ look: {} })).windows.find((w) => w.window === free)?.title)}`);
    } else is("the window that opens a file came up", false);
    await end();

    run("notepad", [win(join(shut, "inside.txt"))]);
    await left("a program started with a closed file is left alone", await find(/inside/));
    await end();

    run("explorer", [win(shut)]);
    const explorer = await find(/closed one/).catch(() => null);
    if (explorer) await left("an explorer window at the closed folder is left alone", explorer);
    else is("an explorer window came up", false);
    run("notepad", [win(join(open, "outside.txt"))]);
    const beside = await find(/outside/);
    const alone = await ask({ look: { window: beside } });
    is("another window is still looked at by itself", alone.png.length > 0 && !alone.unseen, { ...alone, png: alone.png.length });
    if (explorer) {
      await hands({ window: explorer, steps: [{ do: "key", keys: "alt+f4" }, { do: "wait", ms: 800 }] });
      const after = await ask({ look: {} });
      is("once it is closed the screen is looked at again", after.png.length > 0 && !after.unseen, { ...after, png: after.png.length });
    }
    console.log(`a look that asks ${alone.ms} ms`);
  } catch (e) {
    is(String(e?.message ?? e), false);
  } finally {
    await end();
    rmSync(home, { recursive: true, force: true });
  }
}

let failed = 0;
const is = (what, good, seen) => {
  if (!good) failed++;
  console.log(`${good ? "ok  " : "FAIL"} ${what}${good ? "" : ` — ${JSON.stringify(seen)}`}`);
};

const dir = mkdtempSync(join(tmpdir(), "hands-"));
const file = join(dir, "hands-check.txt");
// Marked as UTF-8: Notepad asks before it saves other letters into a file that is not.
writeFileSync(file, "\uFEFFfirst\r\n");
const windowsPath = via ? `Z:${file.replaceAll("/", "\\")}` : file;
const notepad = start("notepad", [windowsPath], "ignore");
try {
  let notes;
  for (let i = 0; i < 20 && !notes; i++) {
    await sleep(500);
    notes = (await hands({ look: {} })).windows?.find((w) => /hands-check/.test(w.title));
  }
  if (!notes) throw new Error("Notepad did not come up");
  const window = notes.window;
  const seen = await hands({ look: { window } });
  const area = seen.area;
  is("a window is looked at", area.window === window && seen.png.subarray(1, 4).toString() === "PNG", { ...seen, png: seen.png.length });
  const middle = { x: Math.round(area.size[0] / 2), y: Math.round(area.size[1] / 2) };
  const saved = async (steps) => {
    const r = await hands({ area, window, steps: [...steps, { do: "key", keys: "ctrl+s" }, { do: "wait", ms: 800 }] });
    return { r: { ...r, png: undefined }, text: readFileSync(file, "utf8").replace(/^\uFEFF/, "") };
  };
  const all = [{ do: "click", ...middle }, { do: "key", keys: "ctrl+a" }];
  const typed = await saved([...all, { do: "type", text: "hello 안녕 😀\ntwo\tthree" }]);
  is("letters, a line break and a tab arrive as they were typed", typed.text.replaceAll("\r", "") === "hello 안녕 😀\ntwo\tthree", typed);
  await saved([...all, { do: "type", text: "one two three" }]);
  const over = await saved([{ do: "key", keys: "ctrl+home" }, { do: "key", keys: "shift+end" }, { do: "type", text: "Z" }]);
  is("keys held together select, and typing takes the place", over.text === "Z", over);

  const long = Array(10).fill({ do: "wait", ms: 400 });
  const byHand = await hands({ area, window, steps: long }, { during: () => setTimeout(() => moveAsAPerson(area.frame[0] + 90, area.frame[1] + 120), 700) });
  is("a hand on the mouse stops it", byHand.why === "person" && byHand.done < 10, byHand);
  await sleep(1500);
  const told = await hands({ area, window, steps: long }, { stopAfter: 700 });
  is("the app's word stops it", told.why === "asked" && told.ms < 2500, told);
  const drag = await hands({ area, window, steps: [{ do: "drag", x: 60, y: middle.y, to_x: middle.x, to_y: middle.y }] }, { stopAfter: 450 });
  const after = await hands({ area, window, steps: [{ do: "click", ...middle }] });
  is("a drag that was broken off holds no button", after.done === 1, { drag, after });

  const click = [{ do: "click", ...middle }];
  is("a closed window is not pressed", (await hands({ area, steps: click, policy: { block: ["notepad.exe"] } })).why === "not_open");
  is("a window of the app itself is not pressed", (await hands({ app: Number(window.split("-")[1]), area, steps: click })).why === "app_window");
  is("a window of another size is not pressed", (await hands({ area: { ...area, frame: [0, 0, 300, 200] }, steps: click })).why === "window_changed");
  if (!via) {
    const bar = await standBar();
    try {
      is("a window like the app's bar stands", bar.up, bar.said);
      const app = bar.child.pid;
      await hands({ app, window, steps: [{ do: "key", keys: "win+up" }, { do: "wait", ms: 700 }] });
      const large = await hands({ app, look: { window } });
      const point = { x: Math.round(large.area.size[0] / 2), y: Math.round(large.area.size[1] / 2) };
      const menu = await hands({ app, area: large.area, window, steps: [{ do: "right_click", ...point }], look: { window } });
      const n = menu.area ? changed(large.png, menu.png, point) : -1;
      is("a menu of a maximized window is in its picture though the bar stands on it", menu.done === 1 && n > 3000, { ...menu, png: menu.png.length, changed: n });
      const listed = await hands({ app, look: { window }, policy: { hide_app: true } });
      const [x, y] = [listed.area.size[0] - 100, listed.area.size[1] - 60];
      is("the bar leaves no grey place", !colours(listed.png).at(x, y).equals(Buffer.from([128, 128, 128])), { x, y });
      await hands({ app, window, steps: [{ do: "key", keys: "esc" }, { do: "key", keys: "win+down" }] });
    } finally {
      bar.child.kill();
    }
  }
  const whole = await hands({ look: {} });
  is("the whole screen is looked at", whole.screens >= 1 && whole.png.length > 1000, { ...whole, png: whole.png.length });
  console.log(`a look ${whole.ms} ms, screens ${whole.screens}, picture ${whole.area.size.join("x")}`);
} catch (e) {
  is(String(e?.message ?? e), false);
} finally {
  notepad.kill();
  if (!via) spawnSync("taskkill", ["/pid", String(notepad.pid), "/t", "/f"], { stdio: "ignore" });
  await sleep(500);
  rmSync(dir, { recursive: true, force: true });
}
await places();
if (process.argv[3] === "--lock") {
  spawnSync("rundll32", ["user32.dll,LockWorkStation"]);
  await sleep(4000);
  const locked = await hands({ steps: [{ do: "key", keys: "esc" }], look: {} });
  is("a locked PC is neither looked at nor used", locked.why === "locked" && locked.png.length === 0, { ...locked, png: locked.png.length });
}
console.log(failed === 0 ? "ALL OK" : `${failed} FAILED`);
process.exitCode = failed === 0 ? 0 : 1;
