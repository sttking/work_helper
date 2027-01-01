import { describe, expect, it } from "vitest";
import { type DirSftp, ensureShipDir } from "../src/core/shipDir";

// The directory a package is uploaded to: a domain's target directory may start with `~`, which SFTP does not expand. A
// fake SFTP that knows only the home — relative paths are under it, as on a real target — shows where the folders land.

const HOME = "/home/user1";

function fakeSftp(): DirSftp & { dirs: Set<string>; made: string[] } {
  const dirs = new Set(["/", HOME]);
  const made: string[] = [];
  const abs = (p: string) => {
    const joined = p.startsWith("/") ? p : `${HOME}/${p}`;
    const out: string[] = [];
    for (const part of joined.split("/")) {
      if (part === "" || part === ".") continue;
      if (part === "..") out.pop();
      else out.push(part);
    }
    return "/" + out.join("/");
  };
  return {
    dirs,
    made,
    stat: (p, cb) => cb(dirs.has(abs(p)) ? null : new Error("No such file")),
    mkdir: (p, cb) => {
      made.push(abs(p));
      dirs.add(abs(p));
      cb(null);
    },
    realpath: (p, cb) => (dirs.has(abs(p)) ? cb(null, abs(p)) : cb(new Error("No such file"), "")),
  };
}

describe("the directory a package goes to", () => {
  it("makes ~/rest under the home and returns the absolute path — no folder named ~", async () => {
    const s = fakeSftp();
    expect(await ensureShipDir(s, "~/qv_acme")).toBe(`${HOME}/qv_acme`);
    expect(s.made).toEqual([`${HOME}/qv_acme`]);
    expect([...s.dirs].some((d) => d.includes("~"))).toBe(false);
  });

  it("makes every missing level, and reuses what is there", async () => {
    const s = fakeSftp();
    s.dirs.add(`${HOME}/qv`);
    expect(await ensureShipDir(s, "~/qv/release/2611/")).toBe(`${HOME}/qv/release/2611`);
    expect(s.made).toEqual([`${HOME}/qv/release`, `${HOME}/qv/release/2611`]);
  });

  it("takes ~ itself as the home", async () => {
    const s = fakeSftp();
    expect(await ensureShipDir(s, "~")).toBe(HOME);
    expect(await ensureShipDir(s, "~/")).toBe(HOME);
    expect(s.made).toEqual([]);
  });

  it("leaves an absolute directory where it is", async () => {
    const s = fakeSftp();
    expect(await ensureShipDir(s, "/opt/qv/")).toBe("/opt/qv");
    expect(s.made).toEqual(["/opt", "/opt/qv"]);
    expect(await ensureShipDir(s, "/")).toBe("/");
  });

  it("says so when the target cannot resolve the folder", async () => {
    const s = fakeSftp();
    s.realpath = (_p, cb) => cb(new Error("Permission denied"), "");
    await expect(ensureShipDir(s, "~/qv")).rejects.toThrow("원격 경로: Permission denied");
  });
});
