// A conversation's remote servers on this PC: the shell's own call kinds — a customer domain's (relay/remoteCalls.ts),
// an internal box's (relay/fleetCalls.ts) and a delivery to a customer domain, `ship_send` (relay/shipCalls.ts,
// relay/ship.ts) — its part of the relay link for a domain whose account the server keeps (relay/domainLink.ts), the rows
// it adds to the tray ("등록된 대상 지우기", "받아 둔 반입 패키지 보내기"), and what [지금 모두 중지], a sign-out and
// quitting close. The person's own 서버 work space (main/workspace: a
// terminal and files per server, forwards, transfers) opens on the same pins, certificates and host keys, and its tray
// row and the approval window's [터미널] bring a server's tab forward; a conversation's 원격 서버 picker browses on the same
// sessions (remotePicker.ts). No SSH key is kept on this PC: each connection makes a
// one-off key and asks the deployment's issuer for a short certificate (ADR d0aw9x) — where the issuer is, whose address a
// certificate must name, and which git organisation the command rules trust are the server's to say.
import type { MenuItemConstructorOptions } from "electron";
import type { CommandRulesSettings } from "@contracts/remote";
import { SSH_DOMAINS_PATH, type SshDomain, type SshDomainsResponse } from "@contracts/ssh";
import { errorText } from "../core/format";
import { KeptConnections } from "../core/keptConnections";
import { keyRouteOf } from "../core/reach";
import { dialRelay } from "../core/relayDial";
import type { RunningSet } from "../core/running";
import type { SecretSlots } from "../core/secrets";
import { checkOpen, type ServerPin } from "../core/serverPin";
import { type PinnedTarget, scrubPin } from "../core/target";
import type { PromptInput, PromptOutput } from "../shared/local";
import type { QuringApi } from "./api";
import { Certificates } from "./hosts/certificates";
import { ChangedKeys } from "./hosts/changedKeys";
import { connectChain } from "./hosts/hosts";
import { KnownHosts } from "./hosts/knownHosts";
import { StepUps } from "./hosts/stepUp";
import { openLocal } from "./localWindow";
import { showMessage } from "./message";
import { PinStore } from "./pinStore";
import { RemotePicker } from "./remotePicker";
import type { CallHandler } from "./relay/callKinds";
import { DomainLink, tcpDial } from "./relay/domainLink";
import type { CallRunner, LinkExtension, LinkSource } from "./relay/link";
import type { KeyRoutes } from "./relay/pinning";
import { fleetCalls } from "./relay/fleetCalls";
import { remoteCalls } from "./relay/remoteCalls";
import { ShipRunner } from "./relay/ship";
import { shipCalls } from "./relay/shipCalls";
import { type KeptSsh, useCertificates } from "./relay/ssh";
import type { MainWindow } from "./window";
import { Sessions } from "./workspace/sessions";
import { Workspace } from "./workspace/workspace";
import { say } from "../core/i18n";

/**
 * The console page that leaves room for 서버's work space (it calls `serverSpace.show` with the rectangle). A console with
 * no such page shows nothing there, and a tray row or an approval window's [터미널] then opens that page and nothing else.
 */
const SERVERS_PATH = "/servers";

export interface RemoteDirs {
  handler: CallHandler;
  /** A delivery to a customer domain (relay/shipCalls.ts). */
  ship: CallHandler;
  /** The same calls on an internal box of the person's own reach rows (relay/fleetCalls.ts). */
  fleet: CallHandler;
  link: LinkExtension;
  /** 서버's work space, drawn where the console's 서버 screen says (the bridge's `serverSpace`). */
  space: Workspace;
  /** A conversation's 원격 서버 picker (the bridge's `remoteDirs.pick`); `sessionId` already checked (`isSessionId`). */
  pick(sessionId: string): void;
  /** The tray's "터미널" rows: a customer domain's tab in the work space — the domains pinned here, and the server's sessions. */
  terminals(): MenuItemConstructorOptions[];
  /** The tray's "등록된 대상 지우기" rows: the domains pinned on this PC. */
  forgettable(): MenuItemConstructorOptions[];
  /** The tray's "받아 둔 반입 패키지 보내기" rows: the packages downloaded and checked here, each sent on a click. */
  packages(): MenuItemConstructorOptions[];
  /** The tray's "호스트 키가 바뀐 서버" rows: a server refused for its key, each opening the window of both fingerprints. */
  changedKeys(): MenuItemConstructorOptions[];
  /** Reads what it needs of the server after sign-in changes, and sends the delivery reports still waiting. */
  refresh(access: { relayAvailable: boolean }): Promise<void>;
  /** Connections to servers kept for conversations that a call used within `ms`. */
  keptInUse(ms: number): number;
  /** [지금 모두 중지], a sign-out, quitting: every kept connection closes. */
  closeAll(): void;
  /** A `quring://step-up` or `quring://issuer-login` address: true when it was one (taken, or refused). */
  handleUrl(url: string): boolean;
}

