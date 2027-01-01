// What the console's page that writes a meeting down may have of this PC: the sound other programs play, so that a person with earphones has
// the others in the record too, and the picture of one window, which the person picks from the app's own menu each time.
import { BrowserWindow, desktopCapturer, type DesktopCapturerSource, Menu, type Session } from "electron";
import { isSameOrigin } from "../core/origin";
import { hearsPc, seesWindow } from "../core/pcSound";
import { say } from "../core/i18n";

const ICON = { width: 96, height: 60 } as const;

export function offerPcSound(ses: Session, origin: string): void {
  ses.setDisplayMediaRequestHandler((request, callback) => {
    const { frame } = request;
    const isConsole = frame !== null && frame === frame.top && isSameOrigin(request.securityOrigin, origin);
    // A page cannot ask for sound without a picture. It gets one of itself, which needs no leave to record the screen, and stops it at once.
    if (frame && hearsPc(request, isConsole)) return callback({ video: frame, audio: "loopback" });
    // No is said with null: an answer without a picture, when one was asked for, throws.
    if (!seesWindow(request, isConsole)) return callback(null);
    pickWindow().catch(() => null).then((video) => callback(video ? { video } : null));
  });
}

async function pickWindow(): Promise<DesktopCapturerSource | null> {
  const own = new Set(BrowserWindow.getAllWindows().map((w) => w.getMediaSourceId()));
  const found = (await desktopCapturer.getSources({ types: ["window"], thumbnailSize: ICON })).filter((s) => !own.has(s.id) && s.name);
  return new Promise((resolve) => {
    const pick = (source: DesktopCapturerSource | null) => resolve(source);
    const menu = Menu.buildFromTemplate(found.length === 0 ? [{ label: say("sound.noWindow"), enabled: false }]
      // An ampersand in a title would mark a key of the menu.
      : found.map((s) => ({ label: s.name.replaceAll("&", "&&").slice(0, 80), icon: s.thumbnail, click: () => pick(s) })));
    // The menu closes before it tells of the click.
    menu.popup({ callback: () => setTimeout(() => pick(null), 500) });
  });
}
