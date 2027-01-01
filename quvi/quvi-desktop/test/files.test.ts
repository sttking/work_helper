import { describe, expect, it } from "vitest";
import { entryOf, resolveRemote, sortEntries } from "../src/core/files";
import { parseSessionMessage } from "../src/core/domainMessages";

// Purpose (ADR k5ws2e): the files pane's paths and listing, and the server's messages for a `password` domain's files and
// terminals — read as they came, a malformed one dropped rather than guessed at.
const parse = (text: string) => parseSessionMessage(JSON.parse(text));

describe("the files pane's paths", () => {
  it("takes an absolute path normalized and a relative one under the first directory; never an empty or control one", () => {
    expect(resolveRemote("/opt/app", "/etc/../var/log")).toBe("/var/log");
    expect(resolveRemote("/opt/app", "sub/a.txt")).toBe("/opt/app/sub/a.txt");
    expect(resolveRemote("home/me", "x")).toBe("/home/me/x");
    expect(() => resolveRemote("/", "")).toThrow();
    expect(() => resolveRemote("/", "a\nb")).toThrow();
  });
  it("lists directories first, by name, without . and ..", () => {
    const st = (dir: boolean) => ({ size: 3, mtime: 9, isDirectory: () => dir, isFile: () => !dir, isSymbolicLink: () => false });
    const list = sortEntries([entryOf({ filename: "b", attrs: st(false) }), entryOf({ filename: "z", attrs: st(true) }), entryOf({ filename: "..", attrs: st(true) }), entryOf({ filename: "a", attrs: st(false) })]);
    expect(list.map((e) => `${e.kind}:${e.name}`)).toEqual(["dir:z", "file:a", "file:b"]);
  });
});

describe("the server's sftp messages", () => {
  it("reads opened, failed, result and close; drops a malformed entry", () => {
    expect(parse('{"type":"sftp_opened","sftp":2,"home":"/opt/app","ref":"o"}')).toEqual({ type: "sftp_opened", sftp: 2, home: "/opt/app", ref: "o" });
    expect(parse('{"type":"sftp_failed","reason":"no","ref":"o"}')).toEqual({ type: "sftp_failed", reason: "no", ref: "o" });
    const r = parse(
      JSON.stringify({ type: "sftp_result", sftp: 2, ref: "r", ok: true, entries: [{ name: "a", kind: "file", size: 1, mtime: 2 }, { name: "../x", kind: "file", size: 1, mtime: 2 }, { name: "b", kind: "socket", size: 1, mtime: 2 }] }),
    );
    expect(r).toEqual({ type: "sftp_result", sftp: 2, ref: "r", ok: true, entries: [{ name: "a", kind: "file", size: 1, mtime: 2 }] });
    expect(parse('{"type":"sftp_result","sftp":2,"ref":"r","ok":true,"data":"YQ==","eof":false,"handle":4}')).toEqual({ type: "sftp_result", sftp: 2, ref: "r", ok: true, data: "YQ==", eof: false, handle: 4 });
    expect(parse('{"type":"sftp_result","sftp":2,"ok":true}')).toBeNull();
    expect(parse('{"type":"sftp_close","sftp":2}')).toEqual({ type: "sftp_close", sftp: 2 });
  });

  it("keeps a stat's entry and its missing — a download or a resumed upload needs them", () => {
    expect(parse('{"type":"sftp_result","sftp":2,"ref":"s","ok":true,"entry":{"name":"a.tgz","kind":"file","size":9,"mtime":1,"mode":420}}')).toEqual({
      type: "sftp_result", sftp: 2, ref: "s", ok: true, entry: { name: "a.tgz", kind: "file", size: 9, mtime: 1, mode: 0o644 },
    });
    expect(parse('{"type":"sftp_result","sftp":2,"ref":"s","ok":true,"missing":true}')).toEqual({ type: "sftp_result", sftp: 2, ref: "s", ok: true, missing: true });
    expect(parse('{"type":"sftp_result","sftp":2,"ref":"s","ok":true,"entry":{"name":"a/b","kind":"file","size":9,"mtime":1}}')).toEqual({ type: "sftp_result", sftp: 2, ref: "s", ok: true });
  });
});

describe("the server's terminal messages", () => {
  it("reads opened, failed, output and close; drops one without its shell", () => {
    expect(parse('{"type":"shell_opened","shell":3,"ref":"1"}')).toEqual({ type: "shell_opened", shell: 3, ref: "1" });
    expect(parse('{"type":"shell_failed","reason":"no account"}')).toEqual({ type: "shell_failed", reason: "no account" });
    expect(parse('{"type":"shell_output","shell":3,"data":"$ "}')).toEqual({ type: "shell_output", shell: 3, data: "$ " });
    expect(parse('{"type":"shell_close","shell":3}')).toEqual({ type: "shell_close", shell: 3 });
    expect(parse('{"type":"shell_output","shell":"3","data":"$ "}')).toBeNull();
    expect(parse('{"type":"hostkey_confirm","id":"h","domain":"d","host":"h","fingerprint":"f"}')).toBeNull();
  });
});