export function remoteDirs(d: {
  api: QuringApi;
  /** The relay link: a `password` domain's calls and the work space's sessions on the server go over it. */
  link: LinkSource & CallRunner;
  window: MainWindow;
  secrets: SecretSlots;
  /** This device's name, sent with a delivery's reports. */
  device: string;
  /** Where a running delivery is listed, so [지금 모두 중지] stops it. */
  running: RunningSet;
  refreshTray(): void;
}): RemoteDirs {
  const { api } = d;
  // A pin keeps no credential; one written before is read without it and rewritten (core/target.ts scrubPin).
  const pins = new PinStore<PinnedTarget>("targets.bin", scrubPin);
  const serverPins = new PinStore<ServerPin>("server-targets.bin");
  // One SSH connection per conversation and server, kept while the relay link is up (core/keptConnections.ts).
  const kept = new KeptConnections<KeptSsh>();

  /** `GET` {@link SSH_DOMAINS_PATH}, by name — the last answer (empty until one came). */
  let domains = new Map<string, SshDomain>();
  let domainsRead = false;
  async function refreshDomains(): Promise<void> {
    try {
      const r = await api.getJson<SshDomainsResponse | null>(SSH_DOMAINS_PATH);
      const list = Array.isArray(r?.domains) ? r.domains : [];
      domains = new Map(list.filter((x) => x && typeof x.name === "string" && x.target).map((x) => [x.name, x]));
      domainsRead = true;
      d.refreshTray();
    } catch (e) {
      console.warn("[remote] domains:", errorText(e));
    }
  }

  /** `GET /native/command-rules` — the last answer; none until one came. */
  let trustedGitOrgs: string[] = [];
  async function refreshRules(): Promise<void> {
    try {
      const r = await api.getJson<Partial<CommandRulesSettings> | null>("/native/command-rules");
      trustedGitOrgs = Array.isArray(r?.trustedGitOrgs)
        ? r.trustedGitOrgs.filter((x): x is string => typeof x === "string").map((x) => x.trim()).filter((x) => x !== "")
        : [];
    } catch (e) {
      console.warn("[remote] command rules:", errorText(e));
    }
  }

  const stepUps = new StepUps();
  const certs = new Certificates(api, stepUps);
  useCertificates(certs);
  /** A `key` domain's route is the reach declaration's, from the person's reach row in the server's answer (read first if not yet). */
  const routes: KeyRoutes = {
    routeOf: async (domain, cachedOnly) => {
      if (!domainsRead && !cachedOnly) await refreshDomains();
      if (!domainsRead) return undefined;
      return keyRouteOf(domains.get(domain)?.reach ?? null);
    },
  };
  const known = new KnownHosts();
  const changed = new ChangedKeys(known, showMessage, () => d.refreshTray());

  // A `password` domain's bytes: straight from this PC on `customer_vpn`; on `jump` this PC enters the jump VM as the person (its
  // own one-off key and certificate) and forwards — the server holds no key to it.
  const relayDial = async (domain: string, host: string, port: number) =>
    dialRelay(await routes.routeOf(domain), host, port, (h, p) => tcpDial(domain, h, p), async (jump) =>
      connectChain(domain, [jump], await certs.session(domain), known, changed),
    );
  const link = new DomainLink((domain, host, port) => checkOpen(serverPins.get(domain), domain, host, port), {
    hostKey: async (m) => {
      const r = await showMessage({
        kind: "question",
        panel: true,
        title: say("ssh.first"),
        message: say("dirs.firstBody", { domain: m.domain, host: m.host }),
        code: { label: say("hosts.fingerprint"), text: m.fingerprint },
        detail: say("dirs.pinNote"),
        buttons: [say("hosts.accept"), say("common.cancel")],
        defaultId: 1,
        cancelId: 1,
      });
      return r === 0;
    },
    prompt: (m) => {
      const input: PromptInput = {
        title: m.title || say("dirs.authTitle", { domain: m.domain }),
        instructions: say("dirs.authBody", { domain: m.domain }),
        prompts: m.prompts.map((p) => ({ prompt: p.text, echo: p.echo })),
      };
      return openLocal<PromptOutput>("prompt", input, { title: input.title, width: 460, height: 360, over: "main-if-shown" }).result;
    },
  }, relayDial);
  // The work space's terminals and files on a `password` domain are sent on the link before the server says anything.
  link.useLink(d.link);

  pins.onChange(() => d.refreshTray());
  serverPins.onChange(() => d.refreshTray());

  // 서버's work space: its tabs run on these sessions — the same pins, certificates, host keys and kept connections as the calls.
  const sessions = new Sessions({
    api,
    certs,
    known,
    changed,
    pins,
    serverPins,
    routes,
    link,
    domains: async () => {
      await refreshDomains();
      return [...domains.values()];
    },
    kept,
    keepNow: () => d.link.isReady(),
  });
  const space = new Workspace(d.window, sessions);
  const picker = new RemotePicker(api, sessions);
  // A domain's terminal (the tray, an approval window's [터미널]): its tab in 서버's work space, in the main window.
  const openTerminal = (host: string) => {
    d.window.showAt(SERVERS_PATH);
    space.focusHost(host);
  };

  const ship = new ShipRunner({ api, pins, routes, kept, window: d.window, device: d.device, running: d.running, onChange: () => d.refreshTray() });

  return {
    handler: remoteCalls({ pins, serverPins, routes, kept, link: d.link, secrets: d.secrets, trustedGitOrgs: () => trustedGitOrgs, openTerminal }),
    ship: shipCalls({ ship, serverPins, link: d.link, openTerminal }),
    fleet: fleetCalls({ api, certs, known, changed, kept, secrets: d.secrets, trustedGitOrgs: () => trustedGitOrgs }),
    link,
    space,
    pick: (sessionId) => picker.pick(sessionId),
    terminals: () => {
      const server = new Set([...domains.values()].filter((x) => x.auth === "password" && x.canConnect === true).map((x) => x.name));
      return [...new Set([...pins.domains(), ...server])]
        .sort()
        .map((host) => ({ label: server.has(host) ? say("dirs.serverAccount", { host }) : host, click: () => openTerminal(host) }));
    },
    forgettable: () =>
      [...new Set([...pins.domains(), ...serverPins.domains()])].sort().map((domain) => ({
        label: domain,
        click: () => void forgetTarget(pins, serverPins, domain).then((gone) => gone && kept.closeWhere((k) => k.kind === "key" && k.host === domain)),
      })),
    packages: () => ship.downloaded().map((p) => ({ label: p.label, click: () => void ship.sendDownloaded(p.id) })),
    changedKeys: () => changed.list().map((r) => ({ label: r.name, click: () => void changed.ask(r.key) })),
    async refresh(access): Promise<void> {
      void ship.flush();
      if (!access.relayAvailable) return;
      await refreshRules();
      await refreshDomains();
    },
    keptInUse: (ms) => kept.inUse(ms),
    closeAll: () => void kept.closeAll(),
    handleUrl: (url) => stepUps.handleUrl(url),
  };
}

/** Forgets a domain's pins here; true when the person chose to. */
async function forgetTarget(pins: PinStore<PinnedTarget>, serverPins: PinStore<ServerPin>, domain: string): Promise<boolean> {
  const r = await showMessage({
    kind: "warning",
    title: say("main.forgetTarget"),
    message: say("dirs.forget", { domain }),
    detail: say("dirs.forgetBody"),
    buttons: [say("common.delete"), say("common.cancel")],
    defaultId: 1,
    cancelId: 1,
    danger: true,
  });
  if (r !== 0) return false;
  if (pins.get(domain)) pins.forget(domain);
  if (serverPins.get(domain)) serverPins.forget(domain);
  return true;
}
