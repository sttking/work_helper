package com.daquv.quviagent.settings;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.runtime.tool.websearch.WebSearchChoice;

/**
 * 이 배포가 웹 검색에 무엇을 쓰는지 — 운영자가 화면에서 고른 것이고, 고른 적이 없으면 꺼짐이다. 읽을 때마다 DB 에서 읽어 인스턴스가
 * 여럿이어도 다음 턴부터 같다.
 */
@Service
public class WebSearchSettings implements Supplier<WebSearchChoice> {

    static final String BACKEND = "webSearch.backend";
    static final String MODEL = "webSearch.model";
    static final String MCP_TOOL = "webSearch.mcpTool";
    // 끔을 줄로 둔다 — 빈 글은 어느 DB 에서는 null 이라 줄이 없는 것과 가를 수 없다.
    static final String OFF = "off";

    private static final List<String> KEYS = List.of(BACKEND, MODEL, MCP_TOOL);
    private static final Set<String> BACKENDS = Set.of("gemini", "claude", "openai", "mcp");
    private static final int MAX_NAME = 255;

    private final DeploymentSettingRepository settings;

    public WebSearchSettings(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    /** 지금 고른 것. */
    @Override
    @Transactional(readOnly = true)
    public WebSearchChoice get() {
        Map<String, String> rows = rows();
        String backend = rows.get(BACKEND);
        return backend == null || OFF.equals(backend) ? WebSearchChoice.OFF
                : new WebSearchChoice(backend, rows.get(MODEL), rows.get(MCP_TOOL));
    }

    /** 이 배포가 고른 적이 있는지 — 끈 것도 고른 것이다. */
    @Transactional(readOnly = true)
    public boolean chosen() {
        return rows().containsKey(BACKEND);
    }

    /**
     * 고른 것을 바꾼다. {@code patch} 의 null 이 아닌 칸만 바꾸고, 빈 글은 그 칸을 비운다(백엔드가 비면 끔).
     *
     * @throws Rejected 모르는 백엔드이거나 이름이 너무 길 때
     */
    @Transactional
    public WebSearchChoice change(String actor, Patch patch) {
        WebSearchChoice now = get();
        String backend = patch.backend() == null ? now.backend() : name(patch.backend(), "backend");
        String model = patch.model() == null ? now.model() : name(patch.model(), "model");
        String mcpTool = patch.mcpTool() == null ? now.mcpTool() : name(patch.mcpTool(), "mcpTool");
        if (backend != null && !BACKENDS.contains(backend.toLowerCase(Locale.ROOT))) {
            throw new Rejected("backend must be one of gemini, claude, openai, mcp (or blank for off)");
        }
        WebSearchChoice next = new WebSearchChoice(backend, model, mcpTool);
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        put(BACKEND, next.backend() == null ? OFF : next.backend(), actor, at);
        put(MODEL, next.model(), actor, at);
        put(MCP_TOOL, next.mcpTool(), actor, at);
        return next;
    }

    /** @param backend null 이면 바꾸지 않는다 — model·mcpTool 도 같다 */
    public record Patch(String backend, String model, String mcpTool) {
    }

    /** 고른 값이 받아들여지지 않았다 — 글은 화면에 보여도 되는 말이다. */
    public static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message);
        }
    }

    private Map<String, String> rows() {
        return settings.findBySettingKeyIn(KEYS).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
    }

    private static String name(String value, String field) {
        String v = value.strip();
        if (v.getBytes(StandardCharsets.UTF_8).length > MAX_NAME) {
            throw new Rejected(field + " is longer than " + MAX_NAME + " bytes");
        }
        return v.isEmpty() ? null : v;
    }

    private void put(String key, String value, String actor, LocalDateTime at) {
        if (value == null) {
            settings.deleteById(key);
            return;
        }
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor)
                    .updatedAt(at).build());
        } else {
            row.change(value, actor, at);
            settings.save(row);
        }
    }
}
