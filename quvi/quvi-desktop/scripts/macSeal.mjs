// Checks a macOS release made on Linux as an installed app checks it before it takes it (src/main/macUpdater.ts): the zip is the one
// latest-mac.yml names, holds one .app with our bundle id and version, and its seal is whole. On a Mac the seal is `codesign --verify
// --deep --strict`; there is no codesign here, and rcodesign's own `verify` says of itself that its answers mislead. So this computes the
// seal again from Apple's format and compares: every page of every program, Info.plist, the list of files, each file and link on the list,
// each program inside by its cdhash, and nothing that is on no list. The .dmg must hold the very same app.
//
//   node scripts/macSeal.mjs <release dir>       the release, at the version package.json says
//   node scripts/macSeal.mjs <path to an .app>   one app's seal
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import fs from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const plist = require("plist");
const hash = (type, data) => createHash(type).update(data).digest();
const readPlist = (data) => plist.parse(data.toString("utf8"));

const LC_SEGMENT_64 = 0x19;
const LC_CODE_SIGNATURE = 0x1d;
const MH_EXECUTE = 2;
const AD_HOC = 2;
/** The parts of a signature by their number (Security framework, cs_blobs.h). */
const SLOT = { directory: 0, infoPlist: 1, requirements: 2, resources: 3, entitlements: 5, entitlementsDer: 7, cms: 0x10000 };

const isMachO = (data) => data.length >= 32 && [0xcafebabe, 0xcffaedfe].includes(data.readUInt32BE(0));

/** The parts of a program, one for each architecture. */
function slices(data) {
  if (data.readUInt32BE(0) !== 0xcafebabe) return [data];
  const out = [];
  let end = 0;
  for (let i = 0; i < data.readUInt32BE(4); i++) {
    const [start, size, align] = [8, 12, 16].map((o) => data.readUInt32BE(8 + 20 * i + o));
    if (start < end || start % 2 ** align !== 0 || start + size > data.length) throw new Error("a part lies outside the file or over another");
    out.push(data.subarray(start, (end = start + size)));
  }
  if (end !== data.length) throw new Error("bytes after the last part");
  return out;
}

/**
 * One program's signature: every page and every part it lists hashed again. `outside` is what the bundle adds (Info.plist, the list of
 * files) for the program the bundle is named after; a program that is only a file in one has neither.
 */
