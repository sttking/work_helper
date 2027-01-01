// One run of the helper (hold/src/bin/hands.rs) and what is said between it and the app meanwhile.
import { spawn } from "node:child_process";
import { errorText } from "../../core/format";
import { askedPaths } from "../../core/pcControl";

/** Longer than any request can take: steps wait at most five seconds each, and are twenty at most. */
const RUN_MS = 180_000;
/** Told to stop, the helper lets go of what it holds; one that does not end by then is ended. */
const END_MS = 1_500;

/**
 * Runs the helper on one request. Its input stays open: closing it is how it is stopped, by us or by the app's own end. What it
 * asks meanwhile is answered there; one that is not told takes the place for closed.
 */
export function runHands(exe: string, line: string, stopped: (stop: () => void) => void, closed: (paths: readonly string[]) => Promise<boolean[]>): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    const child = spawn(exe, [], { windowsHide: true, stdio: ["pipe", "pipe", "ignore"] });
    const out: Buffer[] = [];
    let answering = false;
    let kill: ReturnType<typeof setTimeout> | undefined;
    const stop = (): void => {
      child.stdin.end();
      kill ??= setTimeout(() => child.kill(), END_MS);
    };
    const late = setTimeout(stop, RUN_MS);
    const judge = ({ no, paths }: { no: unknown; paths: readonly string[] }): void =>
      void closed(paths)
        .catch((e: unknown) => {
          console.warn("[pc-control] whether a window shows a blocked place was not told:", errorText(e));
          return [];
        })
        .then((said) => child.stdin.writable && child.stdin.write(`${JSON.stringify({ no, closed: said })}\n`));
    child.stdout.on("data", (b: Buffer) => {
      out.push(b);
      while (!answering) {
        const all = Buffer.concat(out.splice(0));
        const end = all.indexOf(10);
        out.push(all);
        if (end < 0) return;
        const asked = askedPaths(all.subarray(0, end));
        if (asked === null) answering = true;
        else {
          out.splice(0, 1, all.subarray(end + 1));
          judge(asked);
        }
      }
    });
    child.stdin.on("error", () => undefined);
    child.on("error", (e) => {
      clearTimeout(late);
      reject(e);
    });
    child.on("close", () => {
      clearTimeout(late);
      clearTimeout(kill);
      resolve(Buffer.concat(out));
    });
    child.stdin.write(`${line}\n`);
    stopped(stop);
  });
}
