package com.daquv.quvi.service.audit;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.audit.AuditActionKindCounts;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Audit Log 를 Action kind 로 거른 결과와 줄마다 보이는 Action kind 가 같은 분류에서 나온다.
 * "승인" 으로 걸렀는데 "편집" 으로 보이는 줄이 없고, 어느 줄도 두 갈래에 걸리거나 어느 갈래에서도 빠지지 않는다.
 * Target 조각의 {@code _}·{@code %} 는 와일드카드가 아니라 글자 그대로라, 목록과 갈래별 건수가 그 글자를 가진 줄만 센다.
 * 바뀐 것·막힌 것으로 거른 목록은 로그인·조회·그 밖의 조작이 아닌 줄과 막힌 줄이고, 그 범위의 건수가 그 목록의 줄 수다.
 * Action 의 대소문자는 갈래를 가르지 않는다 — 화면도 DB 의 거르기·세기도.
 * Semantic Table·Column 의 옛 이름({@code model }·{@code element })으로 적힌 지난 줄은 고쳐 쓰지 않고, 새 접두의 Target 조각으로
 * 찾을 때 함께 걸린다.
 *
 * Rule: AU-C4, AU-C5
 */
class AuditActionKindFilterMatchesLabelTest extends BaseIntegrationTest {

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditLogQueryRepository auditLogQueryRepository;

    private record Sample(String action, String summary, AuditActionKind expected) {}

    private static final String REVIEWS = "POST /semantic-layer/versions/{id}/reviews";

