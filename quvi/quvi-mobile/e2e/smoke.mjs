// Installs the APK on the running emulator and takes it through what only a phone can show: node e2e/smoke.mjs <apk> <app id> [--link <apk, version 0.0.2>]
// --link walks the phone's link only, already registered, on the screen that asks for the address: an emulator without virtualization
// ends every web view. It needs an image that gives root, and WALK_SLOW=12 or so.
import { execFileSync, spawn } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";

const [apk, id, only, next] = process.argv.slice(2);
const LINK_ONLY = only === "--link";
const SERVER = "http://localhost:8080";
const PHONE_KEY = "k".repeat(43);
const SHOTS = "e2e/shots";
mkdirSync(SHOTS, { recursive: true });
const adb = (...args) => execFileSync("adb", args, { encoding: "utf8", maxBuffer: 1 << 26 });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// An emulator without virtualization runs many times slower.
const SLOW = Number(process.env.WALK_SLOW ?? 1);
let shots = 0;
const shot = (name) => writeFileSync(`${SHOTS}/${++shots}-${name}.png`, execFileSync("adb", ["exec-out", "screencap", "-p"], { maxBuffer: 1 << 26 }));

const server = spawn(process.execPath, [path.join(import.meta.dirname, "server.mjs"), ...(LINK_ONLY ? [PHONE_KEY] : [])], { stdio: "inherit" });
const get = async (p) => (await fetch(`http://localhost:8080${p}`)).json();
const has = async (what, ok = () => true) => (await get("/events")).filter((e) => e.what === what).find(ok);

async function until(what, find, seconds = 40) {
  for (const end = Date.now() + seconds * SLOW * 1000; Date.now() < end; ) {
    const found = await find();
    if (found) { console.log(`ok   ${what}`); return found; }
    await sleep(1000);
  }
  shot("failed");
  console.log(JSON.stringify(await get("/events")));
  console.log(screen());
  // Behind a dark screen Android stops an app it opens, and its screen cannot be read.
  console.log(adb("shell", "dumpsys power | grep -E 'mWakefulness=|mLastSleepReason=|mScreenOffTimeoutSetting='; dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' || true"));
  console.log(adb("logcat", "-d", "-t", "400", "ReactNativeJS:V", "AndroidRuntime:E", "quring-link:V", "chromium:W", "RNCWebViewManager:W", "*:S"));
  throw new Error(`did not happen: ${what}`);
}

function screen() {
  try {
    // Where nothing can be read uiautomator says so, leaves no file and still exits with 0: the last screen's would be taken for this one's.
    adb("shell", "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml");
    return adb("shell", "cat", "/sdcard/ui.xml");
  } catch {
    return "";
  }
}

/** Where a thing with this text stands, or null. */
function find(pattern) {
  for (const node of screen().match(/<node [^>]*>/g) ?? []) {
    if (!pattern.test(/ text="([^"]*)"/.exec(node)?.[1] ?? "") && !pattern.test(/content-desc="([^"]*)"/.exec(node)?.[1] ?? "")) continue;
    const b = /bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/.exec(node);
    if (b) return [(+b[1] + +b[3]) >> 1, (+b[2] + +b[4]) >> 1].map(String);
  }
  return null;
}

const press = async (what, pattern) => adb("shell", "input", "tap", ...(await until(what, () => find(pattern))));
const open = () => adb("shell", "monkey", "-p", id, "-c", "android.intent.category.LAUNCHER", "1");

const awake = () => /mWakefulness=Awake/.test(adb("shell", "dumpsys", "power"));

const shown = () => adb("shell", "dumpsys", "notification", "--noredact").split("NotificationRecord(")
  .slice(1).filter((r) => r.includes(`pkg=${id} `));
