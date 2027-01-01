// The one source of the Android and iOS projects: `npm run prebuild` writes android/ and ios/ from it.
//
// QUVI_SERVER_URL      the server a fresh install opens; without it the app asks for the address first
// QUVI_PRODUCT_NAME    the name under the app's icon and in Android's own screens; "quring" by default. The app id and the
//                        scheme do not follow it: a phone knows the installed app and the browser's way back by those
// QUVI_APP_ICON        a PNG for the app's icon, in place of the product's own
// QUVI_MOBILE_VERSION    <major>.<minor>.<patch>, 0.0.0 by default
// QUVI_MOBILE_TRIAL=1    a trial build: its own app id and name, so that it stands beside the released app and is never taken for it.
//                        Any other build is the released app's, and leaves Gradle unsigned
import type { ExpoConfig } from "expo/config";
import { PLACEHOLDER_SERVER, serverOrigin } from "./src/core/address.ts";
import { readName } from "./src/core/product.ts";
import { CATALOGS } from "./src/core/strings.ts";
import { versionCode } from "./src/core/version.ts";
import withDefaultWords from "./plugins/withDefaultWords.ts";
import withLoopbackCleartext from "./plugins/withLoopbackCleartext.ts";
import withUnsignedRelease from "./plugins/withUnsignedRelease.ts";

const version = process.env.QUVI_MOBILE_VERSION || "0.0.0";
const trial = process.env.QUVI_MOBILE_TRIAL === "1";
const server = serverOrigin(process.env.QUVI_SERVER_URL || PLACEHOLDER_SERVER);
if (server === null) throw new Error("QUVI_SERVER_URL must be https://<host>[:port]");

const id = trial ? "com.daquv.quring.trial" : "com.daquv.quring";
const name = readName(process.env.QUVI_PRODUCT_NAME) ?? "quring";
const icon = process.env.QUVI_APP_ICON || "./assets/icon.png";
const GROUND = "#ffffff";

const config: ExpoConfig = {
  name: trial ? `${name} trial` : name,
  slug: "quring",
  version,
  scheme: "quring",
  platforms: ["android", "ios"],
  orientation: "default",
  userInterfaceStyle: "automatic",
  icon,
  locales: Object.fromEntries(Object.entries(CATALOGS).map(([language, { ios, android }]) => [language, { ios, android }])),
  backgroundColor: GROUND,
  android: {
    package: id,
    versionCode: versionCode(version),
    // The web view's store holds the sign-in session: it does not leave the phone in a backup.
    allowBackup: false,
    adaptiveIcon: { foregroundImage: icon, backgroundColor: GROUND },
    // The microphone for dictation. No CAMERA: a photo is taken by the phone's own camera app, from the file picker.
    permissions: ["android.permission.INTERNET", "android.permission.RECORD_AUDIO", "android.permission.MODIFY_AUDIO_SETTINGS"],
    blockedPermissions: [
      "android.permission.SYSTEM_ALERT_WINDOW",
      "android.permission.READ_EXTERNAL_STORAGE",
      "android.permission.WRITE_EXTERNAL_STORAGE",
    ],
  },
  ios: {
    bundleIdentifier: id,
    buildNumber: version,
    supportsTablet: true,
    infoPlist: {
      ...CATALOGS.en!.ios,
      ITSAppUsesNonExemptEncryption: false,
    },
  },
  plugins: ["expo-secure-store", "expo-web-browser", [withDefaultWords as never, CATALOGS.en!.android], withLoopbackCleartext as never, ...(trial ? [] : [withUnsignedRelease as never])],
  extra: { server, product: readName(process.env.QUVI_PRODUCT_NAME) ?? "" },
};

export default config;
