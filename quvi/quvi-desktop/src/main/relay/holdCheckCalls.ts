// The shell's own call kind for the check of the operating system's hold on this PC, `pc_hold_check` (PCF-C7,
// main/pcFiles/holdCheck.ts). Always asked in the approval window and never remembered; the call carries no path and no
// command, so all of what runs is the app's own.
import { app } from "electron";
import { join } from "node:path";
import type { CommandJudgement } from "@contracts/remote";
import { approvalRows, HOLD_CHECK_CAP, HOLD_CHECK_TOOL, ONEDRIVE_OPTION } from "../../core/pcHoldCheck";
import { visible } from "../../core/visible";
import { checkHold, holdHelper, holdHelperIn } from "../pcFiles/holdCheck";
import { type CallHandler, Refused } from "./callKinds";
import { dateTime, say } from "../../core/i18n";

const helperDir = (): string => join(process.resourcesPath, "hold");

/** `dir`: where the helper's programs are; the tests give their own. */
export function holdCheckCalls(dir = helperDir()): CallHandler {
  return {
    judge: (): CommandJudgement => ({ verdict: "ask", reasons: [] }),
    rememberable: () => null,
    // Said only where the check can run: the first of a person's apps to take a call decides it, so a Mac that listed it would
    // refuse it for their Windows PC too.
    caps: process.platform === "win32" && holdHelperIn(dir) ? [HOLD_CHECK_CAP] : [],
    // Whether what it made is gone is told after a stop too.
    reportsStopped: true,
    claims: (c) => c.tool === HOLD_CHECK_TOOL,

    prepare: async (c) => {
      if (process.platform !== "win32") throw new Refused(say("hold.windowsOnly"));
      if (!holdHelperIn(dir)) throw new Refused(say("hold.noProgram"));
      return {
        approval: {
          heading: say("hold.askHeading"),
          rows: [...approvalRows(), [say("common.conversation"), visible(c.conversation?.title ?? "")], [say("common.expires"), dateTime(c.expiresAt)]],
          accept: say("hold.askAccept"),
          reject: say("common.decline"),
          terminal: false,
          option: ONEDRIVE_OPTION(),
          note: say("hold.askNote"),
        },
        label: say("hold.title"),
        detached: true,
      };
    },

    run: async (_c, _p, ctx) => {
      const helper = holdHelper(dir, (stop) => ctx.onCancel(stop));
      const report = await checkHold(helper, { oneDrive: ctx.option, stopped: () => ctx.cancelled });
      return { ok: true, exitCode: 0, stdout: JSON.stringify({ app: app.getVersion(), ...report }, null, 1) };
    },
  };
}
