package com.daquv.quviagent.pccall;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A delivery's arguments as its packager gives them (RD-I34): where quring reads the package, its digest and size, its file name
 * on the target, and a label. {@code url} never reaches the desktop app — the app reads the package from quring.
 */
public record ShipSendArgs(URI url, String sha256, long size, String name, String tag) {

    // A size the app can hold exactly: a JavaScript number is exact up to 2^53 - 1.
    static final long MAX_SIZE = (1L << 53) - 1;
    private static final int MAX_URL = 2048;
    private static final int MAX_NAME = 128;
    private static final int MAX_TAG = 64;
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1f\\x7f-\\x9f]");

    /** @throws PcCalls.Refused 400 with the argument that is wrong */
    public static ShipSendArgs parse(JsonNode args) {
        if (args == null || !args.isObject()) {
            throw bad("args must be one JSON object with url, sha256, size and name");
        }
        URI url = url(text(args, "url"));
        String sha256 = text(args, "sha256");
        if (sha256 == null || !SHA256.matcher(sha256).matches()) {
            throw bad("sha256 must be 64 hexadecimal digits");
        }
        JsonNode size = args.get("size");
        if (size == null || !size.isIntegralNumber() || !size.canConvertToLong() || size.asLong() <= 0 || size.asLong() > MAX_SIZE) {
            throw bad("size must be a whole number of bytes, at least 1 and at most " + MAX_SIZE);
        }
        String name = text(args, "name");
        if (name == null || name.isEmpty() || name.length() > MAX_NAME || name.equals(".") || name.equals("..") || name.contains("/")
                || name.contains("\\") || CONTROL.matcher(name).find()) {
            throw bad("name must be the package's file name: one path segment of at most " + MAX_NAME + " characters");
        }
        JsonNode rawTag = args.get("tag");
        String tag = null;
        if (rawTag != null && !rawTag.isNull()) {
            tag = rawTag.isTextual() ? rawTag.asText().strip() : null;
            if (tag == null || tag.length() > MAX_TAG || CONTROL.matcher(tag).find()) {
                throw bad("tag must be one line of at most " + MAX_TAG + " characters");
            }
            tag = tag.isEmpty() ? null : tag;
        }
        return new ShipSendArgs(url, sha256.toLowerCase(Locale.ROOT), size.asLong(), name, tag);
    }

    /** Whether {@code a} and {@code b} are one origin — scheme, host and port, the default port counted. */
    public static boolean sameOrigin(URI a, URI b) {
        return a != null && b != null && a.getScheme() != null && a.getHost() != null && a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost()) && port(a) == port(b);
    }

    /** What the app reads of the call: everything but where quring reads the package. */
    public static JsonNode forApp(JsonNode args) {
        if (args == null || !args.isObject()) {
            return args;
        }
        ObjectNode copy = ((ObjectNode) args).deepCopy();
        copy.remove("url");
        return copy;
    }

    /** The label a dialog and a summary name the package by. */
    public String label() {
        return tag != null ? tag : name;
    }

    private static URI url(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_URL || CONTROL.matcher(raw).find()) {
            throw bad("url must be the package's http(s) address, at most " + MAX_URL + " characters");
        }
        URI u;
        try {
            u = new URI(raw);
        } catch (URISyntaxException e) {
            throw bad("url is not an address");
        }
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || u.getHost() == null || u.getRawUserInfo() != null
                || u.getRawFragment() != null) {
            throw bad("url must be an absolute http(s) address with no user name and no fragment");
        }
        return u;
    }

    private static int port(URI u) {
        if (u.getPort() >= 0) {
            return u.getPort();
        }
        return "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
    }

    private static String text(JsonNode args, String field) {
        JsonNode v = args.get(field);
        return v != null && v.isTextual() ? v.asText() : null;
    }

    private static PcCalls.Refused bad(String message) {
        return new PcCalls.Refused(400, message);
    }
}
