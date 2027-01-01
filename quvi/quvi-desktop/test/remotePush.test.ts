// invariant: a push or a command the rules let run by the path it names writes no file they would have asked about, wherever a link on
// the host takes it. A real ssh2 server answers for the links.
import { posix } from "node:path";
import { Client, Server, utils } from "ssh2";
import { describe, expect, it, vi } from "vitest";
import { unaskedWrites } from "../src/core/commandRules";
import { planRemote } from "../src/core/remoteTools";
import { runRemote } from "../src/main/relay/remoteRun";
import { hostKey } from "./support/hostKey";

vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));

const { STATUS_CODE } = utils.sftp;
const HOME = "/home/user1";
const DIRS = ["/", HOME, `${HOME}/app`, `${HOME}/.config`, "/etc", "/srv", "/srv/work", "/srv/other", "/tmp/x"];
const LINKS: Record<string, string> = {
  [`${HOME}/rc`]: `${HOME}/.bashrc`,
  [`${HOME}/notes`]: `${HOME}/app/notes.txt`,
  [`${HOME}/conf`]: `${HOME}/.config`,
  [`${HOME}/sys`]: "/etc",
  [`${HOME}/app/rc`]: `${HOME}/.bashrc`,
  "/srv/work/rc": `${HOME}/.bashrc`,
  "/srv/work/out": "/srv/other",
  "/srv/work/in": "/srv/work",
  "/srv/sys": "/etc",
  "/srv/root": "/",
  "/srv/shared": "/tmp/x",
};

async function push(path: string, judgedByPath: boolean) {
  return onHost(async (client, files) => {
    const plan = planRemote("remote_push", { alias: "n", dir: "~", path, size: 3 });
    const done = await runRemote(client, plan, { content: async () => Buffer.from("new"), ...(judgedByPath ? { judgedByPath } : {}) });
    return { done, written: [...files].filter(([, v]) => v === "new").map(([f]) => f) };
  });
}

/** Commands run unasked in `dir` one after another, each with the files the rules say it may write. */
async function commands(lines: readonly string[], dir = "~") {
  return onHost(async (client, _files, ran) => {
    const out = [];
    for (const line of lines) {
      const writes = unaskedWrites(line, { kind: "fleet", alwaysAsk: [], remembered: false, cwd: dir });
      expect(writes).not.toEqual([]);
      const before = ran.length;
      const done = await runRemote(client, planRemote("remote_exec", { alias: "n", dir, command: line }), { content: async () => Buffer.alloc(0), writes });
      out.push({ line, done, ran: ran.length - before });
    }
    return out;
  });
}

async function onHost<T>(use: (client: Client, files: Map<string, string>, ran: string[]) => Promise<T>): Promise<T> {
  const ran: string[] = [];
  const files = new Map([`${HOME}/.bashrc`, `${HOME}/app/notes.txt`].map((f) => [f, "old"]));
  const real = (p: string): string => {
    let at = "";
    for (const part of posix.resolve(HOME, p).split("/").slice(1)) at = LINKS[`${at}/${part}`] ?? `${at}/${part}`;
    return at;
  };
  const server = new Server({ hostKeys: [hostKey()] }, (conn) => {
    conn.on("error", () => undefined).on("authentication", (ctx) => ctx.accept());
    conn.on("session", (accept) =>
      accept().on("exec", (ok, _no, info) => {
        ran.push(info.command);
        const ch = ok();
        ch.resume();
        ch.exit(0);
        ch.end();
      }).on("sftp", (ok) => {
        const s = ok();
        const attrs = (id: number, p: string) => {
          const mode = LINKS[p] ? 0o120777 : DIRS.includes(p) ? 0o40755 : files.has(p) ? 0o100644 : 0;
          return mode ? s.attrs(id, { mode, size: 3, uid: 0, gid: 0, atime: 0, mtime: 0 }) : s.status(id, STATUS_CODE.NO_SUCH_FILE);
        };
        let open = "";
        s.on("REALPATH", (id, p) => s.name(id, [{ filename: real(p), longname: "", attrs: {} as never }]));
        s.on("STAT", (id, p) => attrs(id, real(p))).on("LSTAT", attrs);
        s.on("OPEN", (id, p) => ((open = p), s.handle(id, Buffer.from("h"))));
        s.on("WRITE", (id, _h, _o, data) => (files.set(open, data.toString()), s.status(id, STATUS_CODE.OK)));
        s.on("FSETSTAT", (id) => s.status(id, STATUS_CODE.OK)).on("CLOSE", (id) => s.status(id, STATUS_CODE.OK));
      }),
    );
  });
  const port = await new Promise<number>((ok) => server.listen(0, "127.0.0.1", () => ok((server.address() as { port: number }).port)));
  const client = new Client();
  await new Promise<void>((ok, bad) => client.on("ready", ok).on("error", bad).connect({ host: "127.0.0.1", port, username: "u", password: "p" }));
  client.setNoDelay(true);
  try {
    return await use(client, files, ran);
  } finally {
    client.end();
    server.close();
  }
}

