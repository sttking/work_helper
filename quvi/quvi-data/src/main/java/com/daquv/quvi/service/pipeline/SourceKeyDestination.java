package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 원천 key 가 가는 곳 — Stream 마다 부르는 주소의 scheme·host·port. 저장된 key 는 저장할 때의 그곳으로만 간다: 주소를 바꾼 정의는
 * key 를 다시 친다(DP-I9, DB Source 의 비밀번호와 같다).
 */
public final class SourceKeyDestination {

    public static final String RETYPE_KEY = "원천 주소(scheme·host·port)를 바꾸면 원천 key 를 다시 입력해야 합니다 — 저장된 key 는 "
            + "저장할 때의 주소로만 보냅니다.";

    private static final Pattern ORIGIN = Pattern.compile("^\\s*([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)");

    private SourceKeyDestination() {
    }

    /**
     * 저장된 key 를 {@code typed} 정의가 그 key 를 저장할 때 없던 곳으로 보내게 되는가 — 그러면 key 를 다시 쳐야 한다. key 를 싣지
     * 않는 정의는 어디로도 보내지 않는다.
     */
    public static boolean movesKey(PipelineSourceKind savedKind, PipelineDefinition saved, PipelineSourceKind kind,
                                   PipelineDefinition typed) {
        Set<String> to = of(kind, typed);
        return !to.isEmpty() && !of(savedKind, saved).containsAll(to);
    }

    /**
     * 원천 key 가 가는 host 들(소문자, scheme·port 없이) — 봉인된 key 가 적어 온 host 와 맞대는 것. key 를 싣지 않는 정의는 비어 있다.
     * 읽지 못한 주소는 그 글 그대로라 어느 host 와도 같지 않다.
     */
    public static Set<String> hosts(PipelineSourceKind kind, PipelineDefinition def) {
        Set<String> out = new LinkedHashSet<>();
        for (String origin : of(kind, def)) out.add(host(origin));
        return out;
    }

    private static String host(String origin) {
        int scheme = origin.indexOf("://");
        if (scheme < 0) return origin;
        String authority = origin.substring(scheme + 3);
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            return close < 0 ? authority : authority.substring(0, close + 1);
        }
        int port = authority.lastIndexOf(':');
        return port < 0 ? authority : authority.substring(0, port);
    }

    static Set<String> of(PipelineSourceKind kind, PipelineDefinition def) {
        if (kind != PipelineSourceKind.HTTP || def == null || def.http() == null) return Set.of();
        KeyPlacement keyIn = def.http().keyIn();
        if (keyIn == null || keyIn == KeyPlacement.NONE) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        if (def.streamsOrEmpty().isEmpty()) out.add(origin(def.http().url()));
        for (Stream s : def.streamsOrEmpty()) out.add(origin(PipelineStreams.http(def.http(), s).url()));
        return out;
    }

    /** 주소에서 scheme·host·port 뒤의 글 — 그 안의 것은 key 가 가는 곳을 바꾸지 않는다. 읽지 못한 주소는 빈 글이다. */
    static String afterOrigin(String url) {
        if (url == null) return "";
        Matcher m = ORIGIN.matcher(url);
        return m.find() ? url.substring(m.end()) : "";
    }

    // 읽지 못한 주소는 그대로 둔다 — 글자까지 같은 주소만 같은 곳이다.
    static String origin(String url) {
        if (url == null) return "";
        Matcher m = ORIGIN.matcher(url);
        if (!m.find()) return url.strip();
        String scheme = m.group(1).toLowerCase(Locale.ROOT);
        String authority = m.group(2).toLowerCase(Locale.ROOT);
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (scheme.equals("https") && authority.endsWith(":443")) authority = authority.substring(0, authority.length() - 4);
        if (scheme.equals("http") && authority.endsWith(":80")) authority = authority.substring(0, authority.length() - 3);
        return scheme + "://" + authority;
    }
}
