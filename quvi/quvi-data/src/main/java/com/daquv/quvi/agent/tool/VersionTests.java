package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.http.HttpStatus;

import com.daquv.quvi.agent.tool.dto.BranchCardArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.sl.PartialMergeRequest;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * EditVersions op test — 병합 앞에 보이는 두 읽기를 Pull Request 창과 같은 컨트롤러로 돌려 본다. 아무것도 쓰지 않아 카드도 누를
 * 사람도 필요 없다. 컨트롤러가 그 Version 이 이 사람 Universe 의 것인지 잰다.
 */
final class VersionTests {

    static final String OP = "test";
    static final String MERGE_VALIDATION = "mergeValidation";
    static final String EVAL_CASE_CASCADE = "evalCaseCascade";
    static final List<String> TESTS = List.of(MERGE_VALIDATION, EVAL_CASE_CASCADE);

    // 한 번에 싣는 Eval Case 수 — 모델이 읽는 결과를 가둔다. 넘으면 affectedTotal 과 truncated 가 말한다.
    static final int MAX_AFFECTED = 500;

    private static final Map<String, Set<String>> TAKES = Map.of(
            MERGE_VALIDATION, Set.of("versionId", "test"),
            EVAL_CASE_CASCADE, Set.of("versionId", "test", "entries"));

    private final SlVersionController versions;

    VersionTests(SlVersionController versions) {
        this.versions = versions;
    }

    String run(ToolState state, BranchCardArgs args) {
        if (state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op test runs at once and has no card to apply. "
                    + "Nothing was run.");
        }
        String test = args.test() == null || args.test().isBlank() ? null : args.test().strip();
        if (test == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "test is required with op test: one of " + TESTS
                    + ". The Auto-close Rule's preview is op test with area branchAutoClose");
        }
        if (!TAKES.containsKey(test)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "test `" + test + "` is not one of " + TESTS);
        }
        String untaken = untaken(test, args);
        if (untaken != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, untaken);
        }
        if (args.versionId() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "versionId is required with test " + test
                    + " — a Branch's versionId from ReadVersions view branches or pullRequests");
        }
        if (EVAL_CASE_CASCADE.equals(test) && args.entries() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "entries is required with test "
                    + EVAL_CASE_CASCADE + " — the entryKey values picked for the partial merge, from ReadVersions view "
                    + "diffMain");
        }
        try {
            AuthContext.requireCurationReader();
            Object result;
            if (MERGE_VALIDATION.equals(test)) {
                result = versions.previewMergeValidation(args.versionId()).getBody().getData();
            } else {
                // Pull Request 창의 요청은 POST /semantic-layer/** 줄에 선다 — 쓰지는 않지만 Auditor 는 그 줄에 서지 못한다.
                if (!AuthContext.hasAnyRole(QuviRole.CURATORS)) {
                    return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "The Eval Case cascade preview takes a "
                            + "Semantic Layer role, Universe Admin or System Admin, as the Pull Request window's does. "
                            + "Nothing was run.");
                }
                PartialMergeRequest request = new PartialMergeRequest();
                request.setSelectedEntries(args.entries());
                result = cascade(versions.previewEvalCaseCascade(args.versionId(), request).getBody().getData());
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Nothing was changed.");
            data.put("test", test);
            data.put("result", result);
            return ToolResponse.success(data);
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            return ToolResponse.error(status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT, e.getMessage()
                    + " Nothing was run.");
        }
    }

    private static Map<String, Object> cascade(EvalCaseMergeCascadeDto dto) {
        List<EvalCaseMergeCascadeDto.AffectedTest> affected = dto == null || dto.getAffected() == null ? List.of()
                : dto.getAffected();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("universeId", dto == null ? null : dto.getUniverseId());
        out.put("affected", affected.size() > MAX_AFFECTED ? affected.subList(0, MAX_AFFECTED) : affected);
        out.put("empty", affected.isEmpty());
        if (affected.size() > MAX_AFFECTED) {
            out.put("affectedTotal", affected.size());
            out.put("truncated", true);
        }
        return out;
    }

    private static String untaken(String test, BranchCardArgs args) {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("title", args.title());
        given.put("description", args.description());
        given.put("entries", args.entries());
        given.put("branchName", args.branchName());
        given.put("message", args.message());
        given.put("resolutions", args.resolutions());
        given.put("verdict", args.verdict());
        given.put("comment", args.comment());
        given.put("reason", args.reason());
        Set<String> taken = TAKES.get(test);
        Set<String> extra = new TreeSet<>();
        given.forEach((field, value) -> {
            if (value != null && !taken.contains(field)) {
                extra.add(field);
            }
        });
        return extra.isEmpty() ? null : "test " + test + " does not take " + extra + "; it takes "
                + new TreeSet<>(taken);
    }
}