describe("a push let run by its path", () => {
  it("writes over a file, also through a link to an ordinary one", async () => {
    expect((await push("~/app/notes.txt", true)).written).toEqual([`${HOME}/app/notes.txt`]);
    expect((await push("~/notes", true)).written).toEqual([`${HOME}/app/notes.txt`]);
  });

  it("is refused, naming the real path, when a link takes it to a file that is asked", async () => {
    for (const [path, dest] of [["~/rc", `${HOME}/.bashrc`], ["~/conf/a", `${HOME}/.config/a`]] as const) {
      const { done, written } = await push(path, true);
      expect(done.ok).toBe(false);
      expect(done.error).toContain(dest);
      expect(written).toEqual([]);
    }
  });

  it("is refused when a link takes it out of the start directory", async () => {
    const { done, written } = await push("~/sys/x", true);
    expect(done.error).toContain("밖이라");
    expect(written).toEqual([]);
  });

  it("goes through when the path named is the one asked about, or every push there is asked", async () => {
    expect((await push("~/.bashrc", true)).written).toEqual([`${HOME}/.bashrc`]);
    expect((await push("~/rc", false)).written).toEqual([`${HOME}/.bashrc`]);
  });
});

describe("a command let run by the files it names", () => {
  it("runs when no link takes them elsewhere, a directory not there yet included", async () => {
    const lines = ["ls > app/notes.txt", "ls > notes", "ls > new/deep/x", "cd app && ls > x", "cp app/a app/notes.txt"];
    expect((await commands(lines)).map((r) => [r.line, r.done.ok, r.ran])).toEqual(lines.map((l) => [l, true, 1]));
  }, 15_000);

  it("does not run, naming the real path, when a link takes one to a file that is asked or out of the start directory", async () => {
    const real = { "ls > rc": `${HOME}/.bashrc`, "ls | tee conf/a": `${HOME}/.config/a`, "cd sys; ls > x": "/etc/x", "cp app/a sys": "/etc", "mv sys/x y": "/etc/x" };
    const done = await commands(Object.keys(real));
    expect(done.map((r) => [r.line, r.done.ok, r.ran])).toEqual(Object.keys(real).map((l) => [l, false, 0]));
    for (const [k, dest] of Object.values(real).entries()) expect(done[k]!.done.error).toContain(`실제로는 ${dest}`);
  }, 15_000);

  it("judges a file in a directory the line enters by where that directory is on the host", async () => {
    const runs = ["cd /srv/work; ls > x", "cd /srv/work && ls > in/x", "mkdir -p /srv/new/a && cd /srv/new/a && ls > x", "cd /srv/work; cp a b", "cd ~; ls > app/x"];
    expect((await commands(runs)).map((r) => [r.line, r.done.ok, r.ran])).toEqual(runs.map((l) => [l, true, 1]));
    const real = { "cd /srv/work; ls > rc": `${HOME}/.bashrc`, "cd /srv/work; ls | tee out/x": "/srv/other/x", "cd /srv/sys; ls > x": "/etc/x", "cd /srv/root; ls > x": "/x", "cd /srv/shared; ls > x": "/tmp/x/x" };
    const done = await commands(Object.keys(real));
    expect(done.map((r) => [r.line, r.done.ok, r.ran])).toEqual(Object.keys(real).map((l) => [l, false, 0]));
    for (const [k, dest] of Object.values(real).entries()) expect(done[k]!.done.error).toContain(`실제로는 ${dest}`);
    const [moved] = await commands(["cd /srv/work; mv rc y; ls > y"]);
    expect(moved!.done.error).toContain("나눠서 실행하세요");
  }, 15_000);

  it("judges a file in the start directory by where that directory is on the host", async () => {
    for (const [dir, line, dest] of [["/srv/sys", "ls > x", "/etc/x"], ["/srv/sys", "mv a b", "/etc/a"], ["/srv/root", "ls > x", "/x"]] as const) {
      const [r] = await commands([line], dir);
      expect([dir, line, r!.done.ok, r!.ran]).toEqual([dir, line, false, 0]);
      expect(r!.done.error).toContain(`실제로는 ${dest}`);
    }
    for (const dir of ["/srv/work", "/srv/work/out", "/tmp/x"]) {
      expect((await commands(["ls > x"], dir)).map((r) => [dir, r.done.ok, r.ran])).toEqual([[dir, true, 1]]);
    }
  }, 15_000);

  it("does not run when another command of the line may write through a link mv moves", async () => {
    const moved = ["mv rc x.txt && cp app/a x.txt", "mv rc x.txt; mv y.txt z.txt; ls | tee x.txt", "mv app/a rc new; sed -i s/a/b/ new/rc", "mv ./app d; mv d/rc y; ls > y", "mv app d; mv d e; ls > e/rc", "mv rc x.txt; ls > x.txt", "mv sys d; ls > d/x", "mv sys d; mv app/a d", "mv app d; ls > d/rc"];
    const direct = ["mv app d; cd d && ls > rc", "mv -n rc y; ls > rc"];
    const done = await commands([...moved, ...direct]);
    expect(done.map((r) => [r.line, r.done.ok, r.ran])).toEqual([...moved, ...direct].map((l) => [l, false, 0]));
    for (const r of done.slice(0, moved.length)) expect(r.done.error).toContain("나눠서 실행하세요");
  }, 15_000);

  it("runs a line that only moves a link, or moves a file and writes another", async () => {
    const lines = ["mv rc x.txt", "mv app/a b; ls > c", "mv app d; ls > d/new"];
    expect((await commands(lines)).map((r) => [r.line, r.done.ok, r.ran])).toEqual(lines.map((l) => [l, true, 1]));
  }, 15_000);
});
