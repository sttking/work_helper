import { describe, expect, it } from "vitest";
import type { NetOpenTag } from "@contracts/remote";
import {
  approvalKey,
  approvalLabel,
  approvalTitle,
  hostPortRefusal,
  isIpLiteral,
  isTunnel,
  type InterfaceAddress,
  lanView,
  type NetApproval,
  netApprovalInput,
  NetRefused,
  netRefusal,
  netTagRefusal,
  OnceByKey,
  parseIPv4,
  parseIPv6,
  pcNetDialer,
  prefixOf,
} from "../src/core/pcNet";

// The network through the PC (ADR o4wn7s): never the company VPN, this PC itself, link-local, a subnet of the PC's own
// non-tunnel interfaces or a public address — whatever quring says and with no window; a tunnel's subnet (a customer VPN) is opened;
// anything the heuristic does not know is LAN; otherwise only a host:port the person approved for that conversation.
// Rule: SBX-I14

const NONE = { own: [], lan: [] };

describe("the addresses this PC never opens, whatever its interfaces", () => {
  it("★ refuses the company VPN, loopback, the unspecified address and link-local, in every form", () => {
    for (const a of [
      "100.64.0.1", "100.100.100.100", "100.127.255.254",
      "127.0.0.1", "127.8.9.10",
      "0.0.0.0", "0.1.2.3",
      "169.254.169.254", "169.254.0.1",
      "::", "::1", "[::1]",
      "fe80::1", "fe80::1%eth0", "febf::1",
      "::ffff:127.0.0.1", "::ffff:100.64.0.1", "::ffff:7f00:1", "::ffff:169.254.1.1",
      "fd7a:115c:a1e0::1", "fd7a:115c:a1e0:ffff::1",
    ]) {
      expect(netRefusal(a, NONE), a).not.toBeNull();
    }
    expect(netRefusal("100.64.0.1", NONE)).toMatch(/회사 VPN/);
    expect(netRefusal("fd7a:115c:a1e0::1", NONE)).toMatch(/회사 VPN/);
  });

  it("opens the private ranges that are not the PC's own", () => {
    for (const a of [
      "10.0.0.1", "10.255.255.255", "192.168.10.5", "172.16.0.1", "172.31.255.255",
      "fc00::1", "fd00::1", "fd7a:115c:a1e1::1", "::ffff:10.1.2.3",
    ]) {
      expect(netRefusal(a, NONE), a).toBeNull();
    }
  });

  it("★ refuses a public address, in every form and at the edges of the private and refused ranges", () => {
    for (const a of [
      "8.8.8.8", "1.0.0.0", "9.255.255.255", "11.0.0.0", "172.15.255.255", "172.32.0.0", "192.167.255.255", "192.169.0.0",
      "100.63.255.255", "100.128.0.0", "169.255.0.1",
      "2606:4700::1", "2001:db8::1", "::ffff:8.8.8.8", "fec0::1",
    ]) {
      expect(netRefusal(a, NONE), a).toMatch(/공인 주소/);
    }
  });

  it("refuses anything that is not an IP literal — a name is checked by what it resolves to", () => {
    expect(netRefusal("localhost", NONE)).not.toBeNull();
    expect(netRefusal("api.customer.example", NONE)).not.toBeNull();
    expect(netRefusal("010.0.0.1", NONE)).not.toBeNull();
    expect(isIpLiteral("10.0.0.1")).toBe(true);
    expect(isIpLiteral("[2001:db8::1]")).toBe(true);
    expect(isIpLiteral("api.customer.example")).toBe(false);
  });

  it("parses dotted quads strictly, IPv6 in its forms, and netmasks", () => {
    expect(parseIPv4("1.2.3.4")).toBe(0x01020304);
    expect(parseIPv4("1.2.3")).toBeNull();
    expect(parseIPv4("01.2.3.4")).toBeNull();
    expect(parseIPv6("::ffff:1.2.3.4")).toEqual([0, 0, 0, 0, 0, 0xffff, 0x0102, 0x0304]);
    expect(parseIPv6("1::2::3")).toBeNull();
    expect(prefixOf("255.255.255.0")).toBe(24);
    expect(prefixOf("255.255.255.255")).toBe(32);
    expect(prefixOf("0.0.0.0")).toBe(0);
    expect(prefixOf("ffff:ffff:ffff:ffff::")).toBe(64);
    expect(prefixOf("255.0.255.0")).toBeNull();
  });
});

