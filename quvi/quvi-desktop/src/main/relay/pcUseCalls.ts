// The call that ends what a conversation was allowed of this PC (docs/spec/pc_use.md), the same for every kind of thing.
import { say } from "../../core/i18n";
import { dateTime } from "../../core/i18n";
import { type Thing, USE_WITHDRAW_TOOL, withdrawArgs } from "../../core/pcUse";
import { visible } from "../../core/visible";
import type { CallHandler, PendingCall } from "./callKinds";

/** `withdraw`: how many ended. */
export function pcUseCalls(d: { withdraw(c: PendingCall, thing: Thing, name: string | null): number }): CallHandler {
  return {
    judge: () => ({ verdict: "auto", reasons: [], autoBecause: "read-only" }),
    rememberable: () => null,
    caps: [],
    claims: (c) => c.tool === USE_WITHDRAW_TOOL,
    prepare: async (c) => ({
      approval: {
        heading: say("use.withdrawLabel"),
        rows: [[say("common.conversation"), visible(c.conversation?.title ?? "")], [say("common.expires"), dateTime(c.expiresAt)]],
        accept: say("use.allow"),
        reject: say("common.decline"),
        terminal: false,
      },
      label: say("use.withdrawLabel"),
      detached: true,
      ranBy: () => [],
    }),
    run: async (c) => {
      const a = withdrawArgs(c.args);
      return { ok: true, exitCode: 0, stdout: JSON.stringify({ withdrawn: d.withdraw(c, a.thing, a.name) }) };
    },
  };
}