/** The news that stands in the phone's list, as Android names each: user|package|id|tag|uid. The app's news has the id 1. */
const news = () => adb("shell", "cmd", "notification", "list").split("\n").filter((k) => k.includes(`|${id}|1|`));
let networkSaid = "";
/** What Android's network policy says of the app, one line. */
function network(exempt) {
  const uid = /userId=(\d+)|appId=(\d+)/.exec(adb("shell", "dumpsys", "package", id)).slice(1).find(Boolean);
  const now = adb("shell", "dumpsys", "netpolicy").split("\n").filter((l) => l.includes(`UID=${uid}`) && /blocked/.test(l)).join(" ").trim();
  if (now !== networkSaid) console.log(`exempt=${exempt} ${networkSaid = now}`);
  return now;
}
const since = async (n, what, ok = () => true) => (await get("/events")).slice(n).filter((e) => e.what === what && ok(e));
const mark = async () => (await get("/events")).length;
const tell = (p) => fetch(`http://localhost:8080/phone/${p}`);

/** A piece of news reaches the phone and is shown. */
async function rings(what, news, kind = "answer") {
  await tell(`ring?id=${news}&kind=${kind}&path=/session/2`);
  const e = await until(what, () => has("received", (r) => r.id === news));
  if (e.outcome !== "shown") throw new Error(`${what}: the phone said ${e.outcome}`);
}

