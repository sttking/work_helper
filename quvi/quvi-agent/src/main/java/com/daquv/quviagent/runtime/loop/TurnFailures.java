package com.daquv.quviagent.runtime.loop;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmErrorNotice;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.ProviderReason;
import com.daquv.quviagent.mcp.McpFailures;
import com.daquv.quviagent.ops.log.LogSecretMasker;
import com.daquv.quviagent.sandbox.NotBrought;

/**
 * 턴 안의 실패를 화면의 한 줄({@link Entry.Failure})로 — 어느 쪽이 왜. LLM 은 quvi-data 와 같은 분류({@link LlmErrorNotice})를 쓰고,
 * MCP Server 는 HTTP status 와 전송 실패로 같은 이름의 이유에 맞춘다.
 *
 * <p>함정: 예외의 message 를 싣지 않는다 — provider·MCP Server 가 준 응답 본문이 들어 있고 키가 되풀이되기도 한다. 원문은 로그에만
 * 남긴다. 싣는 것은 LLM 이 4xx 로 거절하며 적은 사유 한 줄({@link ProviderReason})뿐이다.
 */
public final class TurnFailures {

    static final String AUTH = "auth";
    static final String RATE_LIMIT = "rate_limit";
    static final String TIMEOUT = "timeout";
    static final String CONTEXT_OVERFLOW = "context_overflow";
    static final String CONNECTION = "connection";
    static final String PROVIDER = "provider";
    static final String OTHER = "other";
    static final String MOVED = "moved";
    static final String BACKGROUND_ENDED = "background_ended";
    static final String BACKGROUND_ENDED_BY_REOPENING = "background_ended_by_reopening";
    static final String FILE_TOO_LARGE = "file_too_large";
    static final String FILE_NO_ROOM = "file_no_room";
    static final String FILE_NOT_KEPT = "file_not_kept";
    static final String FILE_UNREADABLE = "file_unreadable";
    static final String FILE_CHANGED_BY_PERSON = "file_changed_by_person";
    static final String FILES_UNAVAILABLE = "files_unavailable";
    static final String STARTED_OVER = "started_over";
    private static final Set<String> LEFT_IN_SANDBOX = Set.of(FILE_TOO_LARGE, FILE_NO_ROOM, FILE_NOT_KEPT, FILE_UNREADABLE,
            FILES_UNAVAILABLE);
    static final String SILENCE = OrchestratorEvent.WorkflowCompleted.SILENCE;
    static final String OUT_OF_MEMORY = OrchestratorEvent.WorkflowCompleted.OUT_OF_MEMORY;

    private static final int DETAIL_CHARS = 300;
    private static final int FILES_NAMED = 5;
    private static final int LOG_CAUSE_CHARS = 500;

    private TurnFailures() {
    }

