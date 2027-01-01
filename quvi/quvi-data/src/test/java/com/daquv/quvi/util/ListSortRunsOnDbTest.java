package com.daquv.quvi.util;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.dto.columnlabel.ColumnLabelLens;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.CodeAutoValueQueryRepository;
import com.daquv.quvi.repository.ColumnLabelQueryRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: boundary — 목록마다의 허용 정렬 열은 전부 DB 가 받는 질의가 된다(오타 난 속성 경로는 그 열을 누를 때에야
 * 터진다). 비어 있을 수 있는 열의 NULL 은 손으로 짠 JPQL 에서도, {@code @Query} 에 실린 Spring 정렬에서도 두 방향 모두
 * 끝에 선다 — NULL 의 기본 자리는 DBMS 마다 다르다.
 */
class ListSortRunsOnDbTest extends BaseIntegrationTest {

    // 다른 시험이 만들지 않는 범위 — 행은 시험 transaction 과 함께 걷힌다.
    private static final long UNIVERSE = 987_654_321L;

    @Autowired private AuditLogQueryRepository auditLogQueryRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AnalysisEvidenceQueryRepository analysisEvidenceQueryRepository;
    @Autowired private TraceQueryRepository traceQueryRepository;
    @Autowired private CodeAutoValueQueryRepository codeAutoValueQueryRepository;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private ColumnLabelQueryRepository columnLabelQueryRepository;
    @Autowired private IssueRepository issueRepository;

    @Test
    void 모든_목록의_모든_허용_열은_두_방향_모두_질의가_된다() {
        AuditLogCondition noAuditFilter = new AuditLogCondition(null, null, null, null, null, null, null);
        everySort(AuditLogQueryRepository.SORT, s -> auditLogQueryRepository.find(noAuditFilter, s, 0, 5));
        everySort(AnalysisEvidenceQueryRepository.RECORD_SORT, s -> analysisEvidenceQueryRepository.findWorkflows(
                new AnalysisEvidenceQueryRepository.Condition(List.of(), null, null, false, null, TraceScope.ALL,
                        null, null), s, 0, 5));
        TraceFilter noTraceFilter = new TraceFilter(null, null, null, null, null, null, false);
        everySort(TraceQueryRepository.SESSION_SORT,
                s -> traceQueryRepository.findSessions(noTraceFilter, TraceScope.ALL, s, 0, 5));
        everySort(TraceQueryRepository.WORKFLOW_SORT,
                s -> traceQueryRepository.findWorkflows(noTraceFilter, TraceScope.ALL, s, 0, 5));
        everySort(CodeAutoValueStore.VALUE_SORT, s -> codeAutoValueQueryRepository.find(-1L, null, s, 0, 5));
        everySort(EvalRunComparisonService.RUN_SORT, s -> evalRunRepository.findPageOfVersionBy(
                -1L, -1L, "nobody", PageRequest.of(0, 5, ListSort.toSort(s, "id"))));
        everySort(ColumnLabelManagementService.PAGE_SORT, s -> columnLabelQueryRepository.find(
                -1L, Set.of(ColumnLabelLens.AUTO_GATE), null, s, 0, 5));
        everySort(IssueService.SORT, s -> issueRepository.search(
                IssueRepository.Filter.builder().universeId(-1L).form(IssueRepository.Form.QUESTION).build(),
                PageRequest.of(0, 5, ListSort.toSort(s, "issueId"))));
    }

    @Test
    void 손으로_짠_JPQL_에서_NULL_은_두_방향_모두_끝이다() {
        String marker = "list-sort-null-" + System.nanoTime();
        auditLogRepository.save(AuditLog.builder().actor(marker).action("x.read").target("b").allowed(true).build());
        auditLogRepository.save(AuditLog.builder().actor(marker).action("x.read").target(null).allowed(true).build());
        auditLogRepository.save(AuditLog.builder().actor(marker).action("x.read").target("a").allowed(true).build());
        AuditLogCondition mine = new AuditLogCondition(marker, null, null, null, null, null, null);

        assertThat(targets(auditLogQueryRepository.find(mine,
                AuditLogQueryRepository.SORT.resolve("target,asc"), 0, 10).content())).containsExactly("a", "b", null);
        assertThat(targets(auditLogQueryRepository.find(mine,
                AuditLogQueryRepository.SORT.resolve("target,desc"), 0, 10).content())).containsExactly("b", "a", null);
    }

    @Test
    void Query_에_실린_Spring_정렬에서도_NULL_은_두_방향_모두_끝이다() {
        String by = "list-sort-null-" + System.nanoTime();
        run(by, 2L);
        run(by, null);
        run(by, 1L);

        assertThat(versions(by, "version,asc")).containsExactly(1L, 2L, null);
        assertThat(versions(by, "version,desc")).containsExactly(2L, 1L, null);
    }

    private static <C> void everySort(ListSort<C> sort, Consumer<ListSort.Resolved<C>> query) {
        for (String key : sort.keys()) {
            for (String direction : List.of("asc", "desc")) {
                ListSort.Resolved<C> resolved = sort.resolve(key + "," + direction);
                assertThat(resolved.param()).isEqualTo(key + "," + direction);
                assertThatCode(() -> query.accept(resolved)).as(key + "," + direction).doesNotThrowAnyException();
            }
        }
    }

    private static List<String> targets(List<AuditLog> rows) {
        return rows.stream().map(AuditLog::getTarget).toList();
    }

    private List<Long> versions(String by, String raw) {
        return evalRunRepository.findPageBy(UNIVERSE, by, PageRequest.of(0, 10,
                        ListSort.toSort(EvalRunComparisonService.RUN_SORT.resolve(raw), "id")))
                .map(EvalRun::getVersionId).getContent();
    }

    private void run(String by, Long versionId) {
        evalRunRepository.save(EvalRun.builder().universeId(UNIVERSE).versionId(versionId).triggeredBy(by)
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build());
    }
}