async function notifications() {
  if (!LINK_ONLY) {
    if (await has("linked")) throw new Error("the phone linked although it may not notify");
    adb("shell", "am", "force-stop", id);
    adb("shell", "pm", "grant", id, "android.permission.POST_NOTIFICATIONS");
    open();
    await press("allowed now, the app asks once to be let live while the phone sleeps", /^(Allow|허용)$/);
  }
  const l = await until("the phone is linked", () => has("linked"));
  if (l.every !== "240") throw new Error(`the first interval: ${l.every}`);
  await until("Android keeps the exemption", () => adb("shell", "dumpsys", "deviceidle", "whitelist").includes(id));
  await tell("ring?id=front&kind=answer&path=/session/2");
  const front = await until("news while the app is in front is answered for", () => has("received", (r) => r.id === "front"));
  if (front.outcome !== "front" || news().length > 0) throw new Error(`it rang in front of the person: ${JSON.stringify(front)}`);

  adb("shell", "input", "keyevent", "KEYCODE_HOME");
  await sleep(2000 * SLOW);
  await until("the line that says it is connected is there, and silent", () => shown().some((r) => /quring-link/.test(r) && /importance=2|mImportance=2|pri=-1/.test(r)), 60);
  await rings("it rings behind another app", "behind");
  if (news().length !== 1) throw new Error(`one notification: ${news()}`);
  let n;
  if (LINK_ONLY) open();
  else {
    adb("shell", "cmd", "statusbar", "expand-notifications");
    await sleep(1500 * SLOW);
    shot("notification");
    n = await mark();
    await press("the notification says that something came", /^(Your answer is ready|An answer|.*answer.*|.*답.*)/i);
    await until("a press opens that conversation", async () => (await since(n, "signedIn", (e) => e.at === "/session/2")).length > 0);
  }
  await until("opening the app takes the news away", () => news().length === 0);

  adb("shell", "input", "keyevent", "KEYCODE_HOME");
  adb("shell", "input", "keyevent", "KEYCODE_SLEEP");
  await until("the screen is off", () => /mWakefulness=(Asleep|Dozing)/.test(adb("shell", "dumpsys", "power")));
  await rings("it rings with the screen off", "dark");

  adb("shell", "dumpsys", "battery", "unplug");
  adb("shell", "input", "keyevent", "KEYCODE_SLEEP");
  // An emulator has it off.
  adb("shell", "dumpsys", "deviceidle", "enable", "all");
  let said = "";
  await until("the phone is in Doze", () => {
    const now = adb("shell", "dumpsys", "deviceidle", "force-idle", "deep").trim();
    if (now !== said) console.log(said = now);
    return adb("shell", "dumpsys", "deviceidle", "get", "deep").trim() === "IDLE";
  });
  await rings("it rings in Doze", "doze");
  // Doze closes the network by app, but not the phone's own address, which this walk uses: what Android says of the app is asked.
  await until("Android leaves the app the network in Doze", () => /effective=NONE|effective_blocked_reasons=NONE/.test(network(true)));
  adb("shell", "dumpsys", "deviceidle", "whitelist", `-${id}`);
  await until("and to one that holds the link without the exemption", () => /effective=NONE|effective_blocked_reasons=NONE/.test(network(false)));
  await rings("it rings in Doze without the exemption", "unexempted");
  adb("shell", "dumpsys", "deviceidle", "whitelist", `+${id}`);
  n = await mark();
  await tell("refuse?on=1");
  await tell("drop");
  await until("a cut link is asked for again in Doze", async () => (await since(n, "linkRefused")).length > 0);
  await tell("ring?id=missed&kind=call&path=/session/2");
  await tell("refuse?on=0");
  await until("the link comes back in Doze", async () => (await since(n, "linked")).length > 0, 90);
  await until("what came meanwhile rings", () => has("received", (r) => r.id === "missed"));
  if (adb("shell", "dumpsys", "deviceidle", "get", "deep").trim() !== "IDLE") throw new Error("the phone left Doze before the end");
  adb("shell", "dumpsys", "deviceidle", "unforce");
  adb("shell", "dumpsys", "battery", "reset");

  const calls = news().length;
  n = await mark();
  await tell("ring?id=again&kind=call&path=/session/2&twice=1");
  await until("the same news twice is answered for twice", async () => (await since(n, "received", (r) => r.id === "again")).length === 2);
  await sleep(1000 * SLOW);
  if (news().length !== calls + 1) throw new Error(`it rang ${news().length - calls} times for one piece of news`);
  console.log("ok   and rings once");

  n = await mark();
  await tell("cut?code=1012");
  await until("a server that moves its phones gets this one back", async () => (await since(n, "linked")).length > 0);

  n = await mark();
  adb("install", "-r", apk);
  await until("the link comes back after an update of the app, unopened", async () => (await since(n, "linked")).length > 0, 60);
  await rings("it rings then", "updated");
  if (LINK_ONLY) await updatesItself();

  n = await mark();
  adb("reboot");
  await sleep(10_000);
  adb("wait-for-device");
  if (LINK_ONLY) {
    // The phone's own watchdogs would end so slow a start; they read this when the system starts.
    await until("the restarted phone is told how slow it is", () => {
      try { adb("root"); adb("wait-for-device"); adb("shell", "setprop", "ro.hw_timeout_multiplier", "30"); } catch { /* not yet */ }
      try { return adb("shell", "getprop", "ro.hw_timeout_multiplier").trim() === "30"; } catch { return false; }
    });
    adb("shell", "stop");
    await sleep(5000);
    adb("shell", "start");
  }
  await until("the phone has started again", () => { try { return adb("shell", "getprop", "sys.boot_completed").trim() === "1"; } catch { return false; } }, 180);
  adb("reverse", "tcp:8080", "tcp:8080");
  await until("the link comes back after a restart of the phone, unopened", async () => (await since(n, "linked")).length > 0, 120);
  await rings("it rings then", "restarted");

  n = await mark();
  await tell("cut?code=1008");
  await until("a phone the server no longer knows is let go", async () => (await since(n, "unlinked")).length > 0);
  await sleep(12_000);
  if ((await since(n, "linked")).length > 0 || (await since(n, "linkRefused")).length > 0) throw new Error("it asked for the link again");
  if (shown().some((r) => /quring-link/.test(r))) throw new Error("the line that says it is connected still stands");
  console.log("ok   and does not come back by itself");
  // Coming back takes a registration, which the page makes.
  if (LINK_ONLY) return;
  n = await mark();
  open();
  await until("opening the app links it again", async () => (await since(n, "linked")).length > 0, 60);
}

/**
 * The app puts a received version in by itself. The version is laid where the app keeps a received one: a trial build asks no server for one.
 * What the web view answers cannot be walked here, so the app that goes in is one nobody has opened since Android started it.
 */
