package com.daquv.quviagent.apps;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.runtime.tool.DeclaredArguments;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 앱과 초안이 부를 수 있는 이 배포 자신의 읽기 도구 — manifest 는 {@link #SERVER} 로 가리킨다.
 *
 * <p>계약: 여기 서는 것은 {@link Read} 뿐이다. 읽기만 하고, 밖에 닿지 않고, 화면을 연 그 사람의 권한을 부를 때마다 스스로 본다 — 그래서
 * 묻지 않고 바로 돈다. 호출마다 감사 두 줄(부름·결과)을 남긴다.
 */
@Component
public class DeploymentReads {

    /** 등록 이름에는 {@code _} 가 설 수 없어 등록한 서버와 겹치지 않는다. */
    public static final String SERVER = "this_deployment";

    /** 도구 하나. */
    public interface Read {

        String name();

        Map<String, Object> schema();

        /** @throws Refused 그 사람이 읽을 수 없거나 인자가 틀렸다 */
        Object read(String person, Map<String, Object> arguments);
    }

    /** 읽지 않은 까닭 — 글은 앱에 그대로 간다. */
    public static final class Refused extends RuntimeException {
        private final String code;

        public Refused(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** 끝 — 거절이면 {@code data} 가 null 이고 {@code text} 가 까닭이다. */
    public record Answer(String text, JsonNode data) {
    }

    private final Map<String, Read> reads;
    private final AuditLog audit;

    public DeploymentReads(List<Read> reads, AuditLog audit) {
        this.reads = reads.stream().collect(Collectors.toUnmodifiableMap(Read::name, r -> r));
        this.audit = audit;
    }

    public boolean offers(String tool) {
        return reads.containsKey(tool);
    }

    /**
     * @param sessionId 초안이 선 대화. 저장한 앱이면 null
     * @param app       부른 앱의 id. 초안이면 null
     */
    public Answer read(String person, String sessionId, String app, String tool, Map<String, Object> arguments) {
        record(person, sessionId, app, tool, AuditEntry.Action.TOOL_CALL, null,
                JsonMappers.DEFAULT.valueToTree(arguments).toString().length(), null);
        String code = ToolResponse.INTERNAL_ERROR;
        Integer bytes = null;
        try {
            Read read = reads.get(tool);
            String undeclared = DeclaredArguments.refusal(tool, read.schema(), arguments);
            if (undeclared != null) {
                code = ToolResponse.INVALID_ARGUMENT;
                return new Answer(ToolResponse.errorMessage(undeclared), null);
            }
            JsonNode data = JsonMappers.DEFAULT.valueToTree(read.read(person, arguments));
            String text = data.toString();
            code = "OK";
            bytes = text.length();
            return new Answer(text, data);
        } catch (Refused e) {
            code = e.code;
            return new Answer(e.getMessage(), null);
        } finally {
            record(person, sessionId, app, tool, AuditEntry.Action.TOOL_RESULT, code, null, bytes);
        }
    }

    private void record(String person, String sessionId, String app, String tool, AuditEntry.Action action, String code,
                        Integer argBytes, Integer resultBytes) {
        audit.record(new AuditEntry(Instant.now(), sessionId, null, person, action, tool, null, code, argBytes, resultBytes,
                app));
    }
}
