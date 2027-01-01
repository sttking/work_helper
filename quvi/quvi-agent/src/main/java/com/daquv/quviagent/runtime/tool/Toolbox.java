package com.daquv.quviagent.runtime.tool;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import lombok.extern.slf4j.Slf4j;

/**
 * 한 턴이 부를 수 있는 도구 목록과 그 실행기들. 모델이 모르는 이름을 부르면 오류 없이 {@code TOOL_NOT_AVAILABLE}
 * 응답을 돌려줘 모델이 다시 고르게 한다.
 *
 * <p>{@link #deferring} 을 건 목록은 {@link #definitions()} 가 부를 때마다 대화에서 읽은 "지금 실을 정의"다 — 펼친 도구는 대화에
 * 남은 {@code LoadTools} 결과가 있는 동안만 선다. 건 뒤의 {@code definitions()}·{@link #offers} 는 대화가 바뀌면 달라진다.
 */
@Slf4j
public final class Toolbox {

    private final List<ToolDefinition> definitions;
    private final List<ToolHandler> handlers;
    private final boolean shapesAnswer;
    /** null 이면 미루는 도구가 없다. */
    private final ToolDeferral deferral;
    private final List<LlmMessage> conversation;
    /** null 이면 먼저 묻게 한 도구가 없다. */
    private final ToolGate gate;

    public Toolbox(List<ToolDefinition> definitions, List<ToolHandler> handlers) {
        this(definitions, handlers, true, null, null, null);
    }

    private Toolbox(List<ToolDefinition> definitions, List<ToolHandler> handlers, boolean shapesAnswer,
                    ToolDeferral deferral, List<LlmMessage> conversation, ToolGate gate) {
        this.definitions = List.copyOf(definitions);
        this.handlers = List.copyOf(handlers);
        this.shapesAnswer = shapesAnswer;
        this.deferral = deferral;
        this.conversation = conversation;
        this.gate = gate;
    }

    /** 같은 도구로 답을 다듬지 않는 목록 — 서브에이전트의 답은 사람에게 가지 않고 부모가 읽는다. */
    public Toolbox withoutAnswerShaping() {
        return new Toolbox(definitions, handlers, false, deferral, conversation, gate);
    }

    /** 같은 도구로, Group 이 먼저 묻게 한 내장 도구는 이 턴의 {@code gate} 에서 사람이 승인한 뒤에만 도는 목록. */
    public Toolbox asking(ToolGate gate) {
        return new Toolbox(definitions, handlers, shapesAnswer, deferral, conversation, gate);
    }

    /**
     * 이 목록의 도구 중 Resident 만 정의째 싣고 나머지는 이름만 싣는다({@link ToolDeferral}). 미루는 도구가 없으면 이 목록 그대로다 —
     * {@code LoadTools} 도 없다.
     *
     * @param conversation 이 루프가 돌리는 대화 그 목록(가변) — 펼친 도구는 여기서 읽는다
     * @param alsoResident 기본값이 미루는 도구라도 정의째 싣는 이름
     */
    public Toolbox deferring(List<LlmMessage> conversation, Collection<String> alsoResident) {
        return deferring(conversation, alsoResident, ToolDeferral.ServerGroups.NONE);
    }

    /** @param servers 붙은 MCP 서버의 도구 — 모두 Deferred 이고 서버마다 한 묶음으로 선다 */
    public Toolbox deferring(List<LlmMessage> conversation, Collection<String> alsoResident,
                             ToolDeferral.ServerGroups servers) {
        ToolDeferral d = ToolDeferral.of(definitions, alsoResident, servers);
        if (!d.active()) {
            return this;
        }
        List<ToolHandler> withLoad = new ArrayList<>(handlers);
        withLoad.add(0, new LoadToolsTool(d, conversation));
        return new Toolbox(definitions, withLoad, shapesAnswer, d, conversation, gate);
    }