async function updatesItself() {
  const data = `/data/data/${id}`;
  const update = "0.0.2";
  const code = () => Number(/versionCode=(\d+)/.exec(adb("shell", "dumpsys", "package", id))?.[1]);
  const log = () => { try { return adb("shell", "cat", `${data}/shared_prefs/quring-update.xml`); } catch { return ""; } };
  const look = () => adb("shell", "am", "broadcast", "--include-stopped-packages", "-n", `${id}/com.daquv.quring.update.UpdateAlarm`);
  const before = code();
  adb("push", next, "/data/local/tmp/next.apk");
  writeFileSync(`${SHOTS}/update.xml`, `<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="ready">${update}</string><string name="ran">0.0.0</string></map>`);
  adb("push", `${SHOTS}/update.xml`, "/data/local/tmp/update.xml");
  adb("shell", "am", "force-stop", id);
  const dir = `${data}/no_backup/update`;
  adb("shell", `mkdir -p ${dir}; mv /data/local/tmp/next.apk ${dir}/${update}.apk; cp /data/local/tmp/update.xml ${data}/shared_prefs/quring-update.xml; ` +
    `chown -R $(stat -c %u:%g ${data}) ${data}/no_backup ${data}/shared_prefs; chmod 660 ${data}/shared_prefs/quring-update.xml; ` +
    // What root makes lacks the categories of the app's own files, and the app could not open it; restorecon passes over /data/data.
    `chcon -R $(stat -c %C ${data}) ${data}/no_backup ${data}/shared_prefs`);
  console.log(adb("shell", `ls -ldZ ${data}; ls -lZR ${data}/no_backup ${data}/shared_prefs`));

  try {
    // Behind a dark screen Android stops the app as soon as it is open, while its modules are still being made.
    adb("shell", "input", "keyevent", "KEYCODE_SLEEP");
    await until("the screen is dark", () => !awake());
    open();
    // Its screen cannot be read there.
    await until("the app is opened behind a dark screen", () => /Running "main"/.test(adb("shell", `p=$(pidof ${id}) && logcat -d --pid=$p -s ReactNativeJS || true`)));
    await rings("news rings, for nobody sees the app", "unseen");
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP");
    await until("the screen is on and the app in front, a version waiting", () => awake() &&
      adb("shell", "dumpsys", "window").split("\n").some((l) => l.includes("mCurrentFocus=") && l.includes(`${id}/`)));
    look();
    await until("a version does not go in while the app is in front", () => log().includes("does not go in now: the app is in front"));
    adb("shell", "input", "keyevent", "KEYCODE_HOME");
    adb("shell", "am", "force-stop", id);
    look();
    await until("nor where Android would ask first", () => log().includes("does not go in now: Android asks the person first"));
    if (code() !== before) throw new Error(`it went in: ${code()}`);

    adb("shell", "appops", "set", id, "REQUEST_INSTALL_PACKAGES", "allow");
    const n = await mark();
    look();
    await until("allowed once, it goes in without a press", () => code() === before + 1, 90);
    await until("the new version says so", () => log().includes("updated: running"), 60);
    await until("and the link comes back, unopened", async () => (await since(n, "linked")).length > 0, 60);
    // By its id: what is dumped after the last notification names the app's channels too.
    const told = () => shown().filter((r) => r.split("\n")[0].includes(" id=8 "));
    await until("the phone says once that it was updated", () => told().length === 1);
    if (!told()[0].split("\n").some((l) => l.includes("android.title=") && l.includes(update))) throw new Error(`it does not say to which version: ${told()[0].slice(0, 1500)}`);
    await rings("it rings in the new version", "itself");
    open();
    await until("opening the app takes that line away", () => told().length === 0, 60);
  } catch (e) {
    console.log(log());
    console.log(adb("logcat", "-d", "-t", "4000").split("\n").filter((l) => l.includes(id) || /avc: |SharedPreferences|PackageInstaller|InstallRepository/.test(l)).slice(-80).join("\n"));
    throw e;
  }
}

async function address() {
  adb("install", "-r", apk);
  adb("logcat", "-c");
  open();
  await until("the app asks for the server's address", () => find(/(서버 주소|server address)$/));
  await sleep(1500);
  adb("shell", "input", "text", SERVER);
  shot("address");
  adb("shell", "input", "keyevent", "KEYCODE_ENTER");
}

