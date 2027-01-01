// The two steps of the macOS build that electron-builder does only on a Mac, done on Linux (`npm run dist:mac:linux`). electron-builder.config.cjs loads it there.
const { execFileSync } = require("node:child_process");
const fs = require("node:fs");
const path = require("node:path");

/** Apple's file type of a program that is started, as against a library (mach-o/loader.h). */
const MH_EXECUTE = 2;

/**
 * Lets @electron/universal join the two builds here. It refuses any system but macOS in its first lines, and what it then runs is cp, mv,
 * file and lipo - scripts/linux/lipo. Only that check sees another system's name: it is made before the function first waits.
 */
function allowUniversal() {
  // By file: electron-builder imports the same file later and gets the replaced function.
  const universal = require("@electron/universal");
  const original = universal.makeUniversalApp;
  universal.makeUniversalApp = (options) => {
    const real = Object.getOwnPropertyDescriptor(process, "platform");
    Object.defineProperty(process, "platform", { ...real, value: "darwin" });
    try {
      return original(options);
    } finally {
      Object.defineProperty(process, "platform", real);
    }
  };
}

/** Whether a file is a Mach-O program that is started, by the first of its parts. */
function isExecutable(file) {
  const fd = fs.openSync(file, "r");
  try {
    const head = Buffer.alloc(28);
    if (fs.readSync(fd, head, 0, 28, 0) < 28) return false;
    if (head.readUInt32BE(0) === 0xcafebabe) fs.readSync(fd, head, 0, 28, head.readUInt32BE(16));
    return head.readUInt32LE(0) === 0xfeedfacf && head.readUInt32LE(12) === MH_EXECUTE;
  } finally {
    fs.closeSync(fd);
  }
}

function* files(dir) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) yield* files(p);
    else if (e.isFile()) yield p;
  }
}

/**
 * electron-builder's `afterPack`: gives the finished app the ad-hoc signature that codesign gives it on a Mac - no certificate, every
 * program with electron-builder's own entitlements, every file sealed. scripts/macSeal.mjs then checks it.
 */
async function afterPack({ appOutDir, packager, arch }) {
  if (packager.platform.name !== "mac") return;
  // A universal build passes here three times: the two builds it is made of are joined first.
  if (arch !== require("builder-util").Arch.universal) return;
  const app = path.join(appOutDir, `${packager.appInfo.productFilename}.app`);
  const entitlements = require.resolve("app-builder-lib/templates/entitlements.mac.plist");
  const args = ["sign", "--config-file", "/dev/null"];
  for (const file of files(app)) {
    const name = path.relative(app, file);
    if (isExecutable(file)) args.push("--entitlements-xml-file", `${name}:${entitlements}`);
  }
  execFileSync(path.join(__dirname, "mac-tools/out/rcodesign"), [...args, app], { stdio: ["ignore", "inherit", "inherit"] });
}

module.exports = { allowUniversal, afterPack };
