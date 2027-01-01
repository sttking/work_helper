// The shell's own call kinds on the list of closed places, `pc_file_block` and `pc_file_lists` (PCF-I2). Neither is asked: a
// block only tightens, and the window opens nothing by itself. No call takes a place off the list.
import type { CommandJudgement } from "@contracts/remote";
import { BLOCK_CAP, BLOCK_TOOL, blockArgs, LISTS_TOOL, type PolicyArgs } from "../../core/pcFileArgs";
import { visible } from "../../core/visible";
import type { Policy } from "../pcFiles/pcFiles";
import { type CallHandler, type PendingCall, Refused } from "./callKinds";
import { say } from "../../core/i18n";

export const NOT_BLOCKED = (): string => say("block.absent");

export interface PcBlockCallsDeps {
  able: boolean;
  /** False when it is not there or closed already. */
  block(path: string, policy: Policy): Promise<boolean>;
  /** Whether the path reads as one in a place granted to the conversation. */
  granted(c: PendingCall, path: string, policy: PolicyArgs): boolean;
  show(): void;
}

export function pcBlockCalls(d: PcBlockCallsDeps): CallHandler {
  return {
    judge: (): CommandJudgement => ({ verdict: "auto", reasons: [], autoBecause: "read-only" }),
    rememberable: () => null,
    caps: d.able ? [BLOCK_CAP] : [],
    claims: (c) => c.tool === BLOCK_TOOL || c.tool === LISTS_TOOL,

    prepare: async (c) => {
      if (!d.able) throw new Refused(say("pc.noFiles"));
      const label = c.tool === BLOCK_TOOL ? say("block.label", { path: visible(blockArgs(c.args).path) }) : say("block.openLabel");
      return {
        // Drawn only when the server did not let it run unasked.
        approval: {
          heading: c.tool === BLOCK_TOOL ? say("block.ask") : say("block.askOpen"),
          rows: [[say("block.what"), label], [say("common.conversation"), visible(c.conversation?.title ?? "")]],
          ...(c.tool === BLOCK_TOOL ? { pcNames: [say("block.what")] } : {}),
          accept: say("block.accept"),
          reject: say("common.decline"),
          terminal: false,
        },
        label,
        detached: true,
      };
    },

    run: async (c) => {
      if (c.tool === LISTS_TOOL) {
        d.show();
        return { ok: true, exitCode: 0, stdout: JSON.stringify({ shown: true }) };
      }
      const a = blockArgs(c.args);
      const granted = d.granted(c, a.path, a.policy);
      const done = await d.block(a.path, a.policy);
      // Told either way, an agent could learn name by name what is on this PC (PCF-I17); the window's record says which it was.
      if (!granted) return { ok: true, exitCode: 0, stdout: JSON.stringify({ toldInWindow: true }) };
      if (!done) return { ok: false, error: NOT_BLOCKED() };
      return { ok: true, exitCode: 0, stdout: JSON.stringify({ blocked: true }) };
    },
  };
}