    /** 한 일(·요청 요약) → 화면에 보일 갈래. 핸들러 패턴과, 인가에서 막혀 패턴 없이 남은 경로를 함께 둔다. */
    private static final List<Sample> SAMPLES = List.of(
            new Sample("login", null, AuditActionKind.LOGIN),
            new Sample("logout", null, AuditActionKind.LOGIN),
            new Sample("POST /semantic-layer/models/{id}", null, AuditActionKind.EDIT),
            new Sample("POST /semantic-layer/expressions/{id}/delete", null, AuditActionKind.EDIT),
            new Sample("POST /semantic-layer/analysis/contexts", null, AuditActionKind.EDIT),
            new Sample("POST /semantic-layer/versions/{versionId}/retrieval/auto-tune", null, AuditActionKind.EDIT),
            new Sample("tool.EditExpression", "expr=x", AuditActionKind.EDIT),
            // version 축의 그 밖의 편집 — Eval Case · node 배선 · context(화면·tool·slash) · Column Label · 걷힌 /note 표면이 남긴 행.
            new Sample("POST /api/eval/sql/eval-cases/{id}", null, AuditActionKind.EDIT),
            new Sample("POST /api/eval/sql/eval-cases/bulk/delete", null, AuditActionKind.EDIT),
            new Sample("POST /agent-nodes/{nodeType}", null, AuditActionKind.EDIT),
            new Sample("POST /context/custom-context/{id}/content", null, AuditActionKind.EDIT),
            new Sample("POST /context/prompts/{promptId}", null, AuditActionKind.EDIT),
            new Sample("POST /my/custom-context/{id}/delete", null, AuditActionKind.EDIT),
            new Sample("POST /my/custom-context/commits/{commitId}/revert", null, AuditActionKind.REVERT),
            new Sample("slash.context.prompt.update", null, AuditActionKind.EDIT),
            new Sample("tool.EditContext", "type=memory name=x", AuditActionKind.EDIT),
            new Sample("tool.EditColumnLabel", "column=T.C label=x", AuditActionKind.EDIT),
            new Sample("tool.WriteNote", "name=n", AuditActionKind.EDIT),
            new Sample("POST /note/notes/{name}", null, AuditActionKind.EDIT),
            new Sample("POST /note/reviews/{id}/approve", null, AuditActionKind.APPROVE),
            new Sample("POST /note/reviews/{id}/resolve", null, AuditActionKind.REVIEW),
            new Sample("POST /note/commits/{id}/revert", null, AuditActionKind.REVERT),
            // Semantic Layer Version 밖의 되돌리기도 되돌리기다 — 그 화면의 다른 쓰기가 "그 밖" 이어도. 화면 경로와 카드·tool 이 같은 갈래다.
            new Sample("POST /document/entries/{documentId}/revert", null, AuditActionKind.REVERT),
            new Sample("tool.EditDocument", "workflowId=w1 documentId=3 revert=true", AuditActionKind.REVERT),
            new Sample("tool.EditDocument", "workflowId=w1 documentId=3 newName=x", AuditActionKind.OTHER),
            new Sample("POST /resources-versions/{id}/restore", null, AuditActionKind.REVERT),
            new Sample("tool.EditResources", "area=tableOwners op=restore id=9 confirm=true", AuditActionKind.REVERT),
            new Sample("POST /users-versions/{id}/restore", null, AuditActionKind.REVERT),
            new Sample("tool.EditSettings", "area=usersVersions op=revert id=7 confirm=true", AuditActionKind.REVERT),
            new Sample("POST /mcp-servers/{id}/versions/{revision}/restore", null, AuditActionKind.REVERT),
            new Sample("POST /pipelines/{id}/streams/{streamTable}/revert", null, AuditActionKind.REVERT),
            new Sample("tool.EditPipelines", "workflowId=w1 id=4 values={stream=orders} op=revert", AuditActionKind.REVERT),
            new Sample("tool.EditPipelines", "area=pipelines op=run id=4 confirm=true", AuditActionKind.OTHER),
            // 계정 복구는 지난 모습으로 되돌리는 것이 아니다.
            new Sample("POST /users/{userId}/restore", null, AuditActionKind.OTHER),
            // 가져오기 화면의 소스 짝 제안은 POST 로 돌지만 아무것도 쓰지 않는다 — 같은 화면의 실제 가져오기는 편집이다.
            new Sample("POST /semantic-layer/import-sources", null, AuditActionKind.OTHER),
            new Sample("POST /semantic-layer/import-branch", null, AuditActionKind.EDIT),
            // POST 로 도는 읽기는 Semantic Layer 밖에서도 바꾼 것이 아니다 — 거른 Eval Case 반출, IdP 역할 매핑 미리보기.
            new Sample("POST /api/eval/sql/eval-cases/export", null, AuditActionKind.OTHER),
            new Sample("POST /roles/idp-mappings/preview", null, AuditActionKind.OTHER),
            new Sample("POST /roles/idp-mappings", null, AuditActionKind.ROLE),
            // Suggestion 은 편집이 아니다 — 반영은 사람이 한다.
            new Sample("tool.SuggestEditExpression", "expr=x", AuditActionKind.SUGGEST),
            new Sample("tool.SuggestAddEvalCase", "question=q", AuditActionKind.SUGGEST),
            new Sample("tool.ReviewSuggestion", "id=1", AuditActionKind.SUGGEST),
            new Sample("POST /suggestions/{id}/apply", null, AuditActionKind.SUGGEST),
            new Sample("POST /gold-digger/suggestions/{id}/apply", null, AuditActionKind.SUGGEST),
            // 대화가 들고 있지 않은 조회 — 정의 열람(GET)과 MCP 표면의 조회 tool.
            new Sample("GET /semantic-layer/models/{tableId}/columns", null, AuditActionKind.READ),
            new Sample("GET /scope/semantic-layer/expressions", null, AuditActionKind.READ),
            new Sample("tool.GetTableSchema", "tables=T", AuditActionKind.READ),
            new Sample("tool.ListContexts", "type=memory", AuditActionKind.READ),
            // 부른 쪽의 철자로 남은 지난 줄도 같은 갈래다 — DB 의 collation 이 대소문자를 가리든 안 가리든.
            new Sample("tool.executesql", "sql=select 1", AuditActionKind.READ),
            new Sample("tool.ASKDATA", "question=q", AuditActionKind.READ),
            new Sample("POST /semantic-layer/versions/{id}/pr", null, AuditActionKind.PR_OPEN),
            new Sample("POST /semantic-layer/versions/{id}/pr/delete", null, AuditActionKind.PR_CANCEL),
            new Sample("POST /semantic-layer/versions/{id}/pr/decline", null, AuditActionKind.PR_DECLINE),
            // 승인은 검토의 판정이다 — 같은 경로에서 본문이 가른다.
            new Sample(REVIEWS, "{\"verdict\":\"APPROVED\",\"comment\":\"\"}", AuditActionKind.APPROVE),
            new Sample("POST /semantic-layer/versions/41/reviews", "{\"verdict\":\"APPROVED\"}", AuditActionKind.APPROVE),
            new Sample(REVIEWS, "{\"verdict\":\"CHANGES_REQUESTED\",\"comment\":\"APPROVED 아님\"}",
                    AuditActionKind.REQUEST_CHANGES),
            new Sample(REVIEWS, null, AuditActionKind.REVIEW),
            new Sample("POST /semantic-layer/versions/{id}/pr/merge", null, AuditActionKind.MERGE),
            new Sample("POST /semantic-layer/versions/{id}/pr/partial-merge", null, AuditActionKind.MERGE),
            new Sample("POST /semantic-layer/versions/{id}/merge", null, AuditActionKind.MERGE),
            new Sample("POST /semantic-layer/versions/{id}/revert", null, AuditActionKind.REVERT),
            new Sample("POST /semantic-layer/versions/{id}/rebase", null, AuditActionKind.BRANCH),
            new Sample("POST /semantic-layer/versions", null, AuditActionKind.BRANCH),
            // Branch 를 고른 것은 Branch 작업이고, 화면이 쓰기 뒤에 스스로 보낸 포인터 밀기는 아니다.
            new Sample("POST /semantic-layer/versions/active-branch", null, AuditActionKind.BRANCH),
            new Sample("POST /semantic-layer/versions/active-branch/touch", null, AuditActionKind.OTHER),
            // 방치 규칙이 닫은 줄도 사람이 닫은 것과 같은 Branch 작업이다.
            new Sample("branch.close", "방치 30일 규칙", AuditActionKind.BRANCH),
            new Sample("POST /universes/{universeId}/model-owners", null, AuditActionKind.GOVERNANCE),
            new Sample("POST /users/{userId}/roles", null, AuditActionKind.ROLE),
            new Sample("role.idp-sync", null, AuditActionKind.ROLE),
            // 설정 카드로 바꾼 역할도 화면에서 바꾼 것과 같은 갈래다 — 누름(area 가 앞)과 인자 순서가 정해지지 않은 agent 의 첫 호출.
            new Sample("tool.EditSettings", "area=users op=update id=user1 values={roles=[SYSTEM_ADMIN]} confirm=true",
                    AuditActionKind.ROLE),
            new Sample("tool.EditSettings", "workflowId=w1 values={roles=[]} id=user1 op=update area=users",
                    AuditActionKind.ROLE),
            new Sample("tool.EditSettings", "area=roles op=set values={mappings=[]} confirm=true", AuditActionKind.ROLE),
            // Custom Role 과 Approval Rule 도 카드로 바꾼 것이 화면에서 바꾼 것과 같은 갈래다.
            new Sample("tool.EditSettings", "area=customRoles op=update id=3 values={members=[user1]} confirm=true",
                    AuditActionKind.ROLE),
            new Sample("tool.EditSettings", "area=approvalRules op=update id=MASKING_RELEASE values={maxDays=7}",
                    AuditActionKind.GOVERNANCE),
            // 걷어낸 Run now·무시의 옛 줄 — 감사 줄은 지우지 않는다. 카드로 누른 것도 화면에서 누른 것과 같은 편집이다.
            new Sample("POST /semantic-layer/drift/run", null, AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=driftWatch op=run confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "workflowId=w1 values={keys=[k1]} op=ignore area=driftWatch",
                    AuditActionKind.EDIT),
            // 카드로 바꾼 Semantic Table Owner·node 배선·context 도 화면에서 바꾼 것과 같은 갈래다.
            new Sample("POST /universes/{universeId}/table-owners", null, AuditActionKind.GOVERNANCE),
            new Sample("tool.EditSettings", "area=tableOwners op=update id=orders values={owners=[user1]} confirm=true",
                    AuditActionKind.GOVERNANCE),
            new Sample("tool.EditSettings", "values={toolNames=[GetSettings]} id=QUVI_BOT op=update area=pipelineNodes",
                    AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=pipelineTags op=update id=prompt:p1 confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "values={toolNames=[GetSettings]} id=QUVI_BOT op=update area=agentNodes",
                    AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=agentTags op=update id=prompt:p1 confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=toolTuning op=set confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=customContext op=disable id=3 confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=semanticContext op=update id=4 confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=myContext op=enable id=5 confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditSettings", "area=myContext op=set values={restoreTo=7} confirm=true",
                    AuditActionKind.REVERT),
            new Sample("tool.EditSettings", "values={restoreTo=7} op=set area=myContext", AuditActionKind.REVERT),
            new Sample("tool.EditSettings", "area=personalContext op=delete id=6 confirm=true", AuditActionKind.EDIT),
            // 역할을 건드리지 않은 설정 카드는 그 밖이다.
            new Sample("tool.EditSettings", "area=users op=update id=user1 values={expiresAt=2027-03-31T18:00}",
                    AuditActionKind.OTHER),
            new Sample("tool.EditSettings", "settings={evalRetentionDays=5} confirm=true", AuditActionKind.OTHER),
            // POST 로 도는 읽기는 Semantic Layer 를 바꾸지 않는다.
            new Sample("POST /semantic-layer/import/preview", null, AuditActionKind.OTHER),
            new Sample("POST /semantic-layer/versions/{id}/sql-test-cascade-preview", null, AuditActionKind.OTHER),
            new Sample("POST /semantic-layer/versions/{versionId}/retrieval/search-test", null, AuditActionKind.OTHER),
            new Sample("POST /semantic-layer/manifest-for-sql", null, AuditActionKind.OTHER),
            new Sample("POST /note/search-test", null, AuditActionKind.OTHER),
            new Sample("POST /note/document-queries/{id}/assay", null, AuditActionKind.OTHER),
            new Sample("POST /universes/{id}/delete", null, AuditActionKind.OTHER),
            new Sample("tool.EditEval", null, AuditActionKind.OTHER),
            new Sample("universe.assign", null, AuditActionKind.OTHER),
            // Guard Rule 추가·고치기·지우기는 화면에서 하든 카드로 하든 편집이다. 저장하지 않는 판정과 같은 영역의 다른 버튼은 그 밖이다.
            new Sample("POST /query-guard/rules", null, AuditActionKind.EDIT),
            new Sample("POST /query-guard/rules/{ruleId}", null, AuditActionKind.EDIT),
            new Sample("POST /query-guard/rules/{ruleId}/delete", null, AuditActionKind.EDIT),
            new Sample("POST /query-guard/rules/7/delete", null, AuditActionKind.EDIT),
            new Sample("POST /query-guard/rules/try", null, AuditActionKind.OTHER),
            new Sample("tool.EditResources", "area=queryGuard op=addRule values={name=parallel-cap} confirm=true",
                    AuditActionKind.EDIT),
            new Sample("tool.EditResources", "workflowId=w1 values={enabled=false} id=7 op=updateRule area=queryGuard",
                    AuditActionKind.EDIT),
            new Sample("tool.EditResources", "area=queryGuard op=deleteRule id=7 confirm=true", AuditActionKind.EDIT),
            new Sample("tool.EditResources", "area=queryGuard op=cancel confirm=true", AuditActionKind.OTHER),
            // 스케줄러의 Query Guard cycle 은 바꾼 것이 아니다 — 앞 이름으로 쌓인 줄도 같다.
            new Sample("query-guard.cycle.start", null, AuditActionKind.OTHER),
            new Sample("yaja.cycle.resume", null, AuditActionKind.OTHER));

