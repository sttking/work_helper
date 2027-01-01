// The network through the PC on this device (ADR o4wn7s §2 (4)–(5)): what core/pcNet.ts `pcNetDialer` needs of the app —
// the approvals kept on this PC (`net-approvals.bin`, the encrypted pin store), the PC's own ranges from its interfaces
// (and, on Windows, the adapters' descriptions), name resolution on the PC, the approval window, and a TCP connection
// straight from this PC. The addresses a manager registered per domain and the per-MCP pins of an older app
// (`net-targets.bin`, `mcp-targets.bin`) are not read (ADR o4wn7s §2 (8)).
import { execFile } from "node:child_process";
import dns from "node:dns";
import net from "node:net";
import os from "node:os";
import type { Duplex } from "node:stream";
import type { NetOpenTag } from "@contracts/remote";
import { approvalTitle, isIpLiteral, type LanView, lanView, type NetApproval, netApprovalInput, normalizeHost, pcNetDialer } from "../../core/pcNet";
import type { ApprovalOutput } from "../../shared/local";
import { openLocal } from "../localWindow";
import type { PinStore } from "../pinStore";

/** The addresses `host` resolves to on this PC (an IP literal is itself). */
async function addressesOf(host: string): Promise<string[]> {
  const h = normalizeHost(host);
  if (isIpLiteral(h)) return [h.replace(/%.*$/, "")];
  const all = await dns.promises.lookup(h, { all: true, verbatim: true });
  return all.map((a) => a.address);
}

function connectTo(address: string, port: number): Promise<Duplex> {
  return new Promise((resolve, reject) => {
    const sock = net.connect({ host: address, port });
    sock.once("connect", () => {
      sock.off("error", reject);
      resolve(sock);
    });
    sock.once("error", reject);
  });
}

/**
 * Windows adapters' descriptions by name (`Get-NetAdapter`): a TAP, WireGuard or VPN adapter is often named `이더넷 2`,
 * and only its description says it is a tunnel (core/pcNet.ts `isTunnel`). Read again whenever an interface appears that
 * was not there at the last read; elsewhere, and when it cannot be read, nothing — the interface then counts as LAN.
 */
export class AdapterDescriptions {
  private map: Record<string, string> = {};
  private readonly seen = new Set<string>();
  private reading: Promise<void> | null = null;

  async for(names: string[]): Promise<Record<string, string>> {
    if (process.platform !== "win32") return {};
    if (names.some((n) => !this.seen.has(n))) {
      this.reading ??= this.read().finally(() => (this.reading = null));
      await this.reading;
      for (const n of names) this.seen.add(n);
    }
    return this.map;
  }

  private read(): Promise<void> {
    // UTF-8 out, so a Korean adapter name matches os.networkInterfaces()'s.
    const script =
      "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; Get-NetAdapter -IncludeHidden | ForEach-Object { $_.Name + \"`t\" + $_.InterfaceDescription }";
    return new Promise((resolve) => {
      // The timeout is a bound on a stuck PowerShell, not a policy: without an answer every adapter counts as LAN.
      execFile("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command", script], { timeout: 15_000, windowsHide: true, encoding: "utf8" }, (err, stdout) => {
        if (err) {
          console.warn("[net] adapter descriptions:", err.message);
          return resolve();
        }
        const map: Record<string, string> = {};
        for (const line of stdout.split(/\r?\n/)) {
          const tab = line.indexOf("\t");
          if (tab > 0) map[line.slice(0, tab)] = line.slice(tab + 1).trim();
        }
        this.map = map;
        resolve();
      });
    });
  }
}

/** The PC's own ranges now. */
async function currentLan(descriptions: AdapterDescriptions): Promise<LanView> {
  const ifaces = os.networkInterfaces();
  return lanView(ifaces, await descriptions.for(Object.keys(ifaces)));
}

/** The approval: the app's own panel, beside the console. */
async function askApproval(tag: NetOpenTag, host: string, port: number, addresses: string[]): Promise<boolean> {
  const h = openLocal<ApprovalOutput>("approval", netApprovalInput(tag, host, port, addresses), {
    title: approvalTitle(tag),
    over: "panel",
  });
  const out = await h.result;
  return out?.approve === true;
}

/** The dialer the relay link opens `net` channels with. */
export function netDialer(approvals: PinStore<NetApproval>): (tag: NetOpenTag, host: string, port: number) => Promise<Duplex> {
  const adapters = new AdapterDescriptions();
  return pcNetDialer<Duplex>({ approvals, lan: () => currentLan(adapters), resolve: addressesOf, ask: askApproval, connect: connectTo });
}