const lanIf = (address: string, netmask: string, cidr: string | null = null): InterfaceAddress => ({ address, netmask, internal: false, cidr });

describe("the PC's own interfaces", () => {
  const ifaces: Record<string, InterfaceAddress[]> = {
    lo0: [{ address: "127.0.0.1", netmask: "255.0.0.0", internal: true, cidr: "127.0.0.1/8" }],
    en0: [lanIf("192.168.1.23", "255.255.255.0", "192.168.1.23/24"), lanIf("2001:db8:1:2::23", "ffff:ffff:ffff:ffff::", "2001:db8:1:2::23/64")],
    utun4: [lanIf("10.8.0.6", "255.255.255.0", "10.8.0.6/24")],
    "이더넷 2": [lanIf("172.20.0.9", "255.255.0.0")],
    docker0: [lanIf("172.17.0.1", "255.255.0.0", "172.17.0.1/16")],
  };

  it("★ refuses a subnet of a non-tunnel interface — the LAN, a docker bridge — and its own addresses on every interface", () => {
    const v = lanView(ifaces);
    for (const a of ["192.168.1.1", "192.168.1.254", "::ffff:192.168.1.7", "2001:db8:1:2::99", "172.17.0.2", "10.8.0.6", "172.20.5.5"]) {
      expect(netRefusal(a, v), a).not.toBeNull();
    }
    expect(netRefusal("192.168.1.1", v)).toMatch(/en0/);
    expect(netRefusal("10.8.0.6", v)).toMatch(/이 PC 자신/);
  });

  it("opens a tunnel's subnet (a customer VPN), and what is on no interface", () => {
    const v = lanView(ifaces);
    for (const a of ["10.8.0.1", "10.8.0.200", "192.168.2.1", "fd00:1:3::1"]) expect(netRefusal(a, v), a).toBeNull();
  });

  it("★ reads a Windows adapter as a tunnel by its description; without one it is LAN and refused", () => {
    expect(netRefusal("172.20.5.5", lanView(ifaces))).not.toBeNull();
    const v = lanView(ifaces, { "이더넷 2": "TAP-Windows Adapter V9" });
    expect(netRefusal("172.20.5.5", v)).toBeNull();
    expect(netRefusal("172.20.0.9", v)).not.toBeNull();
  });

  it("fails closed on an interface address with no usable prefix: its whole family is refused", () => {
    const v = lanView({ eth0: [lanIf("192.168.5.5", "255.0.255.0")] });
    expect(netRefusal("10.1.2.3", v)).toMatch(/eth0/);
    expect(netRefusal("fd00::1", v)).toBeNull();
  });

  it("knows tunnels by name and description, and nothing else", () => {
    for (const n of ["utun0", "utun12", "tun0", "tap0", "ppp0", "wg0", "tailscale0", "Tailscale", "ipsec0", "gpd0", "cscotun0", "zt7nnig26", "nordlynx", "OpenVPN Wintun", "WireGuard Tunnel", "Customer VPN"]) {
      expect(isTunnel(n), n).toBe(true);
    }
    for (const d of ["TAP-Windows Adapter V9", "Wintun Userspace Tunnel", "WireGuard Tunnel", "Cisco AnyConnect Secure Mobility Client Virtual Miniport Adapter for Windows x64", "PANGP Virtual Ethernet Adapter Secure", "Fortinet SSL VPN Virtual Ethernet Adapter"]) {
      expect(isTunnel("이더넷 3", d), d).toBe(true);
    }
    for (const n of ["en0", "eth0", "wlan0", "Wi-Fi", "이더넷", "docker0", "br-1a2b", "vEthernet (Default Switch)", "bridge100", "vboxnet0", "Laptop", "stunnel-lab"]) {
      expect(isTunnel(n, n === "이더넷" ? "Intel(R) Ethernet Connection I219-V" : null), n).toBe(false);
    }
  });
});

const tag: NetOpenTag = { session: "conv-0123456789ab", title: "ERP 점검", from: "sandbox" };

