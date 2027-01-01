package com.daquv.quviweb.apps;

import java.net.URI;
import java.net.URISyntaxException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where the browser loads app bundles from. Empty means the console's own origin; a value is a bare
 * {@code scheme://host[:port]} that something in front of this server (the deployment's job) answers for.
 */
@Component
public class AppsOrigin {

    private final String origin;

    public AppsOrigin(@Value("${quvi.apps.origin:}") String configured) {
        this.origin = normalize(configured);
    }

    /** Empty when bundles come from the console's own origin; never ends with a slash. */
    public String origin() {
        return origin;
    }

    private static String normalize(String configured) {
        String trimmed = configured == null ? "" : configured.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String bare = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        try {
            URI uri = new URI(bare);
            boolean httpScheme = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
            boolean bareOrigin = uri.getHost() != null && uri.getRawPath().isEmpty() && uri.getRawQuery() == null
                    && uri.getRawFragment() == null && uri.getRawUserInfo() == null;
            if (httpScheme && bareOrigin) {
                return bare;
            }
        } catch (URISyntaxException e) {
            // falls through to the refusal below
        }
        throw new IllegalArgumentException("quvi.apps.origin must be a bare http(s) origin such as https://apps.example.com, got: " + configured);
    }
}
