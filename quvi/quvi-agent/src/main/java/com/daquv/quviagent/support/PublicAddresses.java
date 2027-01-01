package com.daquv.quviagent.support;

import java.net.InetAddress;
import java.util.Arrays;

/**
 * IP 주소가 인터넷에서 닿는 공인 주소인가 — 사내망·loopback·예약 대역이면 거짓이다. 안에 IPv4 를 싣는 IPv6 꼴(NAT64·6to4·Teredo·
 * IPv4-mapped)은 그 IPv4 로 판단한다.
 */
public final class PublicAddresses {

    private PublicAddresses() {}

    public static boolean isPublic(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 4 ? isPublicIpv4(b) : isPublicIpv6(b);
    }

    private static boolean isPublicIpv4(byte[] b) {
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        int third = b[2] & 0xff;
        return first != 0                                          // 0/8
                && first != 10                                     // 10/8
                && !(first == 100 && (second & 0xc0) == 64)        // 100.64/10 — CGNAT·Tailscale
                && first != 127                                    // 127/8
                && !(first == 169 && second == 254)                // 169.254/16 — link-local·클라우드 metadata
                && !(first == 172 && (second & 0xf0) == 16)        // 172.16/12
                && !(first == 192 && second == 0 && third == 0)    // 192.0.0/24
                && !(first == 192 && second == 168)                // 192.168/16
                && !(first == 198 && (second & 0xfe) == 18)        // 198.18/15 — 벤치마크
                && first < 224;                                    // 224/4 multicast, 240/4 예약
    }

    private static boolean isPublicIpv6(byte[] b) {
        // 안에 실린 IPv4 를 먼저 꺼낸다 — 그 꼴의 주소는 게이트웨이를 지나 그 IPv4 로 간다. 꺼내지 않으면 NAT64 가 있는 망에서
        // 64:ff9b::a9fe:a9fe 가 169.254.169.254 로 닿는다.
        if (startsWith(b, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff)) {   // ::ffff:0:0/96 — IPv4-mapped
            return isPublicIpv4(Arrays.copyOfRange(b, 12, 16));
        }
        if (startsWith(b, 0, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0)) { // 64:ff9b::/96 — NAT64
            return isPublicIpv4(Arrays.copyOfRange(b, 12, 16));
        }
        if (startsWith(b, 0x20, 0x02)) {                                  // 2002::/16 — 6to4
            return isPublicIpv4(Arrays.copyOfRange(b, 2, 6));
        }
        if (startsWith(b, 0x20, 0x01, 0, 0)) {                            // 2001::/32 — Teredo: server 와 반전된 client
            byte[] client = new byte[4];
            for (int i = 0; i < 4; i++) client[i] = (byte) ~b[12 + i];
            return isPublicIpv4(Arrays.copyOfRange(b, 4, 8)) && isPublicIpv4(client);
        }
        if ((b[0] & 0xe0) != 0x20) return false;                          // 2000::/3 밖 — ::/96·64:ff9b:1::/48·100::/64·fc00::/7·fe80::/10·ff00::/8 등
        return !startsWith(b, 0x20, 0x01, 0x0d, 0xb8)                     // 2001:db8::/32 — 문서용
                && !startsWith(b, 0x20, 0x01, 0, 0x02, 0, 0)              // 2001:2::/48 — 벤치마크
                && !(startsWith(b, 0x3f, 0xff) && (b[2] & 0xf0) == 0);    // 3fff::/20 — 문서용
    }

    private static boolean startsWith(byte[] b, int... prefix) {
        for (int i = 0; i < prefix.length; i++) {
            if ((b[i] & 0xff) != prefix[i]) return false;
        }
        return true;
    }
}
