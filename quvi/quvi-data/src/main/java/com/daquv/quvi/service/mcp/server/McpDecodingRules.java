package com.daquv.quvi.service.mcp.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DecodingCharset;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.columnprofile.ColumnValueReach;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.CharsetSelection;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.Column;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * LLM 을 부르는 쪽에 Decoding Rule 을 건네는 자원 — quvi-data 는 LLM 을 부르지 않으므로 규칙은 부르는 쪽이 요청에 실어야 듣는다.
 * {@code server/discover}·{@code initialize} 의 {@code _meta} 가 이 주소를 알리고, {@code resources/read} 가 그 연결이 읽는 Version 의
 * 켜진 규칙을 값만 낸다(규칙 id·Version 은 내지 않는다).
 *
 * <p>계약: 어느 client 에게나 같다. 켜진 것이 없으면 빈 객체다. {@code VALUE_PENALTY} 의 값은 읽는 사람의 client 로 가므로, 그 사람이
 * 그 column 을 조회해 원본으로 다 볼 수 있을 때만 낸다({@link ColumnValueReach}).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpDecodingRules {

    /** {@code _meta} 의 칸 — 값은 {@code {"uri": …}} 다. */
    public static final String META_DECODING_RULES = "com.daquv.quvi/decodingRules";
    public static final String URI = "quvi://decoding-rules";

    private static final String MIME = "application/json";
    private static final String ACTION = "resource.read";
    private static final String SQL_ARGUMENT = "sql";
    private static final String TEMPLATE_ARGUMENT = "template";
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final McpDataPlaneService dataPlane;
    private final DecodingRulePayloadSource source;
    private final ColumnValueReach reach;
    private final UniverseService universeService;
    private final ToolCallGate surfaceGate;
    private final AuditLogService auditLogService;

    public McpDecodingRules(McpDataPlaneService dataPlane, DecodingRulePayloadSource source, ColumnValueReach reach,
                            UniverseService universeService, ToolPolicyService toolPolicyService,
                            AuditLogService auditLogService) {
        this.dataPlane = dataPlane;
        this.source = source;
        this.reach = reach;
        this.universeService = universeService;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.auditLogService = auditLogService;
    }

    public McpSkillsResponder.Answer read(McpSession session, String userId) {
        ObjectNode rules = MAPPER.createObjectNode();
        String text;
        try {
            Long versionId = dataPlane.versionReadBy(session, userId);
            if (versionId != null) {
                putCharset(rules, versionId);
                putTemplate(rules, versionId);
                putValues(rules, versionId, userId);
            }
            text = MAPPER.writeValueAsString(rules);
        } catch (RuntimeException | JsonProcessingException e) {
            // 규칙은 답을 돕는 것이지 문이 아니다 — 부르는 쪽은 이 오류에 규칙 없이 간다(DR-I7).
            log.warn("[decoding-rule] 건네지 못함 (userId={}): {}", userId, e.toString());
            auditLogService.recordAs(userId, ACTION, McpSurface.DATA.getServerName(), false,
                    e.getClass().getSimpleName(), "decoding-rules");
            return McpSkillsResponder.Answer.error(McpServer.ERR_INTERNAL, "the decoding rules could not be read");
        }
        auditLogService.recordAs(userId, ACTION, McpSurface.DATA.getServerName(), true, null, summaryOf(rules));
        ObjectNode result = MAPPER.createObjectNode();
        ObjectNode content = result.putArray("contents").addObject();
        content.put("uri", URI);
        content.put("mimeType", MIME);
        content.put("text", text);
        return McpSkillsResponder.Answer.ok(result);
    }

    private void putCharset(ObjectNode rules, Long versionId) {
        CharsetSelection charset = source.selectCharset(versionId);
        if (charset == null) {
            return;
        }
        ObjectNode rule = rules.putObject("charsetPenalty");
        ArrayNode sets = rule.putArray("sets");
        charset.sets().stream().map(DecodingCharset::name).forEach(sets::add);
        rule.put("strength", charset.strength());
    }

    private void putTemplate(ObjectNode rules, Long versionId) {
        source.selectTemplateStrength(versionId).ifPresent(strength -> rules.putObject("templateGrammar")
                .put("strength", strength)
                .put("tool", McpDataPlaneService.TOOL_MAKE_DATA_RESPONSE)
                .put("argument", TEMPLATE_ARGUMENT));
    }

    private void putValues(ObjectNode rules, Long versionId, String userId) {
        String tool = ToolName.EXECUTE_SQL.wire();
        if (!surfaceGate.check(userId, tool).allowed()) {
            // SQL 을 돌릴 수 없는 사람에게는 값이 갈 까닭도, 규칙이 걸릴 자리도 없다.
            return;
        }
        List<Column> columns = source.select(versionId, location -> reach.readableInFull(userId, location)).columns();
        if (columns.isEmpty()) {
            return;
        }
        Map<Long, String> dialects = new HashMap<>();
        ObjectNode rule = rules.putObject("valuePenalty").put("tool", tool).put("argument", SQL_ARGUMENT);
        ArrayNode items = rule.putArray("columns");
        for (Column column : columns) {
            ObjectNode item = items.addObject();
            item.put("name", column.name());
            item.put("type", column.number() ? "number" : "string");
            item.put("dialect", dialectOf(column.sourceIds(), dialects));
            item.put("strength", column.strength());
            column.values().forEach(item.putArray("values")::add);
        }
    }

    // 문자열을 적는 법이 갈리는 DB Source 가 한 이름에 섞이면 표준 표기다.
    private String dialectOf(Set<Long> sourceIds, Map<Long, String> known) {
        Set<String> dialects = sourceIds.stream()
                .map(id -> known.computeIfAbsent(id, k -> literalDialect(universeService.dbConnectionForBinding(k)
                        .map(DbSource::getDbType))))
                .collect(Collectors.toSet());
        return dialects.size() == 1 ? dialects.iterator().next() : "ansi";
    }

    /** decoding processor 가 아는 문자열 표기 셋 — sqlast 의 방언 이름과 다른 이름이다. */
    static String literalDialect(Optional<DbType> dbType) {
        if (dbType.isEmpty()) {
            return "ansi";
        }
        return switch (dbType.get()) {
            case MSSQL, SYBASE, SAP_IQ -> "tsql";
            // 문자열 안의 backslash 를 escape 로 읽는지는 그 방언이 정한다 — 여기 적어 두면 새 db_type 이 빠진다.
            default -> Dialect.of(dbType.get().toDialect()).tokenizerConfig().backslashEscapes() ? "mysql" : "ansi";
        };
    }

    // 값은 남기지 않는다 — 종류와 수뿐이다(DR-I8).
    private static String summaryOf(ObjectNode rules) {
        StringBuilder summary = new StringBuilder("decoding-rules kinds=");
        rules.fieldNames().forEachRemaining(kind -> summary.append(kind).append(' '));
        ArrayNode columns = rules.path("valuePenalty").path("columns") instanceof ArrayNode a ? a : null;
        if (columns != null) {
            int values = 0;
            for (var column : columns) {
                values += column.path("values").size();
            }
            summary.append("names=").append(columns.size()).append(" values=").append(values);
        }
        return summary.toString().strip();
    }
}
