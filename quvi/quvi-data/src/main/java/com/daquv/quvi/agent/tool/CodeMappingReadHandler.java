package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CodeMappingReadArgs;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.service.sl.codemapping.CodeCollectionLog;
import org.springframework.http.ResponseEntity;

/**
 * ListCodeMappingRuns — Code Mapping 하나의 수집(쿼리·Operator·일정)과 최근 회차. Code Mappings 화면과 같은 컨트롤러를 불러 역할·범위
 * 판정이 화면과 같다.
 */
public class CodeMappingReadHandler extends AbstractToolHandler<ToolState, CodeMappingReadArgs> {

    private final CodeMappingController controller;

    public CodeMappingReadHandler(CodeMappingController controller) {
        super(CodeMappingReadArgs.class);
        this.controller = controller;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_CODE_MAPPING_RUNS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, CodeMappingReadArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        return collection(versionId, args == null ? new CodeMappingReadArgs(null) : args);
    }

    private String collection(Long versionId, CodeMappingReadArgs args) {
        String hint = strip(args.columnHint());
        if (hint == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "columnHint is required — a `mappings[].columnHint` from RetrieveCodeMapping");
        }
        List<CodeMappingDto> all = mappings(controller, versionId);
        CodeMappingDto m = find(all, hint);
        if (m == null) {
            return notFound(all, hint);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("columnHint", m.getColumnHint());
        if (m.getCollectionQuery() == null || m.getCollectionQuery().isBlank()) {
            data.put("message", "This Code Mapping has no collection query: its names are the ones entered by hand only,"
                    + " and nothing is collected.");
            data.put("manualValueCount", m.getManualValueCount());
            return ToolResponse.success(data);
        }
        data.put("collectionQuery", m.getCollectionQuery().strip());
        data.put("collectionOperator", m.getCollectionOperatorUserId());
        data.put("schedule", m.getSchedule());
        data.put("lastCollectedAt", text(m.getLastCollectedAt()));
        data.put("lastCollectionStatus", m.getLastCollectionStatus());
        data.put("lastCollectionMessage", m.getLastCollectionMessage());
        data.put("autoValueCount", m.getAutoValueCount());
        data.put("manualValueCount", m.getManualValueCount());
        data.put("nextCollectionAt", text(m.getNextCollectionAt()));
        data.put("nextScheduledAt", text(m.getNextScheduledAt()));
        data.values().removeIf(Objects::isNull);
        // 다음 회차는 active main 의 행에만 있다 — Branch 의 시점은 merge 뒤에 돈다. 없는 것을 "안 돈다" 로 읽지 않게 말한다.
        if (m.getNextCollectionAt() == null && !"manual".equalsIgnoreCase(String.valueOf(m.getSchedule()))) {
            data.put("note", "No next run is shown: automatic collection runs only active main's schedules, so a"
                    + " schedule on a Branch runs after it is merged.");
        }
        List<CodeCollectionLog.Entry> entries = dataOf(controller.collectionLog(m.getId()));
        List<Map<String, Object>> runs = new ArrayList<>();
        for (CodeCollectionLog.Entry e : entries == null ? List.<CodeCollectionLog.Entry>of() : entries) {
            Map<String, Object> run = new LinkedHashMap<>();
            run.put("at", text(e.at()));
            run.put("by", e.by() == null ? "automatic" : e.by());
            run.put("status", e.status());
            run.put("count", e.count());
            run.put("message", e.message());
            run.values().removeIf(Objects::isNull);
            runs.add(run);
        }
        data.put("recentRuns", runs);
        return ToolResponse.success(data);
    }

    /** 이 version 의 Code Mapping 전부 — 화면의 목록과 같은 컨트롤러로 읽어 읽는 사람의 판정이 같다. */
    static List<CodeMappingDto> mappings(CodeMappingController controller, Long versionId) {
        List<CodeMappingDto> all = dataOf(controller.list(null, versionId));
        return all == null ? List.of() : all;
    }

    /** @return columnHint 가 꼭 같은 것, 없으면 대소문자만 다른 것. 둘 다 없으면 null */
    static CodeMappingDto find(List<CodeMappingDto> all, String hint) {
        return all.stream().filter(m -> hint.equals(m.getColumnHint())).findFirst()
                .orElseGet(() -> all.stream().filter(m -> hint.equalsIgnoreCase(m.getColumnHint()))
                        .findFirst().orElse(null));
    }

    static String notFound(List<CodeMappingDto> all, String hint) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Code Mapping with columnHint " + hint
                + " on this Version — its Code Mappings are " + all.stream().map(CodeMappingDto::getColumnHint).toList());
    }

    static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }

    static String strip(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String text(Object time) {
        return time == null ? null : time.toString();
    }
}