function checkProgram(macho, outside) {
  let at = 32;
  let signature;
  let linkEnd;
  for (let i = 0; i < macho.readUInt32LE(16); i++) {
    const [command, size] = [macho.readUInt32LE(at), macho.readUInt32LE(at + 4)];
    if (command === LC_CODE_SIGNATURE) signature = [macho.readUInt32LE(at + 8), macho.readUInt32LE(at + 12)];
    if (command === LC_SEGMENT_64 && macho.toString("latin1", at + 8, at + 24).replace(/\0+$/, "") === "__LINKEDIT") {
      linkEnd = Number(macho.readBigUInt64LE(at + 40) + macho.readBigUInt64LE(at + 48));
    }
    at += size;
  }
  if (!signature) throw new Error("not signed");
  const [start, size] = signature;
  if (start + size !== macho.length || linkEnd !== macho.length) throw new Error("the signature is not the end of the program");

  const blobs = new Map();
  const all = macho.subarray(start);
  if (all.readUInt32BE(0) !== 0xfade0cc0 || all.readUInt32BE(4) > size) throw new Error("no signature where the program says it is");
  for (let i = 0; i < all.readUInt32BE(8); i++) {
    const [slot, offset] = [all.readUInt32BE(12 + 8 * i), all.readUInt32BE(16 + 8 * i)];
    blobs.set(slot, all.subarray(offset, offset + all.readUInt32BE(offset + 4)));
  }
  const directory = blobs.get(SLOT.directory);
  if (directory?.readUInt32BE(0) !== 0xfade0c02) throw new Error("no code directory");
  const [flags, hashes, idAt, special, pages, limit] = [12, 16, 20, 24, 28, 32].map((o) => directory.readUInt32BE(o));
  const [hashSize, hashType, , pageBits] = directory.subarray(36, 40);
  if (hashSize !== 32 || hashType !== 2) throw new Error("not hashed with sha256");
  // Hardened runtime, library validation and the like would change what the app may do: the Mac's build sets none.
  if (flags !== AD_HOC) throw new Error(`flags 0x${flags.toString(16)}, not ad-hoc alone`);
  if ((blobs.get(SLOT.cms)?.length ?? 8) !== 8) throw new Error("a certificate's signature in an ad-hoc one");
  if (limit !== start) throw new Error("the signature does not cover the whole program");
  const page = 2 ** pageBits;
  if (pages !== Math.ceil(limit / page)) throw new Error("the wrong number of pages");
  for (let i = 0; i < pages; i++) {
    const want = directory.subarray(hashes + 32 * i, hashes + 32 * (i + 1));
    if (!hash("sha256", macho.subarray(i * page, Math.min(limit, (i + 1) * page))).equals(want)) throw new Error(`page ${i} is not what was signed`);
  }

  const parts = new Map([
    [SLOT.infoPlist, outside.infoPlist],
    [SLOT.requirements, blobs.get(SLOT.requirements)],
    [SLOT.resources, outside.resources],
    [SLOT.entitlements, blobs.get(SLOT.entitlements)],
    [SLOT.entitlementsDer, blobs.get(SLOT.entitlementsDer)],
  ]);
  for (let slot = 1; slot <= Math.max(special, 7); slot++) {
    const want = slot <= special ? directory.subarray(hashes - 32 * slot, hashes - 32 * (slot - 1)) : Buffer.alloc(32);
    const part = parts.get(slot);
    if (!(part ? hash("sha256", part) : Buffer.alloc(32)).equals(want)) throw new Error(`part ${slot} of the signature is not what was signed`);
  }
  if (macho.readUInt32LE(12) === MH_EXECUTE && (!blobs.has(SLOT.entitlements) || !blobs.has(SLOT.entitlementsDer))) {
    throw new Error("a program that is started has no entitlements"); // V8 may not run without them
  }
  return {
    id: directory.toString("utf8", idAt, directory.indexOf(0, idAt)),
    entitlements: blobs.get(SLOT.entitlements)?.toString("utf8", 8),
    cdhash: hash("sha256", directory).subarray(0, 20).toString("hex"),
  };
}

function* walk(root, dir = "") {
  for (const e of fs.readdirSync(path.join(root, dir), { withFileTypes: true })) {
    const name = path.posix.join(dir, e.name);
    yield { name, entry: e };
    if (e.isDirectory()) yield* walk(root, name);
  }
}

/** The rule for a file: the heaviest that matches it. */
function ruleOf(rules, name) {
  let best = null;
  for (const [pattern, value] of Object.entries(rules)) {
    const rule = value === true ? {} : value;
    if (new RegExp(pattern).test(name) && (best === null || (rule.weight ?? 1) > (best.weight ?? 1))) best = rule;
  }
  return best;
}

