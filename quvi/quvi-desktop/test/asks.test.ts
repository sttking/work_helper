import { describe, expect, it } from "vitest";
import { Asks } from "../src/core/asks";

// invariant: the console hears that a window of the app is up only while it is, how it went once it has, and never what it
// showed or what the person typed.
// Rule: SHL-C25

const approval = {
  heading: "대화의 에이전트가 dev1에서 실행하려고 합니다",
  rows: [["디렉터리", "/srv/secret-place"], ["대화", "배포 점검"]],
  body: { label: "실행할 명령", text: "rm -rf /srv/old --token=abc", hadHidden: false },
};

describe("the windows the app asks on", () => {
  it("an approval is open until it is answered, and then told as approved", () => {
    let at = 1_000;
    const asks = new Asks(() => at);
    const id = asks.opened("approval", "실행 승인", approval);
    expect(asks.list()).toEqual({ open: [{ about: approval.heading, conversation: "배포 점검", since: 1_000 }], ended: [] });
    at = 2_000;
    asks.answered(id, { approve: true });
    asks.closed(id); // the window goes after its answer
    expect(asks.list()).toEqual({ open: [], ended: [{ about: approval.heading, conversation: "배포 점검", end: "approved", at: 2_000 }] });
  });

  it("tells a refusal, a value put in, and a window gone without an answer apart", () => {
    const asks = new Asks(() => 0);
    asks.answered(asks.opened("approval", "실행 승인", approval), { approve: false, reason: "no" });
    asks.answered(asks.opened("secret", "비밀값 넣기 — KEY", { name: "KEY" }), { value: "s3cret" });
    asks.answered(asks.opened("seal", "비밀값 넣기 — KEY", {}), { cancel: true });
    asks.closed(asks.opened("approval", "실행 승인", approval));
    expect(asks.list().ended.map((e) => e.end)).toEqual(["rejected", "answered", "closed", "closed"]);
  });

  it("never carries a command, a path, a value or a typed word", () => {
    const asks = new Asks(() => 0);
    asks.opened("approval", "실행 승인", approval);
    asks.answered(asks.opened("secret", "비밀값 넣기 — KEY", { name: "KEY", about: "for the build" }), { value: "s3cret" });
    asks.answered(asks.opened("prompt", "OTP", { prompts: [{ prompt: "code", echo: false }] }), ["123456"]);
    const told = JSON.stringify(asks.list());
    for (const kept of ["rm -rf", "token", "secret-place", "s3cret", "123456"]) expect(told).not.toContain(kept);
  });

  it("the sign-in page asks nothing", () => {
    const asks = new Asks(() => 0);
    asks.closed(asks.opened("login", "로그인", {}));
    expect(asks.list()).toEqual({ open: [], ended: [] });
  });

  it("forgets what went ten minutes ago", () => {
    let at = 0;
    const asks = new Asks(() => at);
    asks.answered(asks.opened("approval", "실행 승인", approval), { approve: true });
    at = 10 * 60_000 + 1;
    expect(asks.list().ended).toEqual([]);
  });
});
