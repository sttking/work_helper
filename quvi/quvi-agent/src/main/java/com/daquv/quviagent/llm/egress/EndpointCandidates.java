package com.daquv.quviagent.llm.egress;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 주소 한 칸에 적은 이중화 후보 목록의 해석. 후보는 쉼표·공백으로 가르며, 한 칸에 하나만 적은 기존 값은 그대로 후보 하나다.
 */
public final class EndpointCandidates {

    private EndpointCandidates() {
    }

    /** 빈 후보는 버린다. 순서는 적은 그대로 — 앞쪽이 우선이다. */
    public static List<String> parse(String spec) {
        List<String> candidates = new ArrayList<>();
        if (spec == null) {
            return candidates;
        }
        for (String token : spec.split("[,\\s]+")) {
            if (!token.isEmpty()) {
                candidates.add(token);
            }
        }
        return candidates;
    }

    /**
     * 후보의 상태를 매기는 단위 — 같은 서버로 가는 주소는 경로가 달라도 한 서버다.
     *
     * @return 주소로 읽히지 않으면 {@code null}
     */
    public static String originOf(String url) {
        if (url == null) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            int port = uri.getPort() >= 0 ? uri.getPort() : "https".equals(scheme) ? 443 : 80;
            return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