/** Checks a bundle and all inside it, and gives the cdhash of its program for each architecture. */
export function checkBundle(bundle) {
  const at = (what, run) => {
    try {
      return run();
    } catch (e) {
      throw e.sealed ? e : Object.assign(new Error(`${what}: ${e.message}`), { sealed: true });
    }
  };
  const framework = bundle.endsWith(".framework");
  if (framework) {
    // Strict: the top of a framework is links into Versions/Current, and nothing else.
    const versions = fs.readdirSync(path.join(bundle, "Versions")).sort().join();
    if (versions !== "A,Current" || fs.readlinkSync(path.join(bundle, "Versions/Current")) !== "A") throw new Error(`${bundle}: not one version A`);
    for (const name of fs.readdirSync(bundle)) {
      const p = path.join(bundle, name);
      if (name !== "Versions" && !(fs.lstatSync(p).isSymbolicLink() && fs.readlinkSync(p) === `Versions/Current/${name}` && fs.existsSync(p))) {
        throw new Error(`${p}: not sealed at the top of a framework`);
      }
    }
  } else if (fs.readdirSync(bundle).join() !== "Contents") throw new Error(`${bundle}: something beside Contents`);
  const root = path.join(bundle, framework ? "Versions/A" : "Contents");

  const infoPlist = fs.readFileSync(path.join(root, framework ? "Resources/Info.plist" : "Info.plist"));
  const info = readPlist(infoPlist);
  const main = framework ? info.CFBundleExecutable : `MacOS/${info.CFBundleExecutable}`;
  const resources = fs.readFileSync(path.join(root, "_CodeSignature/CodeResources"));
  const { files, files2, rules2 } = readPlist(resources);
  const left = new Set(Object.keys(files2));

  const programs = (name, outside) => at(path.join(root, name), () => slices(fs.readFileSync(path.join(root, name))).map((s) => checkProgram(s, outside)));
  const nested = new Set(); // the bundles inside, whose files are on their own lists
  for (const { name, entry } of walk(root)) {
    if ([...nested].some((n) => name.startsWith(`${n}/`))) continue;
    const file = path.join(root, name);
    const inner = entry.isDirectory() && /\.(app|framework)$/.test(name);
    if ((entry.isDirectory() && !inner) || name === main || name === "_CodeSignature/CodeResources") continue;
    at(file, () => {
      const rule = ruleOf(rules2, name);
      const sealed = files2[name];
      left.delete(name);
      if (rule === null || rule.omit) {
        if (sealed) throw new Error("on the list, though its rule leaves it out");
        return;
      }
      if (!sealed) throw new Error("on no list");
      if (entry.isSymbolicLink()) {
        const target = fs.readlinkSync(file);
        if (sealed.symlink !== target) throw new Error(`a link to ${target}, not to ${sealed.symlink}`);
        if (path.isAbsolute(target) || !fs.realpathSync(file).startsWith(`${fs.realpathSync(root)}/`)) throw new Error("a link out of the bundle");
      } else if (sealed.cdhash) {
        if (inner) nested.add(name);
        const hashes = inner ? checkBundle(file) : programs(name, {}).map((p) => p.cdhash);
        // Whichever architecture the Mac is, the program it starts must be the one named.
        const named = [...sealed.requirement.matchAll(/cdhash H"([0-9a-f]{40})"/g)].map((m) => m[1]);
        if (!/^\(?cdhash H"[0-9a-f]{40}"\)?( or \(?cdhash H"[0-9a-f]{40}"\)?)*$/.test(sealed.requirement)) throw new Error(`asks for ${sealed.requirement}`);
        if (hashes.some((h) => !named.includes(h)) || !hashes.includes(sealed.cdhash.toString("hex"))) throw new Error("not the program that was sealed");
      } else {
        if (rule.nested || inner) throw new Error("a program's place, sealed as a file");
        const data = fs.readFileSync(file);
        if (!hash("sha256", data).equals(sealed.hash2)) throw new Error("not the file that was sealed");
        const old = files[name]?.hash ?? files[name]; // the list older systems read
        if (old && !hash("sha1", data).equals(old)) throw new Error("not the file that was sealed (sha1)");
        if (isMachO(data)) programs(name, {});
      }
    });
  }
  for (const name of left) if (!files2[name].optional) throw new Error(`${path.join(root, name)}: on the list and not there`);

  const own = programs(main, { infoPlist, resources });
  if (own.some((p) => p.id !== info.CFBundleIdentifier)) throw new Error(`${bundle}: signed as ${own[0].id}, not ${info.CFBundleIdentifier}`);
  return own.map((p) => p.cdhash);
}

/** Every file of a folder with what it is: its content, its link or whether it can be started. */
const contents = (dir) =>
  [...walk(dir)]
    .map(({ name, entry }) => {
      const file = path.join(dir, name);
      if (entry.isSymbolicLink()) return `${name} -> ${fs.readlinkSync(file)}`;
      if (entry.isDirectory()) return `${name}/`;
      return `${name} ${(fs.statSync(file).mode & 0o111) !== 0 ? "x" : "-"} ${hash("sha256", fs.readFileSync(file)).toString("hex")}`;
    })
    .sort();

