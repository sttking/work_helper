package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.tool.ToolAccess.Access;
import com.daquv.quvi.config.security.QuviRole;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 가 싣는 도구는 대화하는 사람의 역할이 정한다. Semantic Layer 역할은 전부를 받고, 정의를 쓸 수
 * 없는 사람은 편집 도구 자리에 Suggest 도구를 받고, Auditor 는 읽고 말(댓글·Question·Suggestion)만 남기며 Suggestion 의 판정
 * 카드를 세우되 판정하지는 않고, Access Admin 만 가진 사람은 대화하되 그 역할이 여는 화면의 도구(설정 영역, Audit Log·Resources Version)만
 * 받고, 그 밖의 사람에게는 아무것도 실리지 않는다. 화면이 일부 역할에게만 열리는 읽기는 그 화면을 여는 사람에게만 실린다.
 *
 * Rule: MSF-I15
 */
class ToolsFollowRolesTest {

    private static final Set<QuviRole> EDITOR = QuviRole.expand(Set.of(QuviRole.SL_EDITOR));
    private static final Set<QuviRole> MAINTAINER = QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER));
    private static final Set<QuviRole> UNIVERSE_ADMIN = Set.of(QuviRole.UNIVERSE_ADMIN);
    private static final Set<QuviRole> AUDITOR = Set.of(QuviRole.AUDITOR);
    private static final Set<QuviRole> ACCESS_ADMIN = Set.of(QuviRole.ACCESS_ADMIN);

    @Test
    void aSemanticLayerLevelGetsEveryTool() {
        for (ToolName t : ToolName.values()) {
            // 로그 ring 은 Universe 로 좁히지 못해 System Admin 만 읽는다 — 아래 theLogRingIsReadOnlyBySystemAdmin.
            // Audit Log 는 그 화면을 읽는 역할만 — 아래 theAuditLogLoadsForTheRolesThatReadItsScreen. 조회 목적 기록은 ReadInquiryPurposesHandlerTest.
            if (t == ToolName.GET_LOG || t == ToolName.READ_AUDIT_LOG || t == ToolName.READ_INQUIRY_PURPOSES) {
                continue;
            }
            assertThat(ToolAccess.of(t.wire(), EDITOR)).as(t.wire()).isEqualTo(Access.LOAD);
            assertThat(ToolAccess.of(t.wire(), MAINTAINER)).as(t.wire()).isEqualTo(Access.LOAD);
        }
    }

    @Test
    void theSettingsCardLoadsOnlyForTheRolesThatSaveSettings() {
        assertThat(ToolAccess.of(ToolName.EDIT_RESOURCES.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_RESOURCES.wire(), Set.of(QuviRole.SYSTEM_ADMIN)))
                .isEqualTo(Access.LOAD);
        // Starter Question 화면은 Editor 가 저장한다
        assertThat(ToolAccess.of(ToolName.EDIT_RESOURCES.wire(), EDITOR)).isEqualTo(Access.LOAD);
        // Users 화면의 영역은 Access Admin 이 저장한다
        assertThat(ToolAccess.of(ToolName.EDIT_RESOURCES.wire(), ACCESS_ADMIN)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_RESOURCES.wire(), AUDITOR)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.READ_RESOURCES.wire(), AUDITOR)).isEqualTo(Access.LOAD);
    }

    @Test
    void withoutEditorADefinitionWriteBecomesItsSuggestion() {
        assertThat(ToolAccess.of(ToolName.ADD_EXPRESSION.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.SUGGEST);
        assertThat(ToolAccess.of(ToolName.EDIT_TABLE.wire(), AUDITOR)).isEqualTo(Access.SUGGEST);
        // 짝인 Suggest 도구가 없는 쓰기는 싣지 않는다.
        assertThat(ToolAccess.of(ToolName.SET_COLUMN_VISIBILITY.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.EDIT_DOCUMENT.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.HIDE);
        // Branch 를 여는 것은 화면처럼 Editor 다.
        assertThat(ToolAccess.of(ToolName.CREATE_BRANCH.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.CREATE_BRANCH.wire(), AUDITOR)).isEqualTo(Access.HIDE);
        // Version 수명의 카드는 세션을 옮기는 op 이 콘솔의 version 줄처럼 누구에게나 서서 대화하는 사람 모두에게 실린다 — 나머지 op 의
        // Editor·Approver 는 핸들러가 카드 전에 잰다(BranchCardHandlerTest).
        assertThat(ToolAccess.of(ToolName.EDIT_VERSIONS.wire(), AUDITOR)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_VERSIONS.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
        // context 도 Version 에 쓰는 정의다 — Universe Admin 이라도 Semantic Layer level 이 없으면 Suggestion 으로 낸다.
        assertThat(ToolAccess.of(ToolName.ADD_CONTEXT.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.SUGGEST);
        assertThat(ToolAccess.of(ToolName.EDIT_CONTEXT.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.SUGGEST);
        assertThat(ToolAccess.of(ToolName.EDIT_TABLE.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.SUGGEST);
        // 다만 EditContext·EditTable 은 그 화면의 설정 영역(Agent 배선·Drift Watch 등)을 받아 Suggest 짝 곁에 함께 선다 — area
        // 없는 호출은 Suggest 짝처럼 Suggestion 을 남긴다. 영역이 없는 편집 도구는 함께 서지 않는다.
        assertThat(ToolAccess.loadsForAreasOnly(ToolName.EDIT_CONTEXT.wire(), UNIVERSE_ADMIN)).isTrue();
        assertThat(ToolAccess.loadsForAreasOnly(ToolName.EDIT_TABLE.wire(), UNIVERSE_ADMIN)).isTrue();
        assertThat(ToolAccess.loadsForAreasOnly(ToolName.ADD_CONTEXT.wire(), UNIVERSE_ADMIN)).isFalse();
        assertThat(ToolAccess.loadsForAreasOnly(ToolName.EDIT_COLUMN.wire(), UNIVERSE_ADMIN)).isFalse();
        assertThat(ToolAccess.of(ToolName.DELETE_CONTEXT.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.SUGGEST);
        // Universe Admin 은 Version 정의 밖의 일을 그대로 한다.
        assertThat(ToolAccess.of(ToolName.EDIT_EVAL.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
    }

    @Test
    void anAuditorReadsAndLeavesWordsButChangesNothing() {
        for (ToolName read : new ToolName[]{ToolName.LIST_TABLES, ToolName.GET_TABLE_SCHEMA, ToolName.EXECUTE_SQL,
                ToolName.LIST_COLUMN_LABELS, ToolName.LIST_DOCUMENTS, ToolName.READ_EVAL, ToolName.LIST_WORKFLOWS,
                ToolName.GET_WORKFLOW_TRACE, ToolName.LIST_SUGGESTIONS, ToolName.REVIEW_SUGGESTION,
                // EditIssues 는 댓글·Question 때문에 실린다 — Issue 를 바꾸는 op 는 핸들러가 거절한다
                // (IssueCardToolsWriteOnlyOnAPressTest).
                ToolName.EDIT_ISSUES, ToolName.SUGGEST_ADD_EVAL_CASE,
                ToolName.READ_ISSUES, ToolName.READ_VERSIONS}) {
            assertThat(ToolAccess.of(read.wire(), AUDITOR)).as(read.wire()).isEqualTo(Access.LOAD);
        }
        for (ToolName work : new ToolName[]{ToolName.EDIT_EVAL, ToolName.EDIT_COLUMN_LABEL,
                ToolName.CREATE_BRANCH}) {
            assertThat(ToolAccess.of(work.wire(), AUDITOR)).as(work.wire()).isEqualTo(Access.HIDE);
        }
        assertThat(ToolAccess.of(ToolName.EDIT_CONTEXT.wire(), AUDITOR)).isEqualTo(Access.SUGGEST);
    }

    // Decision Training 의 쓰기 하나는 Training Run 을 시작하고 head 를 두고 지우는 운영 일 때문에 curator 에게 실린다 — Training
    // Example 과 판정 방식을 쓰는 op 의 Editor 는 핸들러가 잰다(DecisionTrainingToolsKeepEachStepsGateTest).
    @Test
    void decisionTrainingReadsGoToReadersAndItsWriteToCurators() {
        assertThat(ToolAccess.of(ToolName.READ_TRAINING.wire(), AUDITOR)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_TRAINING.wire(), AUDITOR)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.EDIT_TRAINING.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_TRAINING.wire(), EDITOR)).isEqualTo(Access.LOAD);
    }

    // Universes 화면의 쓰기 하나는 접기 전 다섯 카드 도구처럼 curator 에게 실린다 — 누가 아무것도 얻거나 잃지 않는다. op 마다의
    // System Admin·Universe Admin 은 핸들러가 카드 전에 잰다(EditUniversesHandlerTest).
    // Pull Request 의 판정·닫기·merge 는 접기 전 세 도구처럼 curator 마다 실린다 — 접어 들어간 EditVersions 가 그 사람들에게 서야 아무도
    // 잃지 않는다. Auditor 에게도 실리지만 그 op 들은 핸들러가 카드 전에 거절한다(BranchCardHandlerTest).
    @Test
    void pullRequestActsStillLoadForEveryCurator() {
        for (Set<QuviRole> curator : List.of(UNIVERSE_ADMIN, Set.of(QuviRole.SYSTEM_ADMIN), EDITOR, MAINTAINER)) {
            assertThat(ToolAccess.of(ToolName.EDIT_VERSIONS.wire(), curator)).as(curator.toString())
                    .isEqualTo(Access.LOAD);
        }
    }

    @Test
    void universesReadGoesToReadersAndItsWriteToCurators() {
        assertThat(ToolAccess.of(ToolName.READ_UNIVERSES.wire(), AUDITOR)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_UNIVERSES.wire(), AUDITOR)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.EDIT_UNIVERSES.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_UNIVERSES.wire(), Set.of(QuviRole.SYSTEM_ADMIN)))
                .isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_UNIVERSES.wire(), EDITOR)).isEqualTo(Access.LOAD);
    }

    // 들이기는 그 안에서 역할이 갈린다 — 표를 고르지 않은 db 의 Physical Table 목록은 화면처럼 Universe Admin 도 읽고(Auditor 는
    // 아니다), 들이기는 Editor 만 한다(ImportTablesHandlerTest).
    @Test
    void theTableImportLoadsForWhoeverListsPhysicalTables() {
        assertThat(ToolAccess.of(ToolName.IMPORT_TABLES.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.IMPORT_TABLES.wire(), AUDITOR)).isEqualTo(Access.HIDE);
    }

    @Test
    void theLogRingIsReadOnlyBySystemAdmin() {
        assertThat(ToolAccess.of(ToolName.GET_LOG.wire(), Set.of(QuviRole.SYSTEM_ADMIN))).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.GET_LOG.wire(), UNIVERSE_ADMIN)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.GET_LOG.wire(), AUDITOR)).isEqualTo(Access.HIDE);
    }

    // 수집 기록은 Code Mapping 을 읽는 사람 모두의 것이다 — Auditor 도 읽고, 쓰기는 받지 않는다.
    @Test
    void codeMappingRunsLoadForTheRolesThatReadCodeMapping() {
        for (Set<QuviRole> reader : List.of(UNIVERSE_ADMIN, Set.of(QuviRole.SYSTEM_ADMIN), EDITOR, MAINTAINER,
                AUDITOR)) {
            assertThat(ToolAccess.of(ToolName.LIST_CODE_MAPPING_RUNS.wire(), reader)).as("%s", reader)
                    .isEqualTo(Access.LOAD);
        }
        assertThat(ToolAccess.of(ToolName.EDIT_CODE_MAPPINGS.wire(), AUDITOR)).isEqualTo(Access.HIDE);
    }

    @Test
    void theAuditLogLoadsForTheRolesThatReadItsScreen() {
        for (Set<QuviRole> reader : List.of(UNIVERSE_ADMIN, Set.of(QuviRole.SYSTEM_ADMIN), AUDITOR,
                QuviRole.expand(Set.of(QuviRole.ACCESS_ADMIN, QuviRole.SL_EDITOR)))) {
            assertThat(ToolAccess.of(ToolName.READ_AUDIT_LOG.wire(), reader)).as("%s", reader)
                    .isEqualTo(Access.LOAD);
        }
        // Semantic Layer 역할만으로는 Audit Log 화면이 열리지 않는다.
        assertThat(ToolAccess.of(ToolName.READ_AUDIT_LOG.wire(), EDITOR)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of(ToolName.READ_AUDIT_LOG.wire(), MAINTAINER)).isEqualTo(Access.HIDE);
    }

    @Test
    void someoneTheAgentDoesNotWorkForGetsNothing() {
        assertThat(ToolAccess.mayConverse(Set.of())).isFalse();
        for (ToolName t : ToolName.values()) {
            assertThat(ToolAccess.of(t.wire(), Set.of())).as(t.wire()).isEqualTo(Access.HIDE);
        }
    }

    // 역할을 주는 사람은 대화하되, 그 역할이 여는 화면(Users·Audit Log·Resources Version)의 도구만 받는다 — Semantic Layer·Issue 를
    // 읽는 도구도, Branch 를 옮기는 카드도, 운영자가 붙인 MCP 도구도 받지 않는다.
    @Test
    void anAccessAdminAloneTalksButLoadsOnlyTheToolsOfItsOwnScreens() {
        Set<ToolName> own = Set.of(ToolName.READ_RESOURCES, ToolName.EDIT_RESOURCES, ToolName.READ_PIPELINES,
                ToolName.READ_AUDIT_LOG);

        assertThat(ToolAccess.mayConverse(ACCESS_ADMIN)).isTrue();
        assertThat(ToolAccess.readsCuration(ACCESS_ADMIN)).isFalse();
        for (ToolName t : ToolName.values()) {
            assertThat(ToolAccess.of(t.wire(), ACCESS_ADMIN)).as(t.wire())
                    .isEqualTo(own.contains(t) ? Access.LOAD : Access.HIDE);
        }
        assertThat(ToolAccess.of("crm__updateCustomer", ACCESS_ADMIN)).isEqualTo(Access.HIDE);
    }

    // 둘째 줄은 Access Admin "만" 가진 사람의 것이다 — 큐레이션 역할을 함께 가진 사람은 그 역할의 도구를 그대로 받는다.
    @Test
    void anAccessAdminWhoAlsoCuratesKeepsTheCuratorsTools() {
        Set<QuviRole> both = QuviRole.expand(Set.of(QuviRole.ACCESS_ADMIN, QuviRole.SL_EDITOR));

        assertThat(ToolAccess.readsCuration(both)).isTrue();
        assertThat(ToolAccess.of(ToolName.ADD_EXPRESSION.wire(), both)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.READ_ISSUES.wire(), both)).isEqualTo(Access.LOAD);
        assertThat(ToolAccess.of(ToolName.EDIT_VERSIONS.wire(), both)).isEqualTo(Access.LOAD);
    }

    @Test
    void anUnknownToolIsTreatedAsAChange() {
        assertThat(ToolAccess.of("crm__updateCustomer", AUDITOR)).isEqualTo(Access.HIDE);
        assertThat(ToolAccess.of("crm__updateCustomer", UNIVERSE_ADMIN)).isEqualTo(Access.LOAD);
    }
}
