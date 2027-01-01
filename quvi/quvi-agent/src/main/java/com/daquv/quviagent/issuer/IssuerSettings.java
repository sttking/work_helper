package com.daquv.quviagent.issuer;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 발급자의 설정. {@code issuer} 는 이 quring 의 공개 주소(브라우저가 여는 주소)이고 토큰의 {@code iss} 다.
 *
 * @param quringAudience 브라우저·이 quring 의 API 를 여는 토큰의 {@code aud}
 * @param resources        밖의 client 에게 토큰을 낼 수 있는 resource(= {@code aud}) — quring 자신과 배포가 더한 것. 정규화된 꼴
 */
public record IssuerSettings(String issuer, String quringAudience, Set<String> resources, Duration browserToken,
                             Duration personToken, Duration clientToken, Duration refresh) {

    /** quring 자신의 도구를 내는 MCP Server 의 자리 — 이 주소의 토큰은 여기서만 받는다. */
    public static final String MCP_PATH = "/mcp/quring";

    public static IssuerSettings of(String issuer, String extraResources, Duration browserToken,
                                    Duration personToken, Duration clientToken, Duration refresh) {
        String iss = stripSlash(requireHttpUrl(issuer.strip(), "quvi.agent.issuer.url"));
        Set<String> resources = new LinkedHashSet<>();
        resources.add(normalize(iss));
        resources.add(normalize(iss + MCP_PATH));
        for (String r : split(extraResources)) {
            resources.add(normalize(requireHttpUrl(r, "quvi.agent.issuer.resources")));
        }
        return new IssuerSettings(iss, iss, Set.copyOf(resources), browserToken, personToken,
                clientToken, refresh);
    }

    public boolean knows(String resource) {
        String n = normalize(resource);
        return n != null && resources.contains(n);
    }

    public String endpoint(String path) {
        return issuer + path;
    }

    /** scheme·host 는 대소문자를 가리지 않고 끝의 {@code /} 를 떼고 견준다. */
    static String normalize(String uri) {
        if (uri == null || uri.isBlank()) {
            return null;
        }
        try {
            URI u = URI.create(uri.strip());
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            String port = u.getPort() == -1 ? "" : ":" + u.getPort();
            String path = u.getPath() == null ? "" : stripSlash(u.getPath());
            return scheme + "://" + host + port + path;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String requireHttpUrl(String url, String setting) {
        try {
            URI u = URI.create(url);
            boolean http = "https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme());
            if (http && u.getHost() != null && u.getFragment() == null && u.getQuery() == null) {
                return url;
            }
        } catch (IllegalArgumentException e) {
            // 아래에서 멈춘다
        }
        throw new IllegalStateException(setting + " must be an absolute http(s) URL without query or fragment");
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static List<String> split(String csv) {
        List<String> out = new ArrayList<>();
        if (csv != null) {
            for (String s : csv.split(",")) {
                if (!s.isBlank()) {
                    out.add(s.strip());
                }
            }
        }
        return out;
    }
}