async function checkRelease(dir, version) {
  // The app's own reading of the index and the zip: what it would refuse is refused here.
  const { outputFiles } = await require("esbuild").build({
    entryPoints: [fileURLToPath(new URL("../src/core/macUpdate.ts", import.meta.url))],
    bundle: true, platform: "node", format: "esm", write: false,
  });
  const update = await import(`data:text/javascript;base64,${Buffer.from(outputFiles[0].contents).toString("base64")}`);
  const release = update.parseLatestMac(fs.readFileSync(path.join(dir, update.MAC_INDEX), "utf8"));
  if (release?.version !== version) throw new Error(`${update.MAC_INDEX} names ${release?.version ?? "nothing the app can read"}, not ${version}`);
  const work = fs.mkdtempSync(path.join(path.resolve(dir), ".check-"));
  try {
    const zip = path.join(work, "update.zip");
    const saved = await update.saveVerified(fs.createReadStream(path.join(dir, release.zip.url)), zip, release.zip);
    if (saved !== "ok") throw new Error(`${release.zip.url}: its ${saved} is not the one ${update.MAC_INDEX} names`);
    const unpacked = path.join(work, "zip");
    // The 7-Zip that electron-builder made the zip with: it keeps the links and the modes.
    const { getPath7za } = require("app-builder-lib/out/toolsets/7zip.js");
    execFileSync(await getPath7za(), ["x", "-bd", `-o${unpacked}`, zip], { stdio: ["ignore", "ignore", "inherit"] });
    const name = update.onlyApp(fs.readdirSync(unpacked));
    if (name === null || fs.readdirSync(unpacked).length !== 1) throw new Error("the zip does not hold exactly one .app");
    const app = path.join(unpacked, name);
    const info = readPlist(fs.readFileSync(path.join(app, "Contents/Info.plist")));
    const found = { id: info.CFBundleIdentifier, version: info.CFBundleShortVersionString };
    if (!update.isExpectedBundle(found, version)) throw new Error(`${name} is ${found.id} ${found.version}, not the app at ${version}`);
    const cdhashes = checkBundle(app);
    if (cdhashes.length !== 2) throw new Error(`${name} is for ${cdhashes.length} architecture(s), not two`);

    const tools = fileURLToPath(new URL("linux/mac-tools/out/", import.meta.url));
    const image = path.join(work, "volume.hfs");
    const volume = path.join(work, "dmg");
    fs.mkdirSync(volume);
    const dmg = fs.readdirSync(dir).filter((f) => f.endsWith(".dmg"));
    if (dmg.length !== 1) throw new Error(`${dmg.length} .dmg files, not one`);
    execFileSync(`${tools}dmg`, ["extract", path.join(dir, dmg[0]), image], { stdio: "ignore" });
    execFileSync(`${tools}hfsplus`, [image, "extractall", "/", volume], { stdio: "ignore" });
    const [ours, theirs] = [contents(app), contents(path.join(volume, name))];
    const differs = ours.find((line, i) => line !== theirs[i]) ?? theirs[ours.length];
    if (differs) throw new Error(`${dmg[0]} does not hold the zip's app: ${differs}`);
    if (fs.readlinkSync(path.join(volume, "Applications")) !== "/Applications") throw new Error(`${dmg[0]} has no link to /Applications`);
    console.log(`${found.id} ${found.version}: the zip, the seal and the disk image are whole (cdhash ${cdhashes.join(", ")})`);
  } finally {
    fs.rmSync(work, { recursive: true, force: true });
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [target, ...rest] = process.argv.slice(2);
  try {
    if (!target || rest.length > 0) throw new Error("usage: macSeal.mjs <release dir> | <path to an .app>");
    if (target.endsWith(".app")) console.log(`the seal is whole (cdhash ${checkBundle(path.resolve(target)).join(", ")})`);
    else await checkRelease(target, require("../package.json").version);
  } catch (e) {
    console.error(`macSeal: ${e.message}`);
    process.exit(1);
  }
}
