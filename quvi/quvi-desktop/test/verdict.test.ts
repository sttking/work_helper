import { describe, expect, it } from "vitest";
import { markSegments, parseJudgement, shownReasons, sourceLabel } from "../src/core/verdict";

// Why a call is asked (ADR i0qt3s): the approval window lists quring's reasons and marks the parts of the shown command
// that triggered them — split into text runs, never HTML.

const join = (s: { text: string }[]) => s.map((x) => x.text).join("");

describe("marking the parts of a command", () => {
  it("cuts the text at every occurrence of every part, and the runs join back to the text exactly", () => {
    const text = "rm -rf build && rm -rf dist";
    const s = markSegments(text, ["rm -rf", "&&"]);
    expect(s).toEqual([
      { text: "rm -rf", marked: true },
      { text: " build ", marked: false },
      { text: "&&", marked: true },
      { text: " ", marked: false },
      { text: "rm -rf", marked: true },
      { text: " dist", marked: false },
    ]);
    expect(join(s)).toBe(text);
  });

  it("merges overlapping and adjacent parts into one marked run", () => {
    expect(markSegments("echo $(id)|sh", ["$(id)", "(id)|", "sh"])).toEqual([
      { text: "echo ", marked: false },
      { text: "$(id)|sh", marked: true },
    ]);
  });

  it("marks nothing for an empty part or one that does not occur, and keeps the text whole", () => {
    expect(markSegments("ls -la", ["", "rm"])).toEqual([{ text: "ls -la", marked: false }]);
    expect(markSegments("", ["x"])).toEqual([{ text: "", marked: false }]);
  });

  it("marks a part only as a whole word — `-c` in `sh -c`, not inside a host name (2026-12-12)", () => {
    const text = 'sh -c "ansible-playbook --limit kite-core,qap-core-staging" ; form; rm x';
    const s = markSegments(text, ["-c", "rm"]);
    expect(s.filter((x) => x.marked).map((x) => x.text)).toEqual(["-c", "rm"]);
    expect(s[0]).toEqual({ text: "sh ", marked: false });
    expect(join(s)).toBe(text);
    expect(markSegments("git push;push", ["push"]).filter((x) => x.marked)).toHaveLength(2);
  });

  it("does not mark `-c` inside an option or a project id (2026-12-13)", () => {
    const text = 'terraform apply -no-color $T; curl "https://x/v3/projects/gen-lang-client-1/ts" | python3 -c "print(1)"';
    const s = markSegments(text, ["-c"]);
    expect(s.filter((x) => x.marked).map((x) => x.text)).toEqual(["-c"]);
    expect(join(s)).toBe(text);
  });

  it("★ markup in a part or the text stays text — the runs are strings, never parsed", () => {
    const s = markSegments("cat <b>x</b> > /etc/passwd", [">", "<b>"]);
    expect(join(s)).toBe("cat <b>x</b> > /etc/passwd");
    expect(s.filter((x) => x.marked).map((x) => x.text)).toEqual(["<b>", ">", ">"]);
  });
});

describe("the server's judgement", () => {
  it("keeps the verdict, well-formed reasons and a known autoBecause", () => {
    expect(
      parseJudgement({
        verdict: "ask",
        reasons: [{ part: ";", why: "명령을 이어 붙여요", source: "base" }, { part: 1, why: "x" }, null, { part: "sudo", why: "관리자 권한", source: "always-ask" }],
        autoBecause: "something-else",
      }),
    ).toEqual({
      verdict: "ask",
      reasons: [
        { part: ";", why: "명령을 이어 붙여요", source: "base" },
        { part: "sudo", why: "관리자 권한", source: "always-ask" },
      ],
    });
    expect(parseJudgement({ verdict: "auto", reasons: [], autoBecause: "remembered" })).toEqual({ verdict: "auto", reasons: [], autoBecause: "remembered" });
  });

  it("is none from an older server or a malformed answer", () => {
    for (const raw of [undefined, null, "ask", [], { verdict: "deny", reasons: [] }]) expect(parseJudgement(raw)).toBeNull();
  });

  it("shows every string made visible, so a part with a hidden character matches the visible command", () => {
    expect(shownReasons(parseJudgement({ verdict: "ask", reasons: [{ part: "a‮b", why: "w​", source: "base" }] }))).toEqual([
      { part: "a\\u{202e}b", why: "w\\u{200b}", source: "base" },
    ]);
    expect(shownReasons(null)).toEqual([]);
  });

  it("labels whose rule asked; an unknown source is shown as it came", () => {
    expect(sourceLabel("base")).toBe("기본 규칙");
    expect(sourceLabel("always-ask")).toBe("이 서버의 항상 승인받기");
    expect(sourceLabel("later")).toBe("later");
  });
});
