package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.service.SettingService;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;

/** 정방향 MCP 표면들이 같이 쓰는 {@code tools/call} 결과 포장과 인자 읽기. */
final class McpToolSupport {

    private McpToolSupport() {}

    /** {@link #universeChange} 가 사유를 돌려줄 때 client 에 내는 문장 — tools/call 과 branch prompt 가 같이 쓴다. */
    static final String UNIVERSE_CHANGED_TEXT = "This operator's Universe changed after this MCP session started, so the "
            + "session's Semantic Layer Branch belongs to another Universe. Refusing the call so that it "
            + "cannot mix the two. Ask the user to reconnect the quvi-bot MCP server; the new session "
            + "starts in the current Universe.";

    /**
     * session 이 initialize 때 푼 Universe 를 그 사람이 떠났으면 거절 사유(로그·Audit Log 용), 그대로면 {@code null}.
     *
     * <p>pin·채널 포인터·fork 는 session 의 Universe 를 본다 — 활동마다 TTL 이 늘어나는 session 이 Universe 재배정보다 오래
     * 살 수 있으니, 그 셋을 건드리는 입구는 모두 이것을 먼저 묻는다. 새 Universe 로 조용히 옮기지 않는다: 이 표면엔 그것을 볼
     * 화면이 없다.
     */
    static String universeChange(McpSession session, SettingService settingService) {
        Long current = settingService.universeIdOf(session.getUserId());
        return Objects.equals(current, session.getUniverseId()) ? null
                : "universe changed: session universeId=" + session.getUniverseId() + ", current universeId=" + current;
    }

    /** MCP 관례 — tool 실패는 JSON-RPC error 가 아니라 {@code result.isError}. */
    static JsonNode toolResult(ObjectMapper mapper, String text, boolean isError) {
        ObjectNode result = mapper.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", text);
        result.put("isError", isError);
        return result;
    }

    /**
     * tool 실패를 결과 문장으로 — 호출자가 고칠 수 있는 거절(4xx·인자 오류·사용자 조치·provider 안내)은 그 문장 그대로,
     * 그 밖은 원문 대신 일반 문장과 오류 ID 다. 원문(DB driver·내부 주소)은 호출부가 로그에 남긴다.
     */
    static String errorText(Throwable e) {
        String refusal = GlobalExceptionHandler.argumentRefusalMessage(e);
        if (refusal != null) {
            return refusal;
        }
        return AgentExceptions.operatorMessage(e, AgentExceptions.currentReferenceId());
    }

    /** {@link #errorText} 가 그 문장을 그대로 내는 거절인가 — 아니면 원문은 호출부의 로그 줄에만 남는다. */
    static boolean isRefusal(Throwable e) {
        return GlobalExceptionHandler.argumentRefusalMessage(e) != null || AgentExceptions.isWrittenForUser(e);
    }

    /**
     * 거절({@link #isRefusal})을 로그에 적을 말. DB(DB Proxy 가 실어 온 것 포함)가 문장을 거부한 원문은 문장 조각과 조건 값을
     * 되풀이하므로 원문 길이·SQLState·원인 type·던진 자리만 낸다 — 원문은 응답({@link #errorText})에만 싣는다.
     */
    static String loggableRefusal(Throwable e) {
        // 소스가 갈린 문장은 조각의 DB 거부를 cause 없이 메시지에만 실은 INVALID_INPUT 으로 올린다 — 같은 모양의 다른 거절과 가를 수 없다.
        boolean refusedByDb = e instanceof BusinessException refusal
                && refusal.getExceptionMessage() == ExceptionMessage.INVALID_INPUT
                && !(e instanceof RefusedBeforeExecutionException);
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            refusedByDb |= t instanceof StatementRefusedException
                    || (t instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED);
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        if (!refusedByDb) {
            return e.getMessage();
        }
        StackTraceElement[] stack = e.getStackTrace();
        return "DB 거부 원문 생략 (chars=" + (e.getMessage() == null ? 0 : e.getMessage().length())
                + ", sqlState=" + (sqlError == null ? null : sqlError.getSQLState()) + ", causes=" + causes
                + ", at=" + (stack.length == 0 ? null : stack[0]) + ")";
    }

    /** {@link ToolDefinition} 을 MCP {@code tools/list} 의 tool 항목으로 — parameters 가 없으면 빈 object schema. */
    static ObjectNode toMcpTool(ObjectMapper mapper, ToolDefinition def) {
        ObjectNode tool = mapper.createObjectNode();
        tool.put("name", def.getName());
        tool.put("description", def.getDescription());
        tool.set("inputSchema", def.getParameters() == null
                ? mapper.createObjectNode().put("type", "object") : mapper.valueToTree(def.getParameters()));
        return tool;
    }

    /** 대소문자를 가리지 않는 이름 집합 — 호출부가 더 담을 수 있게 수정 가능하다. 잠그려면 호출부가 감싼다. */
    static Set<String> caseInsensitiveNames(String... names) {
        Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(List.of(names));
        return set;
    }

    /** ToolResponse JSON({@code {"success":bool,...}})에서 tool-level 실패를 감지. 파싱 실패면 성공으로 간주. */
    static boolean isToolResponseError(ObjectMapper mapper, String raw) {
        try {
            JsonNode node = mapper.readTree(raw);
            return node.has("success") && !node.get("success").asBoolean(true);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * {@code raw} 의 첫 JSON 자리에 {@code envelope} 를 넣은 글 — 뒤에 붙은 글(Tool Tuning 의 응답 규칙, 감싸지 않은 본문)은 그대로 남는다.
     * 계약: {@code raw} 는 JSON 으로 시작한다.
     */
    static String withEnvelope(ObjectMapper mapper, String raw, JsonNode envelope) {
        try (JsonParser parser = mapper.createParser(raw)) {
            parser.readValueAsTree();
            return serialize(mapper, envelope) + raw.substring((int) parser.currentLocation().getCharOffset());
        } catch (IOException e) {
            throw new IllegalStateException("MCP 응답의 JSON 을 읽지 못했습니다", e);
        }
    }

    static String serialize(ObjectMapper mapper, JsonNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("MCP 응답 직렬화 실패", e);
        }
    }

    static String stringArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    /** 정수 인자 — 없음({@code value}·{@code error} 둘 다 null), 값, 거절 사유({@code error}) 중 하나다. */
    record IntArg(Integer value, String error) {
        boolean absent() {
            return value == null && error == null;
        }

        int or(int fallback) {
            return value == null ? fallback : value;
        }
    }

    /**
     * 숫자도 숫자 문자열도 받되, 값이 int 와 정확히 같을 때만 받는다({@code 2.0} 은 2). 소수·int 범위 밖·공백·boolean 은
     * 거절 사유다 — 잘라 받으면({@code 4294967296} → 0) 엉뚱한 항목을 오류 없이 읽는다.
     */
    static IntArg intArg(Map<?, ?> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return new IntArg(null, null);
        }
        BigDecimal number = null;
        if (value instanceof Number || value instanceof String) {
            try {
                number = new BigDecimal(value.toString().trim());
            } catch (NumberFormatException e) {
                // number 가 null 로 남아 아래에서 거절된다
            }
        }
        if (number == null || number.stripTrailingZeros().scale() > 0) {
            return new IntArg(null, "'" + key + "' must be an integer");
        }
        try {
            return new IntArg(number.intValueExact(), null);
        } catch (ArithmeticException e) {
            return new IntArg(null, "'" + key + "' must be an integer from " + Integer.MIN_VALUE + " to "
                    + Integer.MAX_VALUE);
        }
    }
}
