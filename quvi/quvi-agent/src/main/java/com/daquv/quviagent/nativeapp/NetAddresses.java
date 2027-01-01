package com.daquv.quviagent.nativeapp;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.function.Function;

/**
 * Whether a connection goes through the person's PC, by its address: through the PC only to what is not public. A public address is
 * never carried — the PC must not be a way out to the internet — and loopback, link-local and unspecified ones are nobody's but the
 * sandbox's own.
 */
final class NetAddresses {

    enum Way { PC, PUBLIC, LOCAL }

    private NetAddresses() {
    }

    static final Function<String, List<InetAddress>> SYSTEM = host -> {
        try {
            return List.of(InetAddress.getAllByName(host));
        } catch (UnknownHostException e) {
            return List.of();
        }
    };

    /**
     * An IP literal is judged by itself. A name is resolved here: any public address makes it public, and any local one local, so a name
     * that points at both is never half-carried; a name that does not resolve here is the PC's to resolve (an internal name the server
     * cannot see), and goes through it.
     */
    static Way of(String host, Function<String, List<InetAddress>> resolve) {
        String bare = bare(host);
        if (isLiteral(bare)) {
            return of(literal(bare));
        }
        List<InetAddress> addresses = resolve.apply(bare);
        if (addresses.isEmpty()) {
            return Way.PC;
        }
        boolean pc = true;
        for (InetAddress a : addresses) {
            Way w = of(a);
            if (w == Way.LOCAL) {
                return Way.LOCAL;
            }
            if (w == Way.PUBLIC) {
                pc = false;
            }
        }
        return pc ? Way.PC : Way.PUBLIC;
    }

    /** A host as compared: lower case, no IPv6 brackets, no trailing dot. */
    static String bare(String host) {
        String h = host == null ? "" : host.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        return h.endsWith(".") ? h.substring(0, h.length() - 1) : h;
    }

    private static boolean isLiteral(String h) {
        return h.indexOf(':') >= 0 || h.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
    }

    private static InetAddress literal(String h) {
        try {
            // A literal only: getByName on text with digits and dots or colons does no lookup.
            return InetAddress.getByName(h);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static Way of(InetAddress a) {
        byte[] b = a.getAddress();
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()) {
            return Way.LOCAL;
        }
        if (b.length == 4) {
            int x = b[0] & 0xff;
            int y = b[1] & 0xff;
            if (x == 0) {
                return Way.LOCAL;
            }
            if (x == 10 || (x == 172 && y >= 16 && y <= 31) || (x == 192 && y == 168) || (x == 100 && y >= 64 && y <= 127)) {
                return Way.PC;
            }
            return Way.PUBLIC;
        }
        // fc00::/7 unique local. (Java turns an IPv4-mapped IPv6 literal into an IPv4 address, so it is judged above.)
        return (b[0] & 0xfe) == 0xfc ? Way.PC : Way.PUBLIC;
    }
}