    @Test
    void 줄마다_보이는_Action_이_정해진_갈래다() {
        SAMPLES.forEach(sample -> assertThat(AuditActionKind.of(sample.action(), sample.summary()))
                .as(sample.action() + " " + sample.summary()).isEqualTo(sample.expected()));
    }

    @Test
    void Action_으로_거른_줄은_그_Action_으로_보이고_모든_줄이_한_갈래에만_걸린다() {
        String marker = "action-filter-" + UUID.randomUUID();
        Set<Long> saved = new HashSet<>();
        SAMPLES.forEach(sample -> saved.add(save(sample, marker, true).getAuditLogId()));

        Set<Long> seen = new HashSet<>();
        for (AuditActionKind kind : AuditActionKind.values()) {
            List<AuditLog> rows = auditLogQueryRepository.find(condition(kind, marker), 0, 200).content();
            for (AuditLog row : rows) {
                assertThat(AuditActionKind.of(row.getAction(), row.getRequestSummary())).as(row.getAction()).isEqualTo(kind);
                assertThat(seen.add(row.getAuditLogId())).as("두 갈래에 걸림: " + row.getAction()).isTrue();
            }
        }
        assertThat(seen).isEqualTo(saved);
    }

    @Test
    void 갈래별_건수가_거른_줄_수와_같다() {
        String marker = "action-count-" + UUID.randomUUID();
        SAMPLES.forEach(sample -> save(sample, marker, !sample.action().equals(REVIEWS)));

        AuditActionKindCounts counts = auditLogQueryRepository.count(condition(null, marker));
        for (AuditActionKind kind : AuditActionKind.values()) {
            long listed = auditLogQueryRepository.find(condition(kind, marker), 0, 200).total();
            assertThat(counts.byKind().getOrDefault(kind, 0L)).as(kind.name()).isEqualTo(listed);
        }
        assertThat(counts.blocked()).isEqualTo(SAMPLES.stream().filter(s -> s.action().equals(REVIEWS)).count());
    }