    /** 턴을 끝낸 LLM 호출의 실패. {@code provider} 는 설정의 provider 이름(modelType). */
    public static Entry.Failure llm(String provider, Throwable cause) {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_LLM, provider == null ? "" : provider, llmReason(cause),
                httpStatus(cause), false, ProviderReason.of(cause));
    }

    /** MCP Server 가 도구 목록을 내지 못한 실패 — 턴은 그 서버의 도구 없이(또는 직전 목록으로) 계속한다. */
    public static Entry.Failure mcp(String server, Throwable cause) {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_MCP, server == null ? "" : server, mcpReason(cause),
                httpStatus(cause), true);
    }

    /** 루프 밖에서 예기치 않게 죽은 턴 — 원인은 로그에만 남고, 사람에게는 오류 ID(Workflow id)만 간다. */
    public static Entry.Failure turn(String workflowId) {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_TURN, workflowId == null ? "" : workflowId, OTHER, null,
                false);
    }

    /** 대화를 돌리던 것이 지금 설 수 없어 다른 것이 이어 받았다 — 턴은 계속한다. 이름은 계약의 것({@code native|claude|codex})이다. */
    public static Entry.Failure moved(String from, String to) {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_ORCHESTRATOR, from, MOVED, null, true, to);
    }

    /** 턴의 사람이 바뀌어 앞 사람이 샌드박스에 남긴 백그라운드 작업을 끝냈다 — 턴은 계속한다. 누구의 것이었는지는 싣지 않는다. */
    public static Entry.Failure backgroundEnded() {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_SANDBOX, "", BACKGROUND_ENDED, null, true);
    }

    /** 세션을 다시 열어야 해서 같은 사람이 남긴 백그라운드 작업이 끝났다 — 턴은 계속한다. */
    public static Entry.Failure backgroundEndedByReopening() {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_SANDBOX, "", BACKGROUND_ENDED_BY_REOPENING, null, true);
    }

    /** 오케스트레이터의 기록이 없거나 잘려 지금까지의 대화를 넘기고 새 기록으로 시작했다 — 턴은 계속한다. */
    public static Entry.Failure startedOver() {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_SANDBOX, "", STARTED_OVER, null, true);
    }

    /** {@code outputs/} 에 있지만 사람에게 닿지 못한 파일들 — 까닭마다 한 줄이고, 턴은 계속한다. */
    public static List<Entry.Failure> notBrought(List<NotBrought> files) {
        Map<String, List<String>> named = new LinkedHashMap<>();
        Map<String, NotBrought> grouped = new HashMap<>();
        for (NotBrought file : files) {
            String reason = switch (file.reason()) {
                case TOO_LARGE -> FILE_TOO_LARGE;
                case NO_ROOM -> FILE_NO_ROOM;
                case NAME, REFUSED -> FILE_NOT_KEPT;
                case UNREADABLE -> FILE_UNREADABLE;
                case CHANGED_BY_PERSON -> FILE_CHANGED_BY_PERSON;
                case UNAVAILABLE -> FILES_UNAVAILABLE;
            };
            List<String> names = named.computeIfAbsent(reason, r -> new ArrayList<>());
            if (file.unnamed() > 0) {
                grouped.put(reason, file);
            } else if (file.name() != null) {
                names.add(file.reason() == NotBrought.Reason.TOO_LARGE ? file.name() + " (" + NotBrought.megabytes(file.sizeBytes())
                        + " > " + NotBrought.megabytes(file.limitBytes()) + ")" : file.name());
            }
        }
        List<Entry.Failure> lines = new ArrayList<>();
        named.forEach((reason, names) -> lines.add(new Entry.Failure(newId(), Entry.Failure.SIDE_SANDBOX, "", reason, null, true,
                detail(names, grouped.get(reason)))));
        return lines;
    }

    private static String detail(List<String> names, NotBrought grouped) {
        if (names.isEmpty()) {
            return grouped == null ? null : grouped.name();
        }
        int more = Math.max(0, names.size() - FILES_NAMED) + (grouped == null ? 0 : grouped.unnamed());
        return String.join(", ", names.subList(0, Math.min(FILES_NAMED, names.size()))) + (more > 0 ? " +" + more : "");
    }

    /** 이 턴이 만들었지만 샌드박스를 나오지 못한 것 — 사람에게 보이는 이름. 어느 파일인지 모르면 {@code outputs/} 다. */
    public static List<String> leftInSandbox(List<Entry> entries) {
        return entries.stream().filter(Entry.Failure.class::isInstance).map(Entry.Failure.class::cast)
                .filter(f -> Entry.Failure.SIDE_SANDBOX.equals(f.side()) && LEFT_IN_SANDBOX.contains(f.reason()))
                .map(f -> f.detail() == null ? "outputs/" : f.detail()).distinct().toList();
    }

    /**
     * Claude Code·Codex 가 돌리던 턴의 실패. 오케스트레이터의 말은 한 줄로 줄이고 비밀로 보이는 값을 가려 싣는다.
     *
     * @param name   계약의 이름({@code claude|codex})
     * @param reason {@link OrchestratorEvent.WorkflowCompleted#failureReason()}
     * @param error  오케스트레이터가 준 말. 없으면 null
     */
    public static Entry.Failure orchestrator(String name, String reason, String error) {
        return new Entry.Failure(newId(), Entry.Failure.SIDE_ORCHESTRATOR, name, reason == null ? OTHER : reason, null,
                false, oneLine(error));
    }

    private static String oneLine(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String flat = LogSecretMasker.mask(text.strip().replaceAll("\\s+", " "));
        return flat.length() > DETAIL_CHARS ? flat.substring(0, DETAIL_CHARS) + "..." : flat;
    }

    /** 이 줄의 영어 한 줄 — 턴의 오류 message 와 로그에 쓴다. 화면은 {@code code}·{@code source} 로 자기 문장을 만든다. */
    public static String line(Entry.Failure failure) {
        if (Entry.Failure.SIDE_TURN.equals(failure.side())) {
            return "The turn failed unexpectedly (" + failure.source() + ")";
        }
        if (Entry.Failure.SIDE_SANDBOX.equals(failure.side()) && !BACKGROUND_ENDED.equals(failure.reason())) {
            return switch (failure.reason()) {
                case BACKGROUND_ENDED_BY_REOPENING -> "Background work left running was ended because the conversation had to be "
                        + "opened again; the files are still there";
                case STARTED_OVER -> "This conversation's workspace was cleaned up, so it started over. A summary of the earlier "
                        + "conversation was handed over, but tool results and the files in the working folder are not remembered";
                case FILE_TOO_LARGE -> "Files over the size limit were not attached: " + failure.detail();
                case FILE_NO_ROOM -> "The server is short of free storage, so these files were not attached and stay in the sandbox: "
                        + failure.detail();
                case FILE_CHANGED_BY_PERSON -> "You saved these files while the agent was changing them. Yours stand and the agent's are "
                        + "kept among the earlier versions: " + failure.detail();
                case FILE_NOT_KEPT -> "Files whose name cannot be kept were not attached: " + failure.detail();
                case FILE_UNREADABLE -> "Files or folders the sandbox could not read were not attached: " + failure.detail();
                default -> "The files this turn made could not be brought out of the sandbox; they are still in it"
                        + (failure.detail() == null ? "" : ": " + failure.detail());
            };
        }
        if (Entry.Failure.SIDE_SANDBOX.equals(failure.side())) {
            return "Background work left running was ended when the person asking changed; the files are still there";
        }
        if (Entry.Failure.SIDE_ORCHESTRATOR.equals(failure.side()) && !MOVED.equals(failure.reason())) {
            return failure.source() + (OUT_OF_MEMORY.equals(failure.reason())
                    ? " was stopped because the conversation's sandbox ran out of memory"
                    : SILENCE.equals(failure.reason()) ? " was stopped for silence"
                    : " stopped before the turn was done") + (failure.detail() == null ? "" : " — " + failure.detail());
        }
        if (Entry.Failure.SIDE_ORCHESTRATOR.equals(failure.side())) {
            return failure.source() + " is not available right now; this conversation continues on " + failure.detail();
        }
        String who = Entry.Failure.SIDE_LLM.equals(failure.side()) ? "LLM (" + failure.source() + ")"
                : "MCP Server " + failure.source();
        String why = switch (failure.reason()) {
            case AUTH -> "authentication failed";
            case RATE_LIMIT -> "rate limited";
            case TIMEOUT -> "timed out";
            case CONTEXT_OVERFLOW -> "context too long";
            case CONNECTION -> "connection failed";
            case PROVIDER -> "server error";
            default -> "failed";
        };
        String status = failure.status() == null ? "" : " (" + failure.status() + ")";
        String detail = failure.detail() == null ? "" : " — " + failure.detail();
        return who + ": " + why + status + detail;
    }

    /** 죽은 턴을 운영 도구(GetAgentLog)로 읽히게 하는 로그 한 줄. 질문·답·도구 결과는 싣지 않는다. */
    public static String logLine(String workflowId, String sessionId, String user, String kind, String cause) {
        String flat = cause == null ? "" : cause.replaceAll("[\\r\\n]+", " ");
        if (flat.length() > LOG_CAUSE_CHARS) {
            flat = flat.substring(0, LOG_CAUSE_CHARS) + "...";
        }
        return "TURN FAILED workflow=" + workflowId + " session=" + sessionId + " user=" + user + " kind=" + kind + " cause="
                + flat;
    }

    /** 화면이 문장을 고르는 열린 문자열 — {@code failure.<side>.<reason>}. */
    public static String code(Entry.Failure failure) {
        return "failure." + failure.side() + "." + failure.reason();
    }

    static String llmReason(Throwable cause) {
        if (ContextOverflowException.isCausedBy(cause)) {
            return CONTEXT_OVERFLOW;
        }
        LlmErrorNotice.Kind kind = LlmErrorNotice.kindOf(cause);
        if (kind == null) {
            return OTHER;
        }
        return switch (kind) {
            case AUTH -> AUTH;
            case RATE_LIMIT -> RATE_LIMIT;
            case TIMEOUT -> TIMEOUT;
            case CONNECTION -> CONNECTION;
            case PROVIDER -> PROVIDER;
        };
    }

    static String mcpReason(Throwable cause) {
        int status = mcpStatus(cause);
        if (status == 401 || status == 403) {
            return AUTH;
        }
        if (status == 429) {
            return RATE_LIMIT;
        }
        if (status == 408 || status == 504) {
            return TIMEOUT;
        }
        if (status == 502 || status == 503) {
            return CONNECTION;
        }
        if (status >= 500) {
            return PROVIDER;
        }
        if (status > 0) {
            return OTHER;
        }
        for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return TIMEOUT;
            }
        }
        for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof IOException) {
                return CONNECTION;
            }
        }
        return OTHER;
    }

    private static Integer httpStatus(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof LlmHttpException http && http.getStatusCode() > 0) {
                return http.getStatusCode();
            }
            if (t instanceof LlmException) {
                return null;
            }
        }
        int status = mcpStatus(cause);
        return status > 0 ? status : null;
    }

    private static int mcpStatus(Throwable cause) {
        return McpFailures.httpStatusOf(cause);
    }

    private static String newId() {
        return "failure-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
