package com.daquv.quvi.service.suggestion;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.AltGoldSqlArg;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.FollowUpTurnArg;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EvalCaseCardFields;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.EvalCaseCurrent;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;

/**
 * Suggestion 판정 카드를 누른 사람의 판정 — 반영과 버림. 반영은 그 Suggestion 의 호출을 카드를 띄운 대화의 Branch 에서 그
 * 사람으로 실행한다: 편집 Suggestion 은 agent 의 같은 이름 편집 도구로(그래서 그 도구의 검사·증거·Audit 가 그대로 걸린다), Test
 * Case Suggestion 은 Eval Case 등록·수정·삭제로 — 새 케이스와 바뀌는 Gold 는 그 Branch 에서 돌아야 한다. 실행이 성공해야
 * 반영함으로 닫힌다.
 */
@Service
@RequiredArgsConstructor
public class SuggestionApplyService {

    private final SuggestionReviewService reviewService;
    private final SlVersionQueryService versionQueryService;
    private final QuviRuntimeConfigurationProvider configProvider;
    private final ObjectProvider<ComponentFactory> componentFactory;
    private final EvalCrudService evalCrudService;
    private final GoldSqlRunCheck goldSqlRunCheck;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final VersionWriteGuard versionWriteGuard;
    private final UserRoleService userRoleService;
    private final PlatformTransactionManager transactionManager;

    /**
     * @param result        편집 도구의 응답 data(Eval Case 면 등록 결과)
     * @param confirmNeeded 편집 도구가 함께 바뀌는 것을 보이며 확인을 요구했다 — 아무것도 쓰지 않았고 닫히지 않았다
     */
    public record Applied(Suggestion suggestion, Object result, boolean confirmNeeded) {}

    /**
     * @param arguments 카드가 실어 온 인자(카드에 보인 그대로). null 이면 Suggestion 의 인자
     * @param confirm   사람이 함께 바뀌는 것을 보고 확인했다 — 편집 도구에 {@code confirm} 으로 간다
     */
    public Applied apply(Long universeId, String id, Long versionId, Map<String, Object> arguments, boolean confirm,
                         String actorUserId) {
        requireJudge(actorUserId);
        // 미판정 확인과 편집 실행 사이에 같은 Suggestion 의 두 번째 반영·버림이 끼지 못하게, 아무것도 쓰기 전에 잡는다.
        Suggestion s = reviewService.claim(universeId, id);
        Applied applied;
        try {
            applied = applyClaimed(universeId, id, s, versionId, arguments, confirm, actorUserId);
        } catch (EditWrittenNotClosed e) {
            // 표시를 거두면 다시 누른 반영이 이미 쓰인 편집을 한 번 더 쓴다 — 표시는 lease 가 지나야 풀린다.
            throw e;
        } catch (RuntimeException e) {
            try {
                reviewService.release(universeId, id);
            } catch (RuntimeException releaseFailed) {
                e.addSuppressed(releaseFailed);
            }
            throw e;
        }
        if (applied.confirmNeeded()) {
            reviewService.release(universeId, id);
        }
        return applied;
    }

    private Applied applyClaimed(Long universeId, String id, Suggestion s, Long versionId,
                                 Map<String, Object> arguments, boolean confirm, String actorUserId) {
        LayerVersion branch = writableBranch(universeId, versionId);
        Map<String, Object> args = new LinkedHashMap<>(arguments != null ? arguments : s.arguments());

        if (AgentSuggestionService.isEvalCase(s)) {
            Map<String, Object> values = checkedNewEvalCase(universeId, versionId, args, actorUserId);
            return closingWith(universeId, id, branch, actorUserId, () -> addEvalCase(universeId, versionId, values));
        }

        if (AgentSuggestionService.isEvalCaseEdit(s) || AgentSuggestionService.isEvalCaseDelete(s)) {
            return applyCaseChange(universeId, id, s, args, versionId, branch, actorUserId);
        }

        return applyEditTool(universeId, id, s, args, confirm, versionId, branch, actorUserId);
    }