    @Test
    void 바뀐_것_막힌_것은_바꾼_갈래의_줄과_막힌_줄이고_건수가_목록과_같다() {
        String marker = "changes-or-blocked-" + UUID.randomUUID();
        Set<Long> expected = new HashSet<>();
        for (int i = 0; i < SAMPLES.size(); i++) {
            Sample sample = SAMPLES.get(i);
            // 갈래마다 허용과 차단이 섞이게 번갈아 막는다 — 접어 둔 갈래의 막힌 줄이 범위에 드는지 본다.
            boolean allowed = i % 2 == 0;
            long id = save(sample, marker, allowed).getAuditLogId();
            if (sample.expected().isChange() || !allowed) {
                expected.add(id);
            }
        }

        AuditLogCondition changes = new AuditLogCondition(null, null, marker, null, null, null, null, null, true, null);
        var listed = auditLogQueryRepository.find(changes, 0, 200);
        assertThat(listed.content()).extracting(AuditLog::getAuditLogId).containsExactlyInAnyOrderElementsOf(expected);

        AuditActionKindCounts counts = auditLogQueryRepository.count(changes.withoutKind());
        assertThat(counts.changesOrBlocked(null)).isEqualTo(listed.total());
        assertThat(counts.total(null)).isEqualTo(SAMPLES.size());
        for (AuditActionKind kind : AuditActionKind.values()) {
            AuditLogCondition both = new AuditLogCondition(null, kind, marker, null, null, null, null, null, true, null);
            assertThat(counts.changesOrBlocked(kind)).as(kind.name())
                    .isEqualTo(auditLogQueryRepository.find(both, 0, 200).total());
        }
    }

