import { describe, expect, it } from "vitest";
import { DomainLink } from "../src/main/relay/domainLink";
import type { LinkPort } from "../src/main/relay/link";

// Purpose: the 작업 공간 on a `password` domain runs on the server's session over the relay link — a terminal and the files
// pane are opened by the app's own ref before the server has sent anything, their bytes are carried both ways, and what
// waits on the link ends with it.

function setup(ready = true) {
  const sent: Record<string, unknown>[] = [];
  const port: LinkPort = { send: (m) => (sent.push({ ...m }), ready), isReady: () => ready };
  const link = new DomainLink(() => null, { hostKey: async () => false, prompt: async () => null });
  link.useLink({ newest: () => port });
  const from = (m: Record<string, unknown>) => link.onMessage(m as never, port);
  return { link, sent, from, port };
}

describe("a terminal on the server's session", () => {
  it("opens by its ref with no message seen yet, carries input, output, a resize and the close", async () => {
    const { link, sent, from } = setup();
    const opening = link.openShell("acme", 120, 32);
    expect(sent).toEqual([{ type: "shell_open", domain: "acme", cols: 120, rows: 32, ref: "1" }]);
    expect(from({ type: "shell_output", shell: 7, data: "lost" })).toBe(true);
    expect(from({ type: "shell_opened", shell: 7, ref: "1" })).toBe(true);
    const sh = await opening;
    from({ type: "shell_output", shell: 7, data: "$ " });
    const out: string[] = [];
    sh.onOutput((d) => out.push(d));
    sh.write("ls\r");
    sh.resize(100, 30);
    expect(out).toEqual(["$ "]);
    let ended = "";
    sh.onExit((m) => (ended = m));
    from({ type: "shell_close", shell: 7 });
    expect(ended).not.toBe("");
    sh.write("after");
    expect(sent.slice(1)).toEqual([
      { type: "shell_input", shell: 7, data: "ls\r" },
      { type: "shell_resize", shell: 7, cols: 100, rows: 30 },
    ]);
  });

  it("says the server's refusal in its words, and refuses at once with no link", async () => {
    const { link, from } = setup();
    const opening = link.openShell("acme", 80, 24);
    from({ type: "shell_failed", reason: "no account kept", ref: "1" });
    await expect(opening).rejects.toThrow("no account kept");
    await expect(setup(false).link.openShell("acme", 80, 24)).rejects.toThrow();
  });

  it("closes a shell the server opened for an open nobody waits on", () => {
    const { sent, from } = setup();
    from({ type: "shell_opened", shell: 9, ref: "x" });
    expect(sent).toEqual([{ type: "shell_close", shell: 9 }]);
  });
});

describe("the files pane on the server's session", () => {
  it("answers each operation by its ref, and fails what waits when the server or the link ends it", async () => {
    const { link, sent, from, port } = setup();
    const opening = link.openSftp("acme");
    from({ type: "sftp_opened", sftp: 4, home: "/opt/app", ref: "1" });
    const s = await opening;
    expect(s.home).toBe("/opt/app");
    const listed = s.op({ op: "list", path: "/opt/app" });
    expect(sent.at(-1)).toEqual({ type: "sftp_op", sftp: 4, ref: "2", req: { op: "list", path: "/opt/app" } });
    from({ type: "sftp_result", sftp: 4, ref: "2", ok: true, entries: [] });
    expect(await listed).toMatchObject({ ok: true, entries: [] });

    const waiting = s.op({ op: "stat", path: "/opt/app/a" });
    link.onDown("링크가 끊겼어요.", "dropped", port);
    await expect(waiting).rejects.toThrow("링크가 끊겼어요.");
    await expect(s.op({ op: "list", path: "/" })).rejects.toThrow();
  });
});
