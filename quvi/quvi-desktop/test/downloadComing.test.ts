import { EventEmitter } from "node:events";
import type { Session, WebContents } from "electron";
import { beforeEach, expect, it, vi } from "vitest";
import type { MainWindow } from "../src/main/window";
import type { DownloadsState } from "../src/shared/downloads";

// Purpose: invariant — a file a page reads itself is a download under way from the press until it is saved or has failed, in one row,
// so that a new version waits for it; and it never stays under way once its page is gone, or no version would go in again.
// Rule: SHL-C16, SHL-C22

const el = vi.hoisted(() => ({ state: null as unknown }));
vi.mock("electron", () => {
  class WebContentsView {
    webContents = {
      on: () => undefined,
      send: (_channel: string, state: unknown) => void (el.state = state),
      setWindowOpenHandler: () => undefined,
      loadFile: async () => undefined,
      isFocused: () => false,
    };
    setBackgroundColor() {}
    setVisible() {}
    setBounds() {}
  }
  return {
    app: { getPath: () => "/nowhere" },
    ipcMain: { on: () => undefined },
    Notification: { isSupported: () => false },
    session: { fromPartition: () => ({}) },
    shell: {},
    WebContentsView,
  };
});
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example", LOCAL_PARTITION: "local" }));
vi.mock("../src/main/frame", () => ({ titleBarOf: () => 0 }));
vi.mock("../src/main/localWindow", () => ({ addUnderOverlays: () => undefined }));
vi.mock("../src/main/branding", () => ({ appIcon: () => null }));
vi.mock("../src/main/language", () => ({ keepLanguage: () => undefined, pageWords: () => ({}) }));
const { Downloads } = await import("../src/main/downloads");

const BLOB = "blob:https://quring.example/8f2c";
let ses: EventEmitter;
let page: WebContents;
let downloads: InstanceType<typeof Downloads>;

beforeEach(() => {
  ses = new EventEmitter();
  page = Object.assign(new EventEmitter(), { session: ses }) as unknown as WebContents;
  const win = Object.assign(new EventEmitter(), {
    isDestroyed: () => false, isFocused: () => true, isVisible: () => true, isMinimized: () => false, setProgressBar: () => undefined, getContentSize: () => [1200, 800],
  });
  downloads = new Downloads({ win, webContents: page } as unknown as MainWindow);
  downloads.watch(ses as unknown as Session);
});

function arrives(url = BLOB) {
  const item = Object.assign(new EventEmitter(), {
    getURLChain: () => [url], getURL: () => url, getFilename: () => "a.csv", setSavePath: () => undefined, getTotalBytes: () => 3, getReceivedBytes: () => 3,
    isPaused: () => false, cancel: vi.fn(() => void item.emit("done", {}, "cancelled")),
  });
  const refused = vi.fn();
  ses.emit("will-download", { preventDefault: refused }, item);
  return { item, refused };
}
const rows = async () => {
  await new Promise((r) => setImmediate(r));
  return (el.state as DownloadsState).rows.map((r) => `${r.name} ${r.state}`);
};
/** The panel's own buttons, whose channel only its page reaches. */
const press = (action: "cancel" | "clear") => {
  const d = downloads as unknown as { entries: { row: { id: number } }[]; act(id: number, a: string): void; panel(a: string): void };
  if (action === "clear") d.panel("clear");
  else d.act(d.entries[0]!.row.id, "cancel");
};

it("is under way from the page's word to the end of the save, in one row, whichever of the two reaches the app first", async () => {
  for (const first of ["word", "download"]) {
    const url = `${BLOB}-${first}`;
    downloads.coming(page, first, "a.csv");
    expect(downloads.underWay()).toBe(1);
    expect((await rows())[0]).toBe("a.csv preparing");
    if (first === "word") downloads.came(page, first, url);
    const { item } = arrives(url);
    if (first === "download") downloads.came(page, first, url);
    expect(downloads.underWay()).toBe(1);
    item.emit("done", {}, "completed");
    expect(downloads.underWay()).toBe(0);
  }
  expect(await rows()).toEqual(["a.csv done", "a.csv done"]);
});

it("ends as failed when the page could not read it, and when the page is gone with it", async () => {
  downloads.coming(page, "1", "a.csv");
  downloads.came(page, "1", null);
  expect(downloads.underWay()).toBe(0);
  for (const end of ["did-navigate", "render-process-gone", "destroyed"]) {
    downloads.coming(page, end, "b.csv");
    expect(downloads.underWay()).toBe(1);
    (page as unknown as EventEmitter).emit(end);
    expect(downloads.underWay()).toBe(0);
  }
  expect(await rows()).toEqual(["b.csv failed", "b.csv failed", "b.csv failed", "a.csv failed"]);
});

it("one page's end leaves another's file under way, though both named it alike", () => {
  const other = Object.assign(new EventEmitter(), { session: ses }) as unknown as WebContents;
  downloads.coming(page, "1", "a.csv");
  downloads.coming(other, "1", "b.csv");
  (other as unknown as EventEmitter).emit("destroyed");
  expect(downloads.underWay()).toBe(1);
});

it("a file cancelled while the page still read it is not saved, its row cleared or not", () => {
  for (const cleared of [false, true]) {
    const url = `${BLOB}-${cleared}`;
    downloads.coming(page, url, "a.csv");
    press("cancel");
    if (cleared) press("clear");
    downloads.came(page, url, url);
    expect(arrives(url).refused).toHaveBeenCalled();
    expect(downloads.underWay()).toBe(0);
  }
  downloads.coming(page, "late", "a.csv");
  press("cancel");
  const { item } = arrives(`${BLOB}-late`);
  downloads.came(page, "late", `${BLOB}-late`);
  expect(item.cancel).toHaveBeenCalled();
});