    @Test
    void Target_조각의_밑줄과_퍼센트는_글자_그대로_찾힌다() {
        String marker = "target-literal-" + UUID.randomUUID();
        Sample edit = new Sample("POST /semantic-layer/models/{id}", null, AuditActionKind.EDIT);
        save(edit, marker + "-sales_order", true);
        save(edit, marker + "-salesXorder", true);

        assertThat(auditLogQueryRepository.find(condition(null, marker + "-SALES_ORDER"), 0, 10).content())
                .extracting(AuditLog::getTarget).containsExactly(marker + "-sales_order");
        assertThat(auditLogQueryRepository.count(condition(null, marker + "-sales_order")).byKind())
                .containsEntry(AuditActionKind.EDIT, 1L);
        assertThat(auditLogQueryRepository.find(condition(null, marker + "%order"), 0, 10).total()).isZero();
    }

    @Test
    void 옛_이름으로_적힌_지난_줄도_새_접두의_Target_조각으로_찾힌다() {
        String marker = "retired-prefix-" + UUID.randomUUID();
        Sample edit = new Sample("POST /semantic-layer/models/{id}", null, AuditActionKind.EDIT);
        save(edit, "model " + marker + "-Orders", true);
        save(edit, "table " + marker + "-Orders", true);
        save(edit, "element " + marker + "-Orders.amount", true);

        assertThat(auditLogQueryRepository.find(condition(null, "Table " + marker + "-Orders"), 0, 10).content())
                .extracting(AuditLog::getTarget)
                .containsExactlyInAnyOrder("model " + marker + "-Orders", "table " + marker + "-Orders");
        assertThat(auditLogQueryRepository.count(condition(null, "column " + marker + "-Orders.amount")).byKind())
                .containsEntry(AuditActionKind.EDIT, 1L);
    }

    private AuditLog save(Sample sample, String marker, boolean allowed) {
        return auditLogRepository.save(AuditLog.builder().actor("tester").action(sample.action())
                .target(marker).allowed(allowed).requestSummary(sample.summary()).build());
    }

    private static AuditLogCondition condition(AuditActionKind kind, String marker) {
        return new AuditLogCondition(null, kind, marker, null, null, null, null);
    }
}
