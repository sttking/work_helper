// What this app tells the server it can do when it reads its waiting relay calls (contracts/src/remote.ts
// `SHELL_RELAY_CAPS`): open the network through the PC, keep a conversation's secret slots (`secret_request` —
// core/secrets.ts), seal a write card's value (`seal_request` — core/seal.ts), and run a remote server's calls
// (`remote_*` — main/relay/remoteCalls.ts). A call kind adds its own capability (main/relay/callKinds.ts `caps`): the
// shell's delivery kind `ship` (main/relay/shipCalls.ts), and any an extension registers.
// An app without the header is not listed those calls — an older app would run a call without its values or its question.
import { RELAY_CAPS_HEADER, SHELL_RELAY_CAPS } from "@contracts/remote";

/** The headers of `GET /relay/pending`. */
export function pendingHeaders(extra: readonly string[] = []): Record<string, string> {
  return { [RELAY_CAPS_HEADER]: [...new Set([...SHELL_RELAY_CAPS, ...extra])].join(",") };
}
