import { expect, it, vi } from "vitest";
import type { NativeAskWindow } from "@contracts/native";
import { askCalls } from "../src/main/relay/askCalls";

// boundary: what a browser's tab asks comes over the server, so a name or path of this PC is in the answer only where the server says that
// the deployment lets it, and there is no question that answers a window.
// Rule: QAP-C36 · PCF-I20

const grant: NativeAskWindow = { id: 7, about: "Open a folder", shown: true, lines: ["May I see this folder?"], buttons: [{ name: "Open", answers: "approve" }], onAsking: ["names"], withheld: ["why"] };
const windows = { read: vi.fn(async (..._: unknown[]) => [grant]), readForAgent: vi.fn(async () => [{ about: "Open a folder", shown: true, lines: [], buttons: [] }]), mark: vi.fn(async () => "marked"), write: vi.fn(async () => "written") };

async function ask(m: object): Promise<Record<string, unknown> | null> {
  const send = vi.fn((_: object) => true);
  if (!askCalls(windows).onMessage({ type: "asks", id: "q1", ...m }, { send, isReady: () => true })) return null;
  await vi.waitFor(() => expect(send).toHaveBeenCalled());
  return send.mock.calls[0]![0] as Record<string, unknown>;
}

it("reads the windows without the names of the PC, whichever window is asked for, unless they are let go", async () => {
  const told = await ask({ what: "read", window: 7 });
  expect(windows.read).toHaveBeenCalledWith();
  expect(told).toEqual({ type: "asks_told", id: "q1", windows: [{ id: 7, about: "Open a folder", shown: true, lines: grant.lines, buttons: grant.buttons, withheld: ["why", "names"] }] });
});

it("looks into the window that is asked about where the names may go, and gives the agent they are hidden from its own reading", async () => {
  expect(await ask({ what: "read", window: 7, names: true })).toMatchObject({ windows: [{ onAsking: ["names"] }] });
  expect(windows.read).toHaveBeenLastCalledWith(7);
  windows.read.mockClear();
  expect(await ask({ what: "read", names: true, agent: true })).toMatchObject({ withoutPcNames: true, windows: [{ about: "Open a folder" }] });
  expect(windows.read).not.toHaveBeenCalled();
});

it("marks and writes, and does nothing else it is asked", async () => {
  expect(await ask({ what: "mark", window: 7, button: "Open" })).toMatchObject({ did: "marked" });
  expect(await ask({ what: "write", window: 7, text: "not now" })).toMatchObject({ did: "written" });
  expect(await ask({ what: "press", window: 7, button: "Open" })).toEqual({ type: "asks_told", id: "q1" });
  expect(await ask({ type: "prompt" })).toBeNull();
});

it("leaves out what waits further behind once the server would take no more", async () => {
  windows.read.mockResolvedValue(Array.from({ length: 9 }, (_, id) => ({ ...grant, id, lines: ["x".repeat(100_000)] })));
  const told = (await ask({ what: "read" }))!;
  expect((told["windows"] as NativeAskWindow[]).map((w) => w.id)).toEqual([0, 1, 2]);
});