    /** system prompt 말미에 미루는 도구의 이름 목록을 붙인다. 미루는 도구가 없으면 {@code prompt} 그대로. */
    public String withCatalog(String prompt) {
        return deferral == null ? prompt : deferral.withCatalog(prompt);
    }

    /** 압축이 요약 head 에 적을, 펼쳐 쓰고 있던 도구의 줄. 없으면 빈 글. */
    public String carriedLine(List<LlmMessage> folded, List<LlmMessage> kept) {
        return deferral == null ? "" : deferral.carriedLine(folded, kept);
    }

    /** 이름만 싣는 도구의 이름 — 미루지 않으면 빈 목록. */
    public List<String> deferredNames() {
        return deferral == null ? List.of() : deferral.deferredNames();
    }

    /** 이 호출의 결과에 모델이 읽을 것이 없는가 — 호출을 맡을 실행기({@link #dispatch} 와 같은 첫 실행기)가 답한다. 모르는 이름은 아니다. */
    public boolean leavesNothingToRead(ToolCall call) {
        if (!offers(call.getName())) {
            return false;
        }
        Map<String, Object> args = call.getArguments();
        if (args != null && args.containsKey(ToolCall.PARSE_ERROR_KEY)) {
            return false;
        }
        // 사람이 거절할 수 있는 호출의 결과는 읽어야 한다.
        if (gate != null && gate.asksFirst(call.getName())) {
            return false;
        }
        return handlers.stream().filter(h -> h.canHandle(call.getName())).findFirst()
                .map(h -> h.leavesNothingToRead(call.getName(), args)).orElse(false);
    }

    /** 이 호출을 맡을 실행기가 스스로 정한 기한 — {@link ToolHandler#waits}. */
    public Duration waits(ToolCall call) {
        return handlers.stream().filter(h -> h.canHandle(call.getName())).findFirst().map(ToolHandler::waits).orElse(Duration.ZERO);
    }

    /** 이 목록의 실행기 중 {@code type} 인 것 — 턴이 끝난 뒤 그 도구가 남긴 것을 읽는 데 쓴다. */
    public <T extends ToolHandler> Optional<T> handler(Class<T> type) {
        return handlers.stream().filter(type::isInstance).map(type::cast).findFirst();
    }

    /** 마지막 답 글을 다듬는다. 다듬는 도구가 없으면 null. */
    public AnswerShaper.Shaped shapeAnswer(String text) {
        if (!shapesAnswer) {
            return null;
        }
        for (ToolHandler handler : handlers) {
            if (handler instanceof AnswerShaper shaper) {
                return shaper.shape(text);
            }
        }
        return null;
    }

    /**
     * 그 호출이 SQL 로 밝힌 인자({@code contentMediaType: application/sql})에 넣은 문장 — 화면이 SQL 로 보인다. 없으면 null.
     * 미뤄 둔 도구도 정의를 본다.
     */
    public String sqlOf(ToolCall call) {
        if (call == null || call.getArguments() == null) {
            return null;
        }
        for (ToolDefinition d : definitions) {
            Map<String, Object> schema = d.getParameters();
            if (!d.getName().equals(call.getName()) || schema == null
                    || !(schema.get("properties") instanceof Map<?, ?> props)) {
                continue;
            }
            for (Map.Entry<?, ?> prop : props.entrySet()) {
                if (prop.getValue() instanceof Map<?, ?> p && McpToolSpec.SQL_MEDIA_TYPE.equals(p.get("contentMediaType"))
                        && call.getArguments().get(String.valueOf(prop.getKey())) instanceof String sql
                        && !sql.isBlank()) {
                    return sql;
                }
            }
        }
        return null;
    }

    /** 끝난 호출의 결과를 Tool Screen 이 그리도록 두었는가({@link ToolHandler#keptResult}). */
    public boolean keptResult(ToolCall call) {
        return call != null && handlers.stream().anyMatch(h -> h.keptResult(call.getId()));
    }