describe("what quring asks", () => {
  it("checks the tag: a conversation, a title or null, and what asked", () => {
    expect(netTagRefusal(tag)).toBeNull();
    expect(netTagRefusal({ ...tag, title: null })).toBeNull();
    expect(netTagRefusal({ ...tag, session: "" })).not.toBeNull();
    expect(netTagRefusal({ ...tag, session: "a\nb" })).not.toBeNull();
    expect(netTagRefusal({ ...tag, from: "elsewhere" })).not.toBeNull();
    expect(netTagRefusal({ ...tag, title: 3 })).not.toBeNull();
    expect(netTagRefusal(null)).not.toBeNull();
  });

  it("checks the host and the port", () => {
    expect(hostPortRefusal("erp.internal", 443)).toBeNull();
    expect(hostPortRefusal("10.1.2.3", 0)).not.toBeNull();
    expect(hostPortRefusal("10.1.2.3", 65536)).not.toBeNull();
    expect(hostPortRefusal("", 443)).not.toBeNull();
    expect(hostPortRefusal("user@10.1.2.3", 443)).not.toBeNull();
  });

  it("keys an approval by conversation and host:port, unambiguously, a name lower-cased", () => {
    expect(approvalKey("s", "ERP.internal", 443)).toBe(approvalKey("s", "erp.internal", 443));
    expect(approvalKey("s", "erp.internal", 443)).not.toBe(approvalKey("s", "erp.internal", 8443));
    expect(approvalKey("s", "erp.internal", 443)).not.toBe(approvalKey("t", "erp.internal", 443));
    expect(approvalKey("a:b", "c", 1)).not.toBe(approvalKey("a", "b:c", 1));
  });

  it("draws the window: the conversation's title, the host:port, what it resolved to, what asked, 열기 / 거절", () => {
    expect(approvalTitle(tag)).toBe("PC 경유 네트워크 — ERP 점검");
    expect(approvalTitle({ title: null })).toBe("PC 경유 네트워크 — 제목 없는 대화");
    const w = netApprovalInput({ ...tag, from: "mcp" }, "erp.internal", 443, ["10.1.2.3"]);
    expect(w.rows).toEqual([
      ["대화", "ERP 점검"],
      ["주소", "erp.internal:443"],
      ["이 PC에서 찾은 IP", "10.1.2.3"],
      ["요청한 곳", "MCP 서버"],
    ]);
    expect([w.accept, w.reject, w.terminal, w.noReason]).toEqual(["열기", "거절", false, true]);
    expect(netApprovalInput({ ...tag, from: "quvi" }, "2001:db8::1", 8443, ["2001:db8::1"]).rows).toEqual([
      ["대화", "ERP 점검"],
      ["주소", "[2001:db8::1]:8443"],
      ["요청한 곳", "데이터 서버"],
    ]);
    const a: NetApproval = { domain: approvalKey(tag.session, "erp.internal", 443), session: tag.session, title: null, host: "erp.internal", port: 443, from: "sandbox", approvedAt: "" };
    expect(approvalLabel(a)).toBe("PC 경유 네트워크 · 제목 없는 대화 — erp.internal:443");
  });
});

/** A dialer over fakes: the approvals in memory, a resolver table, a window that answers as told. */
function harness(o: { answer?: boolean; lan?: Record<string, InterfaceAddress[]>; dns?: Record<string, string[]>; available?: boolean } = {}) {
  const store = new Map<string, NetApproval>();
  const asked: string[] = [];
  const connected: string[] = [];
  let release: (v: boolean) => void = () => {};
  const gate = o.answer === undefined ? new Promise<boolean>((r) => (release = r)) : null;
  const dial = pcNetDialer<string>({
    approvals: { get: (k) => store.get(k) ?? null, put: (a) => void store.set(a.domain, a), available: () => o.available !== false },
    lan: async () => lanView(o.lan ?? {}),
    resolve: async (h) => {
      if (isIpLiteral(h)) return [h];
      const r = o.dns?.[h];
      if (!r) throw new Error("ENOTFOUND");
      return r;
    },
    ask: async (t, h, p) => {
      asked.push(`${t.session} ${h}:${p}`);
      return gate ? gate : o.answer!;
    },
    connect: async (a, p) => {
      connected.push(`${a}:${p}`);
      return `${a}:${p}`;
    },
    now: () => new Date("2026-11-08T00:00:00Z"),
  });
  return { dial, store, asked, connected, release: (v: boolean) => release(v) };
}

