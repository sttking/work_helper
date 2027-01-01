import { describe, expect, it } from "vitest";
import {
  attachRefusal,
  childDir,
  crumbs,
  defaultAlias,
  describeCandidate,
  isSessionId,
  parentDir,
  parseCandidates,
  parseDirsState,
  refusalOf,
} from "../src/core/remotePicker";

// The app's own 원격 서버 picker: the page passes a conversation id only; the app reads the candidates
// (`GET /api/remote-candidates`) and the conversation's aliases, checks the choice and posts `{alias, host, dir}` — no mode.

const usable = { host: "acme-web", kind: "customer" as const, tier: null, route: "customer_vpn", usable: true, reason: null, account: "deploy", defaultDir: "/srv/app" };

describe("the conversation id the console passes", () => {
  it("is a short string of letters, digits and ._:- — quring's c-<uuid> and a new conversation's too", () => {
    for (const ok of ["123", "abc-DEF_1.2:3", "a".repeat(128), "conv-0123456789ab", "c-3f2504e0-4f89-11d3-9a0c-0305e82c3301"]) expect(isSessionId(ok), ok).toBe(true);
    for (const bad of ["", "a".repeat(129), "a/b", "a b", "../x", "a?b", 12, null, undefined, {}]) expect(isSessionId(bad), String(bad)).toBe(false);
  });
});

describe("quring's answer", () => {
  it("keeps well-formed candidates with their account and tier", () => {
    const c = parseCandidates({
      candidates: [
        usable,
        { host: "", kind: "fleet" },
        { host: "x", kind: "other" },
        { host: "box1", kind: "fleet", usable: false, reason: "꺼짐", tier: 2, account: "user1", writeAllowed: true },
        { host: "cp", kind: "fleet", usable: true, tier: 1, account: 7 },
      ],
    });
    expect(c.map((x) => x.host)).toEqual(["acme-web", "box1", "cp"]);
    expect(c[1]).toEqual({ host: "box1", kind: "fleet", tier: 2, route: "", usable: false, reason: "꺼짐", account: "user1", defaultDir: null });
    expect(c[2]!.account).toBeNull();
    expect(parseCandidates(null)).toEqual([]);
    expect(parseCandidates({ candidates: null })).toEqual([]);
    // A bare list is not quring's answer.
    expect(parseCandidates([usable])).toEqual([]);
  });

  it("reads the conversation's aliases and whether the app is linked; anything malformed is none", () => {
    expect(parseDirsState({ maker: true, linked: true, device: "pc", dirs: [{ alias: "web" }, { alias: 3 }], candidates: [usable], recent: [] })).toEqual({
      linked: true,
      aliases: ["web"],
    });
    expect(parseDirsState(null)).toEqual({ linked: false, aliases: [] });
    expect(parseDirsState([1, 2])).toEqual({ linked: false, aliases: [] });
  });

  it("describes a candidate by the account it logs in as and its tier — an internal box with no tier as Tier-1", () => {
    expect(describeCandidate({ kind: "fleet", tier: 2, account: "user1" })).toEqual({ account: "내 계정 user1", tier: "Tier-2" });
    expect(describeCandidate({ kind: "fleet", tier: 1, account: "user1" }).tier).toMatch(/^Tier-1 — /);
    expect(describeCandidate({ kind: "fleet", tier: null, account: "user1" }).tier).toMatch(/^Tier-1 \(tier 미선언\)/);
    expect(describeCandidate({ kind: "customer", tier: null, account: "deploy" })).toEqual({ account: "계정 deploy", tier: null });
    expect(describeCandidate({ kind: "customer", tier: null, account: null }).account).toMatch(/처음 쓸 때/);
  });

  it("gives the person quring's words on refusal", () => {
    expect(refusalOf({ ok: false, reason: "이미 있어요" }, 400)).toBe("이미 있어요");
    expect(refusalOf({ ok: false, refused: "앱이 연결되지 않았어요" }, 200)).toBe("앱이 연결되지 않았어요");
    expect(refusalOf(null, 500)).toMatch(/HTTP 500/);
  });
});

describe("the alias offered first", () => {
  it("is the host made into an alias, and differs from the ones taken", () => {
    expect(defaultAlias("acme-web")).toBe("acme-web");
    expect(defaultAlias("Q_Acme.Box")).toBe("q-acme-box");
    expect(defaultAlias("--x--")).toBe("x");
    expect(defaultAlias("a".repeat(40))).toBe("a".repeat(32));
    expect(defaultAlias("acme-web", ["acme-web"])).toBe("acme-web-2");
    expect(defaultAlias("acme-web", ["acme-web", "acme-web-2"])).toBe("acme-web-3");
    expect(defaultAlias("a".repeat(40), ["a".repeat(32)])).toBe("a".repeat(30) + "-2");
    expect(defaultAlias("한글")).toBe("");
  });
});

describe("browsing directories", () => {
  it("draws breadcrumbs and finds the parent", () => {
    expect(crumbs("/")).toEqual([{ name: "/", path: "/" }]);
    expect(crumbs("/srv/app/")).toEqual([
      { name: "/", path: "/" },
      { name: "srv", path: "/srv" },
      { name: "app", path: "/srv/app" },
    ]);
    expect(parentDir("/srv/app")).toBe("/srv");
    expect(parentDir("/srv")).toBe("/");
    expect(parentDir("/")).toBeNull();
    expect(parentDir("/a/../b")).toBe("/");
  });

  it("goes into a child by one plain name only", () => {
    expect(childDir("/srv", "app")).toBe("/srv/app");
    expect(childDir("/", "srv")).toBe("/srv");
    for (const bad of ["", ".", "..", "a/b", "a\nb"]) expect(() => childDir("/srv", bad), bad).toThrow();
  });
});

describe("posting the choice", () => {
  const input = { alias: "web", host: "acme-web", dir: "/srv/app" };

  it("posts a usable host, a good alias not yet taken, an absolute directory", () => {
    expect(attachRefusal(input, usable, [])).toBeNull();
  });

  it("★ refuses every malformed choice", () => {
    expect(attachRefusal(input, undefined, [])).not.toBeNull();
    expect(attachRefusal(input, { ...usable, usable: false, reason: "관리자가 이 서버를 꺼 두었어요" }, [])).toBe("관리자가 이 서버를 꺼 두었어요");
    expect(attachRefusal({ ...input, alias: "Web" }, usable, [])).not.toBeNull();
    expect(attachRefusal({ ...input, alias: "-x" }, usable, [])).not.toBeNull();
    expect(attachRefusal(input, usable, ["web"])).toMatch(/이미/);
    expect(attachRefusal({ ...input, dir: "" }, usable, [])).not.toBeNull();
    expect(attachRefusal({ ...input, dir: "srv" }, usable, [])).not.toBeNull();
  });
});