    /** 끝난 호출의 결과를 그리는 MCP Apps 화면의 주소({@link ToolHandler#screenOf}). 없으면 null. */
    public String screenOf(ToolCall call) {
        if (call == null) {
            return null;
        }
        for (ToolHandler handler : handlers) {
            String screen = handler.screenOf(call.getId());
            if (screen != null) {
                return screen;
            }
        }
        return null;
    }

    public List<ToolDefinition> definitions() {
        return deferral == null ? definitions : deferral.activeTools(conversation);
    }

    public boolean offers(String toolName) {
        if (toolName == null) {
            return false;
        }
        // 대화를 읽는 것은 미루는 도구를 물을 때뿐이다 — 함께 도는 호출(delegate)이 다른 스레드에서 이것을 부르는 동안 루프가 대화에
        // 결과를 붙이므로, 미루지 않는 도구의 물음은 대화를 건드리지 않는다.
        List<ToolDefinition> standing = deferral != null && deferral.isDeferred(toolName) ? definitions() : definitions;
        return standing.stream().anyMatch(d -> toolName.equals(d.getName()))
                || (deferral != null && deferral.isLoadTools(toolName) && ToolDeferral.LOAD_TOOLS.equals(toolName));
    }

    /** 이 이름의 도구가 {@link ToolHandler#parallel()} 인가. 광고하지 않은 이름은 false. */
    public boolean isParallel(String toolName) {
        return offers(toolName) && handlers.stream().anyMatch(h -> h.canHandle(toolName) && h.parallel());
    }

    /** 이 호출을 실행하고 모델에게 줄 결과 글을 돌려준다. 던지지 않는다 — 인터럽트(취소)만 {@code INTERRUPTED} 로 돌려준다. */
    public String dispatch(WorkflowControl control, ToolCall call) {
        String name = call.getName();
        Map<String, Object> args = call.getArguments();
        if (args != null && args.containsKey(ToolCall.PARSE_ERROR_KEY)) {
            return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR,
                    "The arguments of " + name + " could not be read as JSON. Call it again with valid JSON arguments.");
        }
        // 광고한 도구만 부를 수 있다 — 모델이 이름을 지어내거나 목록에서 빠진 도구를 불러도 실행기까지 가지 않는다.
        if (!offers(name)) {
            if (deferral != null && deferral.isDeferred(name)) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Tool '" + name + "' is deferred — call "
                        + ToolDeferral.LOAD_TOOLS + " with names [\"" + name + "\"] first, then call it again.");
            }
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                    "No tool named '" + name + "' is available. Use one of the tools you were given.");
        }
        for (ToolHandler handler : handlers) {
            if (!handler.canHandle(name)) {
                continue;
            }
            String refused = handler.judgesUndeclaredArguments(name) ? null
                    : DeclaredArguments.refusal(name, schemaOf(name), args);
            if (refused != null) {
                return refused;
            }
            try {
                Map<String, Object> given = args == null ? Map.of() : args;
                if (gate == null || !gate.asksFirst(name) || handler.asksAtGate()) {
                    return handler.execute(control, call.getId(), name, given);
                }
                return gate.askFirstThenRun(control, call.getId(), name, given,
                        () -> handler.execute(control, call.getId(), name, given));
            } catch (Exception e) {
                if (control.isCancelled()) {
                    return ToolResponse.error(ToolResponse.INTERRUPTED, control.stopCause().interrupted());
                }
                log.warn("tool {} failed: {}", name, e.toString());
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The tool failed: " + e.getMessage());
            }
        }
        return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "No handler for tool '" + name + "'.");
    }

    private Map<String, Object> schemaOf(String name) {
        return definitions.stream().filter(d -> name.equals(d.getName())).findFirst().map(ToolDefinition::getParameters)
                .orElse(null);
    }

    public static Toolbox of(List<ToolDefinition> definitions, ToolHandler... handlers) {
        return new Toolbox(new ArrayList<>(definitions), List.of(handlers));
    }
}