describe("opening one connection", () => {
  it("★ refuses what the PC never opens with no window, and a name by any address it resolves to", async () => {
    const h = harness({ answer: true, lan: { en0: [lanIf("192.168.1.23", "255.255.255.0")] }, dns: { "two.example": ["10.1.2.3", "192.168.1.9"], "vpn.example": ["100.64.1.1"], "public.example": ["8.8.8.8"], "both.example": ["10.1.2.3", "2606:4700::1"] } });
    for (const host of ["100.64.0.1", "127.0.0.1", "192.168.1.9", "two.example", "vpn.example", "public.example", "both.example", "8.8.8.8", "nowhere.example"]) {
      await expect(h.dial(tag, host, 443), host).rejects.toBeInstanceOf(NetRefused);
    }
    await expect(h.dial(tag, "two.example", 443)).rejects.toThrow(/two\.example → /);
    await expect(h.dial(tag, "public.example", 443)).rejects.toThrow(/public\.example → 8\.8\.8\.8.*공인 주소/);
    expect(h.asked).toEqual([]);
    expect(h.connected).toEqual([]);
  });

  it("asks once per conversation and host:port, keeps the approval, and connects to the address checked", async () => {
    const h = harness({ answer: true, dns: { "erp.internal": ["10.1.2.3", "10.1.2.4"] } });
    expect(await h.dial(tag, "erp.internal", 443)).toBe("10.1.2.3:443");
    expect(await h.dial(tag, "ERP.internal", 443)).toBe("10.1.2.3:443");
    expect(h.asked).toEqual(["conv-0123456789ab erp.internal:443"]);
    await h.dial(tag, "erp.internal", 8443);
    await h.dial({ ...tag, session: "other" }, "erp.internal", 443);
    expect(h.asked).toHaveLength(3);
    expect(h.store.get(approvalKey(tag.session, "erp.internal", 443))).toMatchObject({ session: tag.session, title: "ERP 점검", host: "erp.internal", port: 443, from: "sandbox", approvedAt: "2026-11-08T00:00:00.000Z" });
  });

  it("★ shows one window for the connections waiting on the same approval, and a refusal is not kept", async () => {
    const h = harness({ dns: { "erp.internal": ["10.1.2.3"] } });
    const a = h.dial(tag, "erp.internal", 443);
    const b = h.dial(tag, "erp.internal", 443);
    await new Promise((r) => setTimeout(r, 0));
    expect(h.asked).toHaveLength(1);
    h.release(false);
    await expect(a).rejects.toThrow(/거절/);
    await expect(b).rejects.toThrow(/거절/);
    expect(h.store.size).toBe(0);
    const again = harness({ answer: false, dns: { "erp.internal": ["10.1.2.3"] } });
    await expect(again.dial(tag, "erp.internal", 443)).rejects.toThrow();
    await expect(again.dial(tag, "erp.internal", 443)).rejects.toThrow();
    expect(again.asked).toHaveLength(2);
  });

  it("refuses a malformed tag, host or port, and keeps nothing without the encrypted store", async () => {
    const h = harness({ answer: true });
    await expect(h.dial({ ...tag, session: "" }, "10.1.2.3", 443)).rejects.toThrow(/대화/);
    await expect(h.dial(tag, "10.1.2.3", 0)).rejects.toThrow(/포트/);
    const n = harness({ answer: true, available: false });
    await expect(n.dial(tag, "10.1.2.3", 443)).rejects.toThrow(/암호화 저장소/);
    expect(n.asked).toEqual([]);
  });
});

describe("one run per key", () => {
  it("shares a running outcome and starts anew after it", async () => {
    const once = new OnceByKey<number>();
    let runs = 0;
    const fn = async () => ++runs;
    const [a, b] = await Promise.all([once.run("k", fn), once.run("k", fn)]);
    expect([a, b, runs]).toEqual([1, 1, 1]);
    expect(await once.run("k", fn)).toBe(2);
    expect(once.has("k")).toBe(false);
  });
});
