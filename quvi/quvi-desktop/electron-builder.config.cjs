// electron-builder configuration (https://www.electron.build). Unsigned on both platforms (q-play #1555): Windows is
// not code-signed; macOS is only ad-hoc signed ("-", no certificate — Apple Silicon refuses to start a binary with no
// signature at all) and not notarized. Build with `--publish never`: the CI workflow uploads the files to the GitHub
// Release itself, and quring relays them (`/native/update/win/*`, and `/native/update/mac/*` for the zip and
// latest-mac.yml the macOS app updates itself from — ADR m4cq8u). The `publish` entry below is what makes
// electron-builder write latest.yml and latest-mac.yml; the macOS app does not read its URL.
//
// QUVI_PRODUCT_NAME is the name the installed app goes by: the shortcut, the installer, "Apps & features", the macOS bundle,
// menu bar and permission prompts. ⚠ What an installed app is found by does not follow it, or an update would lose the sign-in:
// `appId`, the `quring:` scheme, the .exe's file name, the file names the updater reads, and `productName` in package.json —
// Electron names the app's data folder and its keychain entry after that one, not after the name here.
const { readFileSync } = require("node:fs");
const name = (process.env.QUVI_PRODUCT_NAME || "").trim() || "quring";
if (name.length > 40 || /[\p{Cc}<>{}"$\\/:*?|]/u.test(name)) throw new Error("QUVI_PRODUCT_NAME must be at most 40 characters that a file name takes");
// scripts/build.mjs put it there: QUVI_APP_ICON, or the product's own.
const icon = "dist/icon.png";
// A Mac does these itself.
const onLinux = process.platform === "linux" ? require("./scripts/linux/mac.cjs") : null;
onLinux?.allowUniversal();
const asked = (language) => JSON.parse(readFileSync(`${__dirname}/src/i18n/${language}.json`, "utf8"));
const server = new URL(process.env.QUVI_SERVER_URL || "https://quring.example").origin;

/** @type {import('electron-builder').Configuration} */
module.exports = {
  appId: "com.daquv.quring",
  productName: name,
  copyright: "DAQUV",
  extraMetadata: { description: name }, // the installer's file properties show it
  directories: { output: "release", buildResources: "assets" },
  files: [
    "dist/**",
    "assets/**",
    "package.json",
    "!**/*.map",
    "!dist/mac/**",
    // ssh2's optional native helpers are built for Node, not Electron (when built at all): left out, ssh2 runs on its
    // JavaScript without them.
    "!node_modules/ssh2/lib/protocol/crypto/build/**",
    "!node_modules/cpu-features/**",
  ],
  asar: true,
  npmRebuild: false,
  protocols: [{ name, schemes: ["quring"] }],
  // Stable names without spaces (GitHub Release asset names; latest.yml points at the installer by name).
  artifactName: "quring-${version}-${os}-${arch}.${ext}",
  win: {
    target: [{ target: "nsis", arch: ["x64"] }],
    icon,
    executableName: "quring",
    forceCodeSigning: false,
    // The programs that run held (hold/): beside the archive, since the system starts them from the disk.
    extraResources: [{ from: "hold/out", to: "hold", filter: ["*.exe"] }],
  },
  nsis: {
    artifactName: "quring-Setup-${version}.${ext}",
    oneClick: true,
    perMachine: false,
    include: "installer/installer.nsh", // how its window looks
    // The two it has words for; a Windows in another language gets the first.
    installerLanguages: ["en_US", "ko_KR"],
  },
  mac: {
    // One universal build (x64 + arm64 in one app): quring offers a single macOS file.
    target: [
      { target: "dmg", arch: ["universal"] },
      { target: "zip", arch: ["universal"] },
    ],
    icon,
    category: "public.app-category.productivity",
    // macOS asks the person once with this line, in English where dist/mac has no file for the language of the Mac, when the console first uses the microphone (ADR 3352iq, lagmih).
    extendInfo: {
      NSMicrophoneUsageDescription: asked("en")["mac.microphone"].replace("{product}", name),
      // The same, when a meeting that is written down is to hold what other programs play (main/pcSound.ts).
      NSAudioCaptureUsageDescription: asked("en")["mac.otherSound"],
    },
    // The two in the language of the Mac (scripts/build.mjs): the system asks, before the app says a word.
    extraResources: [{ from: "dist/mac", to: "." }],
    identity: "-",
    hardenedRuntime: false,
    gatekeeperAssess: false,
    notarize: false,
  },
  // On Linux a plain colour, though the window shows none there: electron-builder would measure its own picture with a Mac's sips.
  dmg: { sign: false, ...(onLinux && { backgroundColor: "#ffffff" }) },
  ...(onLinux && { afterPack: onLinux.afterPack }),
  linux: { target: ["dir"], icon, executableName: "quring", category: "Utility" },
  // What an app shows of this version before it goes in (src/core/changes.ts publishedChanges); scripts/build.mjs put it there.
  releaseInfo: { releaseNotes: readFileSync(`${__dirname}/dist/changes.json`, "utf8") },
  publish: [{ provider: "generic", url: `${server}/native/update/win` }],
};
