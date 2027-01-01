// The product's name, picture and language as the connected server has them (`GET /api/branding`, open before the sign-in). Until it
// answers, and on a server that has set none, the app says and shows what it was built with.
import path from "node:path";
import { app, BrowserWindow, nativeImage, type NativeImage } from "electron";
import { setServerName } from "../core/product";
import type { SignInLogos } from "../shared/local";
import type { QuringApi } from "./api";
import { deploymentLanguage } from "./language";

declare const __QUVI_OWN_ICON__: boolean;

const MAX_IMAGE_BYTES = 1024 * 1024;
// What nativeImage reads; a server may also hold an SVG, a WebP or an ICO, which leave the build's own icon.
const READABLE = /^[A-Za-z]+-[0-9a-f]+\.(png|jpg)$/;

let picture: { name: string; image: NativeImage } | null = null;
let builtIn: NativeImage | null = null;

/** The app's icon — a window's, a notification's. */
export function appIcon(): NativeImage {
  return picture?.image ?? (builtIn ??= nativeImage.createFromPath(path.join(__dirname, "icon.png")));
}

export function trayIcon(): NativeImage {
  // macOS draws a template in the menu bar's own colour. Only the product's first mark has one.
  if (process.platform === "darwin" && picture === null && !__QUVI_OWN_ICON__) {
    const icon = nativeImage.createFromPath(path.join(app.getAppPath(), "assets", "tray-mac.png")).resize({ width: 18, height: 18 });
    icon.setTemplateImage(true);
    return icon;
  }
  const size = process.platform === "darwin" ? 18 : 16;
  return appIcon().resize({ width: size, height: size });
}

/** Reads the server's name and picture. True when either changed; no answer keeps the last ones. */
export async function refreshBranding(api: QuringApi): Promise<boolean> {
  try {
    const b = await api.getJson<Record<string, unknown> | null>("/api/branding");
    if (b === null || typeof b !== "object") return false;
    const renamed = setServerName(b["productName"]);
    deploymentLanguage(b["language"]);
    const repainted = await readPicture(api, [b["mark"], b["favicon"]].find((n) => typeof n === "string" && READABLE.test(n)) as string | undefined);
    return renamed || repainted;
  } catch (e) {
    console.warn("[branding] not read:", e instanceof Error ? e.message : String(e));
    return false;
  }
}

const LOGO = /^[A-Za-z]+-[0-9a-f]+\.(png|jpg|webp|svg|ico)$/;
const LOGO_TYPES: Readonly<Record<string, string>> = { png: "image/png", jpg: "image/jpeg", webp: "image/webp", svg: "image/svg+xml", ico: "image/x-icon" };

/** The deployment's logos for the sign-in screen, picked as quring-web's `Logo` does: one theme's stands in for the other's. */
export async function readLogos(api: QuringApi): Promise<SignInLogos> {
  try {
    const b = (await api.getJson<Record<string, unknown> | null>("/api/branding")) ?? {};
    const [light, dark] = await Promise.all([b["logoLight"], b["logoDark"]].map((n) => readLogo(api, n)));
    return { light: light ?? dark ?? null, dark: dark ?? light ?? null };
  } catch {
    return { light: null, dark: null };
  }
}

async function readLogo(api: QuringApi, name: unknown): Promise<string | null> {
  const type = typeof name === "string" ? LOGO_TYPES[LOGO.exec(name)?.[1] ?? ""] : undefined;
  if (type === undefined) return null;
  return `data:${type};base64,${(await api.getBytes(`/api/branding/images/${name as string}`, MAX_IMAGE_BYTES)).toString("base64")}`;
}

async function readPicture(api: QuringApi, name: string | undefined): Promise<boolean> {
  if (name === picture?.name) return false;
  if (name === undefined) picture = null;
  else {
    try {
      const image = nativeImage.createFromBuffer(await api.getBytes(`/api/branding/images/${name}`, MAX_IMAGE_BYTES));
      if (image.isEmpty()) return false;
      picture = { name, image };
    } catch (e) {
      // The name is read already: a picture that did not come is asked for again at the next look.
      console.warn("[branding] picture not read:", e instanceof Error ? e.message : String(e));
      return false;
    }
  }
  if (process.platform !== "darwin") for (const w of BrowserWindow.getAllWindows()) w.setIcon(appIcon());
  return true;
}