    private Applied applyEditTool(Long universeId, String id, Suggestion s, Map<String, Object> args, boolean confirm,
                                  Long versionId, LayerVersion branch, String actorUserId) {
        args.remove("confirm");
        if (confirm) {
            args.put("confirm", true);
        }
        ToolSurface<AgentState> surface = componentFactory.getObject().buildBotToolSurface(
                configProvider.buildPersonApplySurfaceConfiguration(actorUserId, versionId));
        if (ToolAccess.of(s.tool(), userRoleService.rolesOfUserId(actorUserId)) != ToolAccess.Access.LOAD) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    s.tool() + " 은 이 사람이 부를 수 없는 편집입니다 — Semantic Layer 정의는 Semantic Layer Editor 가 반영합니다.");
        }
        if (!surface.handler().handles(s.tool())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    s.tool() + " 이 agent 에 붙어 있지 않아 반영할 수 없습니다.");
        }
        AgentState state = new AgentState();
        state.setUserId(actorUserId);
        state.agentContext().setActingUserId(actorUserId);
        state.setVersionId(versionId);
        state.setSuggestionApply(true);
        String raw = surface.handler().executeOnRequest(state, ToolCall.builder().name(s.tool()).arguments(args).build());
        JsonNode response = requireSuccess(raw);
        Object data = JsonMappers.DEFAULT.convertValue(response.path("data"), Object.class);
        if (response.path("data").path("confirmRequired").asBoolean(false)) {
            return new Applied(s, data, true);
        }
        // 편집 도구는 자기 트랜잭션으로 이미 커밋했다 — Eval Case 처럼 닫기와 한 트랜잭션에 묶을 수 없다.
        try {
            return new Applied(reviewService.resolve(universeId, id, Suggestion.Status.APPLIED, null, actorUserId,
                    branch.getBranchName()), data, false);
        } catch (RuntimeException e) {
            throw new EditWrittenNotClosed(id, e);
        }
    }

    // Eval Case 쓰기와 닫기를 한 트랜잭션에 묶는다 — 따로 커밋하면 닫기가 실패할 때 케이스는 남고 Suggestion 은 미판정으로
    // 풀려, 다시 누른 반영이 같은 케이스를 또 쓴다. 쓰기가 앞이라 Suggestion 잠금은 닫을 때만 잡힌다(Gold SQL 확장이 도는 쓰기
    // 내내 큐 전체의 줄을 막지 않는다). 그래서 READ COMMITTED 로 연다: 스냅숏이 첫 조회에 고정되는 격리(MySQL 기본)에서는
    // 잠금 뒤의 목록 읽기가 쓰기 때의 스냅숏을 보고, 같은 turn 의 다른 판정을 미판정으로 되돌린다.
    private Applied closingWith(Long universeId, String id, LayerVersion branch, String actorUserId,
                                Supplier<Object> write) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return transaction.execute(status -> {
            Object written = write.get();
            return new Applied(reviewService.resolve(universeId, id, Suggestion.Status.APPLIED, null, actorUserId,
                    branch.getBranchName()), written, false);
        });
    }

    // 편집은 Branch 에 쓰였는데 Suggestion 을 닫지 못했다 — 반영 중 표시를 남긴 채 올라간다.
    private static final class EditWrittenNotClosed extends BusinessException {
        EditWrittenNotClosed(String id, Throwable cause) {
            super(ExceptionMessage.INTERNAL_ERROR,
                    "편집은 Branch 에 반영됐지만 Suggestion 을 반영함으로 닫지 못했습니다 — 다시 반영하지 마세요: id=" + id, cause);
        }
    }

    /**
     * 큐에 항목이 없는 새 Eval Case 카드(콘솔 대화에서 띄운 것)의 [Apply]. Suggestion 판정은 없고 등록 길은 큐의 것과 같다 —
     * 같은 입력 검사와 Gold SQL 실행 확인이 걸린다.
     */
    public AddEvalCasesResponse applyNewEvalCase(Long universeId, Long versionId, Map<String, Object> arguments,
                                                 String actorUserId) {
        writableBranch(universeId, versionId);
        return registerNewEvalCase(universeId, versionId, new LinkedHashMap<>(arguments != null ? arguments : Map.of()),
                actorUserId);
    }

    // 새 케이스가 등록되는 단 하나의 길 — 큐의 [반영] 과 큐 없는 카드의 [Apply] 가 함께 쓴다.
    private AddEvalCasesResponse registerNewEvalCase(Long universeId, Long versionId, Map<String, Object> args,
                                                     String actorUserId) {
        return addEvalCase(universeId, versionId, checkedNewEvalCase(universeId, versionId, args, actorUserId));
    }

    // Gold SQL 실행 확인은 쓰기 트랜잭션 밖에서 돈다 — 그동안 DB 연결과 Suggestion 잠금을 잡지 않게.
    private Map<String, Object> checkedNewEvalCase(Long universeId, Long versionId, Map<String, Object> args,
                                                   String actorUserId) {
        SuggestAddEvalCaseArgs evalCase = JsonMappers.DEFAULT.convertValue(args, SuggestAddEvalCaseArgs.class);
        Map<String, Object> values = EvalCaseCardFields.values(evalCase);
        String invalid = EvalCaseCardFields.invalid(values);
        if (invalid != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, invalid);
        }
        goldSqlRunCheck.requireRunnable(universeId, actorUserId, versionId, evalCase);
        return values;
    }

    private AddEvalCasesResponse addEvalCase(Long universeId, Long versionId, Map<String, Object> values) {
        AddEvalCasesResponse added = evalCrudService.addEvalCases(new AddEvalCasesRequest(
                universeId, versionId, List.of(EvalCaseCardFields.toRequest(values))));
        if (added == null || added.getAddedCount() == null || added.getAddedCount() == 0) {
            String why = added != null && added.getDetails() != null && !added.getDetails().isEmpty()
                    ? added.getDetails().get(0).getErrorMessage() : null;
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, why != null ? why : "등록되지 않았습니다.");
        }
        return added;
    }

    // 케이스 행 id 는 Branch 마다 달라 제안 당시의 id 로는 이 Branch 의 케이스를 못 짚는다 — 질문으로 다시 찾는다. 못 찾거나 이미
    // 같은 값이면 쓰지 않고 닫지도 않는다: 사람이 보고 버릴지 정한다.
    private Applied applyCaseChange(Long universeId, String id, Suggestion s, Map<String, Object> args, Long versionId,
                                    LayerVersion branch, String actorUserId) {
        Object asked = args.get(AgentSuggestionService.CASE_QUESTION);
        String question = asked == null ? s.place() : asked.toString();
        EvalCase found = caseByQuestion(versionId, question);
        if (AgentSuggestionService.isEvalCaseDelete(s)) {
            return closingWith(universeId, id, branch, actorUserId, () -> {
                evalCrudService.deleteEvalCases(Set.of(found.getId()));
                return Map.of("deleted", true, "question", question);
            });
        }
        return closingWith(universeId, id, branch, actorUserId,
                caseEdit(universeId, versionId, found, question, args, actorUserId));
    }

    // 어느 것이 겨눈 케이스인지 시스템이 모를 때(없거나 같은 질문이 여럿)는 고르지 않고 거절한다.
    private EvalCase caseByQuestion(Long versionId, String question) {
        List<EvalCase> same = EvalCaseLookup.allByQuestion(evalCaseRepository, textStoreService, versionId, question);
        if (same.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Branch 에 이 질문의 Eval Case 가 없습니다 — 이미 지워졌거나 질문이 바뀌었습니다: " + question);
        }
        if (same.size() > 1) {
            throw new BusinessException(ExceptionMessage.AMBIGUOUS_DUPLICATE_EVAL_CASE,
                    "같은 질문의 Eval Case 가 여러 개(" + EvalCaseLookup.displayNos(same)
                            + ")라 어느 것을 고르거나 지울지 정할 수 없습니다. 하나만 남긴 뒤 다시 [반영] 하세요: " + question);
        }
        return same.get(0);
    }

    // 지금 값을 다시 읽어 지금도 바뀌는 칸만 쓰는 부분 변경 — 검사(칸·바뀌는 것 없음·Gold SQL 실행)는 쓰기 트랜잭션 밖에서 끝낸다.
    private Supplier<Object> caseEdit(Long universeId, Long versionId, EvalCase found, String question,
                                      Map<String, Object> args, String actorUserId) {
        Map<String, Object> values = new LinkedHashMap<>(args);
        values.keySet().removeAll(List.of(AgentSuggestionService.CASE_QUESTION, "evalCaseId", "caseGoldSql", "confirm"));
        String invalid = EvalCaseCardFields.invalid(values);
        if (invalid != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, invalid);
        }
        EvalCaseCurrent now = evalCrudService.readCurrent(found.getId());
        List<Map<String, Object>> pending = EvalCaseCardFields.editChanges(EvalCaseCardFields.current(question, now),
                values);
        if (pending.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Branch 의 Eval Case 가 이미 같은 값입니다 — 바뀌는 칸이 없습니다.");
        }
        EvalCasePatch patch = EvalCaseCardFields.patch(pending);
        goldSqlRunCheck.requireRunnableChange(universeId, actorUserId, versionId, patch.getGoldSql(),
                JsonMappers.DEFAULT.convertValue(suggested(pending, "altGoldSqls"),
                        new TypeReference<List<AltGoldSqlArg>>() {}),
                JsonMappers.DEFAULT.convertValue(suggested(pending, "followUpTurns"),
                        new TypeReference<List<FollowUpTurnArg>>() {}),
                found.getTurn0GoldSourceId(),
                EvalCrudService.goldSourceIdsAfterEdit(patch.getFollowUpTurns(), now.getFollowUpTurns()));
        return () -> evalCrudService.updatePartial(found.getId(), patch);
    }

    /** 이 Branch 에서 그 질문의 Eval Case 하나의 id. 없거나 같은 질문이 여럿이면 거절한다. */
    public Integer evalCaseOn(Long versionId, String question) {
        return caseByQuestion(versionId, question).getId();
    }

    /**
     * 큐에 항목이 없는 Eval Case 고치기 카드(MCP 의 확인)의 적용 — 큐의 [반영]과 같은 검사로, 지금도 바뀌는 칸만 쓴다.
     *
     * @param caseId {@link #evalCaseOn} 이 짚은 케이스
     */
    public Object applyEvalCaseEdit(Long universeId, Long versionId, Integer caseId, String question,
                                    Map<String, Object> values, String actorUserId) {
        requireJudge(actorUserId);
        writableBranch(universeId, versionId);
        EvalCase found = evalCaseRepository.findById(caseId).filter(t -> Objects.equals(t.getVersionId(), versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이 Branch 에 이 질문의 Eval Case 가 없습니다 — 이미 지워졌거나 질문이 바뀌었습니다: " + question));
        return caseEdit(universeId, versionId, found, question, values != null ? values : Map.of(), actorUserId).get();
    }

    /** 큐에 항목이 없는 Eval Case 지우기 카드(MCP 의 확인)의 적용 — 한 건이라도 거절되면 아무것도 지우지 않는다. */
    public Map<String, Object> deleteEvalCases(Long universeId, Long versionId, List<Integer> caseIds,
                                               String actorUserId) {
        requireJudge(actorUserId);
        writableBranch(universeId, versionId);
        evalCrudService.deleteEvalCases(new HashSet<>(caseIds));
        return Map.of("deleted", caseIds.size());
    }

    private static Object suggested(List<Map<String, Object>> changes, String field) {
        return changes.stream().filter(c -> field.equals(c.get("field"))).map(c -> c.get("suggested")).findFirst()
                .orElse(null);
    }

    /**
     * 판정 카드와 같은 내용 — 편집 Suggestion 이면 겨눈 자리의 지금 값 → 바꿀 값, 새 Eval Case 면 그 칸들. 아무것도 쓰지
     * 않는다. 화면이 [반영] 앞에 보이려고 부른다.
     *
     * @param versionId 지금 값을 읽을 Branch. null 이면 main
     */
    public Object card(Long universeId, String id, Long versionId, String actorUserId) {
        reviewService.require(universeId, id);
        Long readOn = versionId != null ? versionId : versionQueryService.getMainVersion(universeId).getVersionId();
        AgentState state = new AgentState();
        state.setUserId(actorUserId);
        // [반영] 과 같은 신원으로 읽는다 — 없으면 memory·skill 조회가 비어 화면이 "없다" 와 새 본문 전체를 보인다.
        state.agentContext().setActingUserId(actorUserId);
        state.setVersionId(readOn);
        state.setSuggestionApply(true);
        String raw;
        try {
            raw = componentFactory.getObject().reviewSuggestionHandler()
                    .execute(state, ToolName.REVIEW_SUGGESTION.wire(), Map.of("id", id));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            // 사람이 고칠 거절은 이미 도구 응답(success:false)으로 온다 — 여기 오는 것은 서버 사건이라 400 으로 바꾸면 원문이
            // 화면에 실리고 스택은 남지 않는다. 원인을 실어 5xx 로 올려 오류 로그에 스택과 오류 ID 가 남게 한다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Suggestion 판정 카드를 세우지 못했습니다 - id=" + id, e);
        }
        JsonNode response = requireSuccess(raw);
        return JsonMappers.DEFAULT.convertValue(response.path("data").path("suggestion"), Object.class);
    }

    /** 반영하지 않기로 한 판정. {@code note} 는 없어도 된다. */
    public Suggestion dismiss(Long universeId, String id, String note, String actorUserId) {
        requireJudge(actorUserId);
        return reviewService.resolve(universeId, id, Suggestion.Status.DISMISSED, note, actorUserId, null);
    }

    /** 반영·버림을 누를 수 있는 사람인가 — 판정 화면과 같은 역할로 잰다. */
    public boolean mayJudge(String userId) {
        return !Collections.disjoint(userRoleService.rolesOfUserId(userId), SuggestionReviewService.JUDGES);
    }

    // 화면은 controller 가 먼저 막지만 MCP 의 사람 답(elicitation)은 이리로 바로 온다 — 버림은 뒤에 막는 편집 도구가 없다.
    private void requireJudge(String actorUserId) {
        if (!mayJudge(actorUserId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Suggestion 의 반영·버림은 System Admin·Universe Admin·Semantic Layer Editor 가 합니다 — Auditor 는 "
                            + "Suggestion 을 남기기만 합니다.");
        }
    }

    // versionId 가 없으면 그 Universe 의 main 이다 — 거절은 다른 편집과 같은 게이트가 내서, main 이면 화면이 Branch 를 파고
    // 같은 반영을 다시 보낸다.
    private LayerVersion writableBranch(Long universeId, Long versionId) {
        LayerVersion version = versionId == null ? versionQueryService.findMainVersion(universeId).orElse(null)
                : versionQueryService.findVersionById(versionId).orElse(null);
        if (version == null || !Objects.equals(version.getUniverseId(), universeId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Universe 의 Branch 가 아닙니다.");
        }
        // 쓰지 않고 끝나는 누름이 많다(Gold SQL 실행 실패·케이스 없음·확인 요청) — 쓴 사람은 편집 자신의 쓰기가 남긴다.
        versionWriteGuard.checkWritable(version.getVersionId());
        return version;
    }

    private static JsonNode requireSuccess(String raw) {
        JsonNode response;
        try {
            response = JsonMappers.DEFAULT.readTree(raw == null ? "{}" : raw);
        } catch (Exception e) {
            response = JsonMappers.DEFAULT.createObjectNode();
        }
        if (!response.path("success").asBoolean(false)) {
            String message = response.path("error").path("message").asText(null);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, message != null ? message : raw);
        }
        return response;
    }
}