async function registered() {
  adb("install", "-r", apk);
  adb("logcat", "-c");
  adb("shell", "pm", "grant", id, "android.permission.POST_NOTIFICATIONS");
  adb("shell", "dumpsys", "deviceidle", "whitelist", `+${id}`);
  await until("the screen is on", awake);
  open();
  await until("the app opens", () => find(/(서버 주소|server address)$/));
  adb("shell", "am", "force-stop", id);
  const prefs = `/data/data/${id}/shared_prefs`;
  writeFileSync(`${SHOTS}/link.xml`, `<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="server">${SERVER}</string>` +
    `<string name="key">${PHONE_KEY}</string><boolean name="on" value="true" /></map>`);
  adb("push", `${SHOTS}/link.xml`, "/data/local/tmp/link.xml");
  adb("shell", `mkdir -p ${prefs}; cp /data/local/tmp/link.xml ${prefs}/quring-link.xml; chown -R $(stat -c %u:%g /data/data/${id}) ${prefs}; ` +
    `chmod 771 ${prefs}; chmod 660 ${prefs}/quring-link.xml; restorecon -R ${prefs}`);
  open();
  await until("the app opens with the phone registered", () => find(/(서버 주소|server address)$/));
}

async function walk() {
  // Chrome's first-run pages would stand in front of the sign-in.
  adb("shell", "echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line");
  adb("shell", "am", "set-debug-app", "--persistent", "com.android.chrome");
  await address();

  const login = await until("the sign-in opens in the browser", () => has("loginPage"));
  if (login.inApp || !login.good) throw new Error(`the sign-in page was not asked for as it must be: ${JSON.stringify(login)}`);
  await sleep(2000);
  shot("browser");
  await press("the browser offers the way back", /OPEN THE APP/);
  const traded = await until("the code is traded", () => has("traded"));
  if (!traded.ok) throw new Error("the server refused the code or its verifier");
  await until("the page the person was on opens signed in", () => has("signedIn", (e) => e.at === "/session/1"));
  if (await has("loginInApp")) throw new Error("the server's sign-in page was loaded inside the app");

  // Refused here, so all that follows up to the notifications is the app without them.
  await press("the app asks whether it may notify", /^(Don.t allow|허용 안함)$/);

  const wanted = 1_000_003;
  await until("a blob file is in Downloads, whole", () => {
    try { return adb("shell", "stat", "-c", "%s", "/sdcard/Download/quring-smoke.csv").trim() === String(wanted); } catch { return false; }
  });
  shot("signed-in");

  await press("the page has a way on", /MOVE ON/);
  await until("the page moved on without a load", () => has("moved"));
  await sleep(1500);
  adb("shell", "input", "keyevent", "KEYCODE_BACK");
  await until("back goes back in the page", () => has("wentBack", (e) => e.at === "/session/1"));

  await press("the message box is on the screen", /MESSAGE BOX/);
  const k = await until("the keyboard is up", () => has("keyboard", (e) => e.after < e.before - 100));
  shot("keyboard");
  if (k.box > k.after + 1) throw new Error(`the keyboard covers the page: ${JSON.stringify(k)}`);

  const before = (await get("/events")).length;
  adb("shell", "am", "force-stop", id);
  open();
  await until("the sign-in outlives the app's process", async () => (await get("/events")).slice(before).some((e) => e.what === "signedIn"));

  await get("/away?on=1").catch(() => {});
  adb("shell", "am", "force-stop", id);
  open();
  await until("a server that is away shows as such", () => find(/서버에 연결할 수 없습니다|Cannot reach the server/));
  shot("offline");
  const then = await mark();
  await get("/away?on=0").catch(() => {});
  await until("the app opens again by itself", async () => (await get("/events")).slice(then).some((e) => e.what === "signedIn"));
  shot("back");
}

try {
  adb("reverse", "tcp:8080", "tcp:8080");
  adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1");
  await (LINK_ONLY ? registered() : walk());
  await notifications();
  console.log("all of it holds");
} finally {
  server.kill();
}
