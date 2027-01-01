package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.EvalCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Semantic Layer 편집 하나가 닿는 Eval Case — agent 가 편집 뒤에 전체 대신 다시 돌릴 범위다. Eval Cases 탐색기가
 * "이 Branch 가 바꾼"·Semantic Column 으로 좁히는 것도 같은 판정이다.
 *
 * <p>Gold SQL 이 편집 대상을 참조하는지만 본다. 그래서 설명이 바뀌어 처음으로 그 column 을 고르게 된 케이스는
 * 들지 않는다 — 이 범위는 편집 중의 빠른 확인이고, 편집을 마칠 때의 전체 run 을 대신하지 않는다.
 *
 * <p>{@link Impact} 의 번호는 StartEvalRun 의 {@code evalCaseIds} 가 받는 display_no 다. {@link Optional#empty()} 는 편집 대상을 Semantic Table·Semantic Column 으로 풀지 못했거나
 * Gold SQL 을 분석하지 못한 케이스가 있다는 뜻이다 — 빈 목록은 다 가려 보고 닿는 케이스가 없을 때뿐이다.
 */
@Service
@RequiredArgsConstructor
public class EvalCaseImpactService {

    private final SlCascadeService cascadeService;
    private final SlVersionQueryService versionQueryService;
    private final SlVersionDiffService diffService;

    public record Impact(List<String> matchedOn, List<Integer> evalCaseIds) {}

    /** Eval Cases 탐색기의 좁히기 — 목록이 id 로 거르므로 {@code evalCaseIds} 는 display_no 가 아니라 EvalCase id 다. */
    public record Reach(List<String> matchedOn, List<Integer> evalCaseIds) {}

    // userId: 분석 manifest 를 실을 사용자 — agent 스레드엔 SecurityContext 가 없을 수 있다.

    public Optional<Impact> ofColumn(Long versionId, Long columnId, String userId) {
        return toImpact(cascadeService.testsReachingColumn(versionId, columnId, userId));
    }

    public Optional<Impact> ofColumns(Long versionId, Collection<Long> columnIds, String userId) {
        return toImpact(cascadeService.testsReachingColumns(versionId, columnIds, userId));
    }

    public Optional<Impact> ofTable(Long versionId, Long tableId, String userId) {
        return toImpact(cascadeService.testsReachingTable(versionId, tableId, userId));
    }

    /** {@code exprs}: 편집 전·후 join 본문. */
    public Optional<Impact> ofJoin(Long versionId, Collection<String> exprs, String userId) {
        return toImpact(cascadeService.testsReachingJoin(versionId, exprs, userId));
    }

    /** {@code exprs}: 편집 전·후 expression 본문. */
    public Optional<Impact> ofExpression(Long versionId, Collection<String> exprs, String userId) {
        return toImpact(cascadeService.testsReachingExpression(versionId, exprs, userId));
    }

    // 아래 둘은 요청 스레드에서만 부른다 — 분석 manifest 의 사용자를 SecurityContext 에서 읽는다.

    /** 그 version 이 main 이면 바꾼 것이 없다. */
    public Reach reachOfBranchChange(Long versionId) {
        Long mainVersionId = versionQueryService.getMainVersionIdForBranch(versionId);
        if (mainVersionId.equals(versionId)) return new Reach(List.of(), List.of());
        SlDiffResult diff = diffService.diffVersions(mainVersionId, versionId);
        return toReach(cascadeService.testsReachingBranchChange(versionId, mainVersionId, diff.getEntries(), null));
    }

    public Reach reachOfColumn(Long versionId, String table, String column) {
        return toReach(cascadeService.testsReachingColumnNamed(versionId, table, column, null));
    }

    private static Reach toReach(SlCascadeService.EvalCaseReach reach) {
        return new Reach(reach.matchedOn(), reach.tests().stream().map(EvalCase::getId).toList());
    }

    private Optional<Impact> toImpact(SlCascadeService.EvalCaseReach reach) {
        if (reach.matchedOn().isEmpty() || reach.anyUnanalyzed()) return Optional.empty();
        List<Integer> evalCaseIds = reach.tests().stream()
                .map(EvalCase::getDisplayNo)
                .filter(Objects::nonNull)
                .sorted()
                .toList();
        return Optional.of(new Impact(reach.matchedOn(), evalCaseIds));
    }
}
