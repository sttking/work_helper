package com.daquv.quviagent.llmsetting;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.llm.config.LlmOverride;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 의 표에 남은 옛 LLM 설정을 읽는 유일한 자리 — 첫 기동이 한 번 읽는다(LLM-I27). quring 은 이 표들을 쓰지 않는다.
 *
 * <p>트랩: 옛 quvi 는 모델의 종류·주소·이름을 Semantic Layer version 의 설정(active main)에 두었고, 그 이전 배포는 Universe 설정의
 * 칸에 두었다. version 의 값이 있으면 그것이, 없으면 칸이 선다 — 둘을 섞지 않는다. 이 값들은 quvi-data 가 읽지 않아 version 설정을
 * 다시 쓰면 사라질 수 있다.
 */
@Slf4j
@Component
class QuviLlmSettings {

    /** 한 Universe 가 쓰던 모델 — 종류·주소·이름은 한 묶음이다. 이름이 없으면 그 Universe 는 정한 모델이 없다. */
    record Base(long universeId, String modelType, String url, String modelName, Integer maxTokens,
                String dictationModel, String webSearchBackend, String webSearchModel, String webSearchMcpTool,
                ModelCallSettings call) {

        boolean hasModel() {
            return modelName != null;
        }
    }

    /** 사람이 개인 조정으로 고를 수 있게 연 모델 한 줄 — {@code userIds} 가 비면 그 Universe 전원에게, 아니면 그 계정들에게만 열린 줄이다. */
    record Allowed(long universeId, String modelType, String url, String modelName, List<String> userIds) {
    }

    /** 사람의 개인 모델 조정과 그 사람이 서던 Universe(없으면 null). 조정이 없으면 override 가 null. */
    record Person(String userId, Long universeId, LlmOverride override) {
    }

    /** 배포 행의 값 — 키 파일 경로, 모델 창, 호출 정책(JSON). */
    record Deployment(String keyFilePath, Integer contextWindowTokens, String callPolicyJson) {

        static final Deployment NONE = new Deployment(null, null, null);
    }

    record Source(List<Base> bases, List<Allowed> allowed, List<Person> people, Deployment deployment) {
    }

    private static final String ALLOWED_TYPE = "ALLOWED_LLM_MODELS";

    private final JdbcTemplate jdbc;

    QuviLlmSettings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws org.springframework.dao.DataAccessException quvi-data 의 표를 읽지 못했다 — 부르는 쪽이 다음 기동에 다시 본다 */
    Source read() {
        Map<Long, JsonNode> versions = versionSettings();
        List<Base> bases = new ArrayList<>();
        Map<Long, String> allowedColumn = new LinkedHashMap<>();
        jdbc.query("SELECT universe_id, llm_model_type, llm_url, llm_model_name, llm_max_tokens, dictation_model_name,"
                + " web_search_backend, web_search_model, web_search_mcp_tool, allowed_llm_models, llm_temperature,"
                + " llm_thinking_budget, llm_verbosity, llm_effort, llm_streaming"
                + " FROM quvi_universe_config WHERE universe_id <> 0 ORDER BY universe_id", rs -> {
            long id = rs.getLong("universe_id");
            JsonNode version = versions.getOrDefault(id, NullNode.getInstance());
            String versionName = text(version, "llmModelName");
            // 종류·주소·이름은 한 묶음 — version 이 모델 이름을 정했으면 그 version 의 종류·주소가 서고, 아니면 칸이 선다.
            boolean fromVersion = versionName != null;
            Integer versionMax = integer(version, "llmMaxTokens");
            Integer column = rs.getObject("llm_max_tokens") == null ? null : rs.getInt("llm_max_tokens");
            bases.add(new Base(id,
                    fromVersion ? text(version, "llmModelType") : blankToNull(rs.getString("llm_model_type")),
                    fromVersion ? text(version, "llmUrl") : blankToNull(rs.getString("llm_url")),
                    fromVersion ? versionName : blankToNull(rs.getString("llm_model_name")),
                    versionMax != null ? versionMax : column,
                    blankToNull(rs.getString("dictation_model_name")),
                    blankToNull(rs.getString("web_search_backend")), blankToNull(rs.getString("web_search_model")),
                    blankToNull(rs.getString("web_search_mcp_tool")), call(version, rs)));
            allowedColumn.put(id, rs.getString("allowed_llm_models"));
        });
        return new Source(List.copyOf(bases), allowed(allowedColumn), people(), deployment());
    }

