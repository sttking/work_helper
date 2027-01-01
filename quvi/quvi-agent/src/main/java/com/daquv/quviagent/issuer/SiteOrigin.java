package com.daquv.quviagent.issuer;

import java.net.URI;

/** Whether an {@code Origin} header names this quring's own public address. */
public final class SiteOrigin {

    private SiteOrigin() {
    }

    public static boolean same(IssuerSettings settings, String origin) {
        try {
            URI mine = URI.create(settings.issuer());
            URI theirs = URI.create(origin);
            return mine.getScheme().equalsIgnoreCase(theirs.getScheme()) && mine.getHost().equalsIgnoreCase(theirs.getHost())
                    && port(mine) == port(theirs);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
}
