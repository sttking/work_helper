package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.GetLogArgs;
import com.daquv.quvi.service.log.SlowEventReader;
import com.daquv.quvi.service.log.LogSourceService;
import com.daquv.quvi.service.log.LogSourceService.LogReadRequest;
import com.daquv.quvi.service.log.LogSourceService.LogReadResult;
import com.daquv.quvi.service.workspace.ReadBudget;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
public class GetLogHandler extends AbstractToolHandler<ToolState, GetLogArgs> {

    static final String LINES_VIEW = "lines";
    static final String SLOW_EVENTS_VIEW = "slowEvents";

    private static final Set<String> SLOW_EVENTS_TAKES = Set.of("view", "sourceName", "limit", "kind", "offset");

    private final LogSourceService logSourceService;
    private final ReadBudget fallbackBudget;
    private final SlowEventReader slowEvents;

    /** @param fallbackBudget turn 시작에 모델의 예산이 정해지지 않은 호출이 쓰는 예산(fallback 창) */
    public GetLogHandler(LogSourceService logSourceService, ReadBudget fallbackBudget) {
        this(logSourceService, fallbackBudget, null);
    }

    /** @param slowEvents null 이면 view slowEvents 를 거절한다 */
    public GetLogHandler(LogSourceService logSourceService, ReadBudget fallbackBudget, SlowEventReader slowEvents) {
        super(GetLogArgs.class);
        this.logSourceService = logSourceService;
        this.fallbackBudget = fallbackBudget;
        this.slowEvents = slowEvents;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.GET_LOG.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, GetLogArgs args) {
        String view = args.view() == null || args.view().isBlank() ? LINES_VIEW : args.view().strip();
        if (SLOW_EVENTS_VIEW.equals(view)) {
            return slowEvents(args, (state.getReadBudget() != null ? state.getReadBudget() : fallbackBudget).chars());
        }
        if (!LINES_VIEW.equals(view)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "view `" + view + "` is not one of [" + LINES_VIEW + ", " + SLOW_EVENTS_VIEW + "]");
        }
        if (args.limit() != null || args.kind() != null || args.offset() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "limit, kind and offset go only with view " + SLOW_EVENTS_VIEW);
        }
        if (args.sourceName() == null || args.sourceName().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "sourceName is required");
        }
        int maxChars = (state.getReadBudget() != null ? state.getReadBudget() : fallbackBudget).chars();
        LogReadResult result = logSourceService.read(
                new LogReadRequest(args.sourceName(), args.command()), maxChars);

        if (result.error() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, result.error());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sourceName", result.sourceName());
        data.put("instance", result.instance());
        data.put("heldEvents", result.heldEvents());
        data.put("lineCount", result.lineCount());
        data.put("truncated", result.truncated());
        if (result.truncated()) {
            data.put("omittedLines", result.omittedLines());
        }
        data.put("output", result.output());
        return ToolResponse.success(data);
    }

    // Slow Log 화면이 읽는 것 — 한 소스의 ring 에서 지연 신호(kind=ERROR 면 ERROR 줄)를 최근 것부터, 모든 소스의 지금 든 줄 수와 함께.
    private String slowEvents(GetLogArgs args, int budgetChars) {
        if (slowEvents == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "view " + SLOW_EVENTS_VIEW
                    + " is not available on this server.");
        }
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("view", args.view());
        given.put("sourceName", args.sourceName());
        given.put("command", args.command());
        given.put("limit", args.limit());
        given.put("kind", args.kind());
        given.put("offset", args.offset());
        try {
            ReadToolResponse.rejectUntaken(SLOW_EVENTS_VIEW, given, SLOW_EVENTS_TAKES);
            String source = ReadToolResponse.require(SLOW_EVENTS_VIEW, "sourceName",
                    args.sourceName() == null || args.sourceName().isBlank() ? null : args.sourceName().strip());
            List<SlowEventReader.SourceState> sources = slowEvents.sources();
            List<String> names = sources.stream().map(SlowEventReader.SourceState::name).toList();
            if (!names.contains(source)) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "sourceName `" + source + "` is not one of " + names);
            }
            boolean errors = ReadToolResponse.oneOf("kind", args.kind() == null || args.kind().isBlank() ? null
                    : args.kind().strip(), List.of(SlowEventReader.ERROR_KIND)) != null;
            int limit = args.limit() == null ? SlowEventReader.DEFAULT_LIMIT : args.limit();
            if (limit < 1 || limit > SlowEventReader.MAX_LIMIT) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "limit must be from 1 to " + SlowEventReader.MAX_LIMIT);
            }
            return ReadToolResponse.read(SLOW_EVENTS_VIEW, args.offset(), Math.max(ReadToolResponse.WINDOW, budgetChars),
                    () -> {
                        Map<String, Object> body = new LinkedHashMap<>();
                        body.put("events", errors ? slowEvents.recentErrors(limit, source) : slowEvents.recent(limit, source));
                        body.put("sources", sources);
                        return body;
                    });
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }
}
