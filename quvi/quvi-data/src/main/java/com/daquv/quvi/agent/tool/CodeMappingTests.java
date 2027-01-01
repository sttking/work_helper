package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.tool.dto.CodeMappingCardArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CollectionPreviewDto;
import com.daquv.quvi.dto.codemapping.SchedulePreviewDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.tool.ToolResponse;
import org.springframework.http.HttpStatus;

/**
 * EditCodeMappings op test — 저장 전의 일정과 수집 쿼리를 Code Mappings 화면의 미리보기와 같은 컨트롤러로 돌려 본다. 아무것도 쓰지 않아
 * 카드도 Branch 도 없다. 수집 쿼리는 부른 사람의 권한으로 고객 DB 에 닿는다 — 수집을 누르는 사람(Maintainer)만 한다.
 */
final class CodeMappingTests {

    static final String OP = "test";
    static final String SCHEDULE = "schedule";
    static final String COLLECTION_QUERY = "collectionQuery";
    static final List<String> TESTS = List.of(SCHEDULE, COLLECTION_QUERY);

    private final CodeMappingController controller;

    CodeMappingTests(CodeMappingController controller) {
        this.controller = controller;
    }

    String run(ToolState state, CodeMappingCardArgs args) {
        if (state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op test runs at once and has no card to apply. "
                    + "Nothing was run.");
        }
        String test = CodeMappingReadHandler.strip(args.test());
        if (test == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "test is required with op test: one of " + TESTS);
        }
        try {
            return switch (test) {
                case SCHEDULE -> schedule(args);
                case COLLECTION_QUERY -> collectionQuery(state, args);
                default -> ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "test `" + test + "` is not one of "
                        + TESTS);
            };
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            return ToolResponse.error(status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT, e.getMessage() + " Nothing was run.");
        }
    }

    private String schedule(CodeMappingCardArgs args) {
        if (args.collectionQuery() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "test schedule takes schedule only");
        }
        String schedule = CodeMappingReadHandler.strip(args.schedule());
        if (schedule == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "schedule is required with test schedule");
        }
        SchedulePreviewDto preview = CodeMappingReadHandler.dataOf(controller.schedulePreview(schedule, null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", preview.isValid());
        result.put("nextRuns", preview.getUpcoming() == null ? List.of()
                : preview.getUpcoming().stream().map(Object::toString).toList());
        if (!preview.isValid()) {
            result.put("note", "addMapping and editMapping refuse this schedule: manual, or a Spring cron of six fields.");
        } else if (preview.getUpcoming() == null || preview.getUpcoming().isEmpty()) {
            result.put("note", "It never matches a date, so it would never collect.");
        }
        return done(SCHEDULE, result);
    }

    private String collectionQuery(ToolState state, CodeMappingCardArgs args) {
        if (args.schedule() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "test collectionQuery takes collectionQuery only");
        }
        String query = CodeMappingReadHandler.strip(args.collectionQuery());
        if (query == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "collectionQuery is required with test "
                    + "collectionQuery");
        }
        // CodeMappingController#collectionPreview 와 같은 줄 — 고객 DB 에 수집 쿼리를 돌리는 일은 수집을 누르는 사람의 것이다.
        if (!AuthContext.hasRole(QuviRole.SL_MAINTAINER)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Trying a collection query runs it on the customer"
                    + " DB, which only a Semantic Layer Maintainer does. Nothing was run.");
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        CodeMappingDto draft = new CodeMappingDto();
        draft.setCollectionQuery(query);
        CollectionPreviewDto preview = CodeMappingReadHandler.dataOf(
                controller.collectionPreview(null, versionId, draft));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rowCount", preview.getRowCount());
        result.put("firstRows", preview.getRows() == null ? List.of() : preview.getRows().stream()
                .map(CodeMappingTests::pair).toList());
        result.put("missingColumns", preview.getMissingColumns() == null ? List.of() : preview.getMissingColumns());
        result.put("elapsedMs", preview.getElapsedMs());
        if (preview.getMissingColumns() != null && !preview.getMissingColumns().isEmpty()) {
            result.put("note", "A collection of this query fails: alias its columns name and code_value.");
        }
        return done(COLLECTION_QUERY, result);
    }

    private static Map<String, Object> pair(String[] row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", row.length > 0 ? row[0] : null);
        out.put("codeValue", row.length > 1 ? row[1] : null);
        return out;
    }

    private static String done(String test, Map<String, Object> result) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Nothing was saved.");
        data.put("test", test);
        data.put("result", result);
        return ToolResponse.success(data);
    }
}