    // 호출 칸은 칸마다 version 의 값이 있으면 그것이, 없으면 Universe 설정의 칸이 선다 — 모델처럼 한 묶음이 아니다. 등록이 거절하는
    // 값은 모델 하나를 통째로 못 등록하게 하므로 받을 수 있는 범위(LLM-I28) 밖은 비운다.
    private static ModelCallSettings call(JsonNode version, ResultSet rs) throws SQLException {
        Double temperature = decimal(version, "llmTemperature");
        if (temperature == null && rs.getObject("llm_temperature") != null) {
            temperature = rs.getDouble("llm_temperature");
        }
        Integer thinking = integer(version, "llmThinkingBudget");
        if (thinking == null && rs.getObject("llm_thinking_budget") != null) {
            thinking = rs.getInt("llm_thinking_budget");
        }
        String verbosity = text(version, "llmVerbosity");
        if (verbosity == null) {
            verbosity = blankToNull(rs.getString("llm_verbosity"));
        }
        String effort = text(version, "llmEffort");
        if (effort == null) {
            effort = blankToNull(rs.getString("llm_effort"));
        }
        Boolean streaming = version.path("llmStreaming").isBoolean() ? version.path("llmStreaming").asBoolean() : null;
        if (streaming == null && rs.getObject("llm_streaming") != null) {
            streaming = rs.getBoolean("llm_streaming");
        }
        Double topP = decimal(version, "llmTopP");
        Integer topK = integer(version, "llmTopK");
        return new ModelCallSettings(inRange(temperature, 0, 2, true), inRange(topP, 0, 1, false),
                topK != null && topK >= 1 ? topK : null, thinking != null && thinking >= -1 ? thinking : null,
                oneOf(verbosity, "low", "medium", "high"), oneOf(effort, "none", "low", "medium", "high"), streaming);
    }

    private static Double inRange(Double value, double low, double high, boolean lowInclusive) {
        if (value == null || value > high || value < low || !lowInclusive && value <= low) {
            return null;
        }
        return value;
    }

    private static String oneOf(String value, String... allowed) {
        if (value == null) {
            return null;
        }
        String v = value.strip().toLowerCase(Locale.ROOT);
        return Arrays.asList(allowed).contains(v) ? v : null;
    }

    private static Double decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? value.asDouble() : null;
    }

    private Map<Long, JsonNode> versionSettings() {
        Map<Long, JsonNode> out = new LinkedHashMap<>();
        jdbc.query("SELECT universe_id, settings FROM quvi_layer_version WHERE branch_name = 'main'"
                + " AND status = 'ACTIVE'", rs -> {
            JsonNode parsed = parse(rs.getString("settings"));
            if (parsed != null && parsed.isObject()) {
                // 둘 이상이면 quvi-data 의 단건 계약이 깨진 것 — 어느 것이 맞는지 모르니 읽지 않는다.
                out.merge(rs.getLong("universe_id"), parsed, (a, b) -> NullNode.getInstance());
            }
        });
        return out;
    }

    private Deployment deployment() {
        List<Deployment> rows = jdbc.query("SELECT llm_json_key_file_path, llm_context_window_tokens, llm_call_policy"
                + " FROM quvi_universe_config WHERE universe_id = 0", (rs, i) -> new Deployment(
                blankToNull(rs.getString("llm_json_key_file_path")),
                rs.getObject("llm_context_window_tokens") == null ? null : rs.getInt("llm_context_window_tokens"),
                blankToNull(rs.getString("llm_call_policy"))));
        return rows.isEmpty() ? Deployment.NONE : rows.get(0);
    }

    private List<Person> people() {
        return jdbc.query("SELECT user_id, universe_id, llm_override FROM quvi_user WHERE deleted_at IS NULL ORDER BY user_id", (rs, i) -> {
            LlmOverride override = null;
            JsonNode parsed = parse(rs.getString("llm_override"));
            if (parsed != null && parsed.isObject()) {
                try {
                    override = JsonMappers.DEFAULT.treeToValue(parsed, LlmOverride.class);
                } catch (Exception e) {
                    log.warn("[llm-import] a person's stored model adjustment could not be read; it is left out: {}",
                            e.getClass().getSimpleName());
                }
            }
            return new Person(rs.getString("user_id"), rs.getObject("universe_id") == null ? null
                    : rs.getLong("universe_id"), override);
        });
    }

    // 긴 글 표의 줄이 칸보다 우선이다 — 칸은 옛 값이 남은 것이고 긴 글 표가 정본이었다.
    private List<Allowed> allowed(Map<Long, String> column) {
        Map<Long, StringBuilder> pieces = new LinkedHashMap<>();
        jdbc.query("SELECT entity_id, content FROM quvi_text_store WHERE entity_type = ? AND field_name = 'body'"
                + " ORDER BY entity_id, seq", rs -> {
            try {
                pieces.computeIfAbsent(Long.parseLong(rs.getString("entity_id")), k -> new StringBuilder())
                        .append(rs.getString("content") == null ? "" : rs.getString("content"));
            } catch (NumberFormatException e) {
                // Universe 의 id 가 아닌 줄은 이 설정이 아니다.
            }
        }, ALLOWED_TYPE);
        List<Allowed> out = new ArrayList<>();
        Map<Long, String> body = new LinkedHashMap<>(column);
        pieces.forEach((id, text) -> body.put(id, text.toString()));
        body.forEach((universe, json) -> {
            JsonNode list = parse(json);
            if (list == null || !list.isArray()) {
                return;
            }
            for (JsonNode entry : list) {
                String name = text(entry, "modelName");
                if (name != null) {
                    List<String> users = new ArrayList<>();
                    for (JsonNode user : entry.path("userIds")) {
                        if (user.isTextual() && !user.asText().isBlank()) {
                            users.add(user.asText().strip());
                        }
                    }
                    out.add(new Allowed(universe, text(entry, "modelType"), text(entry, "url"), name,
                            List.copyOf(users)));
                }
            }
        });
        return List.copyOf(out);
    }

    private static JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? blankToNull(value.asText()) : null;
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.asInt() : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
