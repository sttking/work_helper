package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ArrayNode;

/**
 * 한 턴의 샌드박스가 받는 대화의 원격 서버 — 별칭·호스트·디렉토리, 별칭 순(RD-C2). 대화의 설정 그대로이고 앱의 연결과는 무관하다.
 */
@Component
public class SandboxRemoteDirs {

    private static final String PROMPT = resource("/prompts/nativeloop.remote-dirs.prompt");

    private final QuringSessionRemoteDirRepository rows;
    private final SessionRemoteDirs dirs;

    SandboxRemoteDirs(QuringSessionRemoteDirRepository rows, SessionRemoteDirs dirs) {
        this.rows = rows;
        this.dirs = dirs;
    }

    /** {@code [{alias, host, dir}, …]} 의 JSON — 붙은 것이 없으면 null 이라, 샌드박스의 명령은 사람이 어떻게 붙이는지 말한다. */
    public String json(String sessionId) {
        ArrayNode out = list(sessionId);
        return out.isEmpty() ? null : out.toString();
    }

    /** {@code [{alias, host, dir}, …]} as the conversation holds them now — empty when it has none. */
    ArrayNode list(String sessionId) {
        ArrayNode out = JsonMappers.DEFAULT.createArrayNode();
        for (QuringSessionRemoteDir d : attached(sessionId)) {
            out.addObject().put("alias", d.getAlias()).put("host", d.getHost()).put("dir", d.getDir());
        }
        return out;
    }

    /**
     * 시스템 프롬프트의 원격 서버 구획 — 붙은 것이 없으면 null. 대화의 설정과 호스트의 종류에서만 짓는다: 앱의 연결은 대화가 하지 않는 일로 바뀌고,
     * 프롬프트가 그것을 따라 바뀌면 prompt cache 가 떨어진다.
     */
    public String prompt(String sessionId, String ownerId) {
        List<QuringSessionRemoteDir> list = attached(sessionId);
        if (list.isEmpty()) {
            return null;
        }
        Map<String, String> kinds = new LinkedHashMap<>();
        if (ownerId != null) {
            dirs.candidates(ownerId).forEach(c -> kinds.putIfAbsent(c.host(), c.kind()));
        }
        String listed = list.stream().map(d -> d.getAlias() + " = " + d.getHost() + ":" + d.getDir() + kindOf(kinds.get(d.getHost())))
                .collect(Collectors.joining("; "));
        return PROMPT.replace("{dirs}", listed);
    }

    private static String kindOf(String kind) {
        if ("fleet".equals(kind)) {
            return " (internal box)";
        }
        return "customer".equals(kind) ? " (customer server)" : "";
    }

    private List<QuringSessionRemoteDir> attached(String sessionId) {
        return rows.findBySessionIdOrderByAttachedAtAscAliasAsc(sessionId).stream()
                .sorted(Comparator.comparing(QuringSessionRemoteDir::getAlias)).toList();
    }

    private static String resource(String path) {
        try (InputStream in = SandboxRemoteDirs.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + path, e);
        }
    }
}
