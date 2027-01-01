package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.common.WithNames;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 는 Branch 를 스스로 옮기거나 닫거나 merge 하지 않고, Pull Request 를 스스로 승인·닫기·merge 하지
 *          않으며, main 을 스스로 되돌리지도 않는다: 도구는 카드를
 *          세울 뿐 아무것도 쓰지 않고, 이 사람이 지금 누를 수 없는 카드(역할, 상태, 남의 Pull Request, 다른 Universe 의 version,
 *          merge 를 막는 것)는 세우지 않으며, 누를 사람이 없는 turn 에서는 카드도 세우지 않는다. MCP 에서는 세션을 다른 Branch 로
 *          옮기는 카드를 세우지 않는다 — 거기서는 사람이 부르는 prompt 가 옮긴다. 병합 앞의 미리보기(op test)는 카드가 아니라 아무것도 쓰지 않아 사람 없는
 *          turn 에서도 돈다.
 *
 * Rule: SV-I28
 */
class BranchCardHandlerTest {

    private static final long UNIVERSE = 1L;
    private static final long MAIN = 10L;
    private static final long OLD_MAIN = 9L;
    private static final long BRANCH = 42L;

    private final SlVersionController versions = mock(SlVersionController.class);
    private final SlReviewService reviews = mock(SlReviewService.class);
    private final LayerVersionRepository repository = mock(LayerVersionRepository.class);
    private final SemanticTableRepository tables = mock(SemanticTableRepository.class);
    private final SettingService settings = mock(SettingService.class);
    private final BranchCardHandler handler = new BranchCardHandler(versions, reviews, repository, tables, settings);
    private AgentState state;
    private LayerVersion main;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("op");
        authenticate(Set.of(QuviRole.SL_MAINTAINER));
        when(settings.universeIdOf("op")).thenReturn(UNIVERSE);
        main = version(MAIN, "main", LayerVersionStatus.ACTIVE, OLD_MAIN, "first");
        version(OLD_MAIN, "main", LayerVersionStatus.MERGED, null, null);
        version(BRANCH, "fix-revenue", LayerVersionStatus.ACTIVE, MAIN, "fix revenue");
        doReturn(ResponseEntity.ok(SuccessResponse.success(main))).when(versions).getMainVersion(UNIVERSE);
        when(tables.existsByVersionId(MAIN)).thenReturn(true);
        conflicts(List.of());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void merge_는_카드를_세울_뿐_merge_하지_않고_화면이_보이는_충돌과_영향받는_Eval_Case_를_싣는다() throws Exception {
        conflicts(List.of("expression:net_sales"));

        JsonNode r = call("merge", "versionId", BRANCH);

        assertThat(r.path("success").asBoolean()).as(r.toString()).isTrue();
        assertThat(r.path("data").path("applied").asBoolean()).isFalse();
        JsonNode card = r.path("data").path("suggestion");
        assertThat(card.path("kind").asText()).isEqualTo("branch");
        assertThat(card.path("act").asText()).isEqualTo("merge");
        assertThat(card.path("mode").asText()).isEqualTo("direct");
        assertThat(card.path("versionId").asLong()).isEqualTo(BRANCH);
        assertThat(card.path("branchName").asText()).isEqualTo("fix-revenue");
        assertThat(card.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(card.path("conflicts").get(0).asText()).isEqualTo("expression:net_sales");
        assertThat(card.path("affectedTests").get(0).asText()).startsWith("main #7 monthly sales");
        verify(reviews).requireDirectlyMergeable(BRANCH, List.of());
        verifyNothingWritten();
    }

    @Test
    void 고른_항목이면_부분_merge_이고_main_에_Semantic_Table_이_없으면_첫_들여오기다() throws Exception {
        JsonNode partial = call("merge", "versionId", BRANCH, "entries", List.of("expression:net_sales"));
        assertThat(partial.path("data").path("suggestion").path("mode").asText()).isEqualTo("partial");
        assertThat(partial.path("data").path("suggestion").path("entries").get(0).asText())
                .isEqualTo("expression:net_sales");

        when(tables.existsByVersionId(MAIN)).thenReturn(false);
        when(tables.existsByVersionId(BRANCH)).thenReturn(true);
        JsonNode firstImport = call("merge", "versionId", BRANCH);
        JsonNode picked = call("merge", "versionId", BRANCH, "entries", List.of("expression:net_sales"));

        assertThat(firstImport.path("data").path("suggestion").path("mode").asText()).isEqualTo("first-import");
        assertThat(picked.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        verifyNothingWritten();
    }

    @Test
    void 바로_들일_수_없는_사람과_막힌_Branch_에는_merge_카드를_세우지_않는다() throws Exception {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "Maintainer 만 바로 들인다"))
                .when(reviews).requireDirectlyMergeable(BRANCH, List.of());
        JsonNode notMaintainer = call("merge", "versionId", BRANCH);

        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "바로 merge 할 수 없습니다 — 오너 승인 대기"))
                .when(reviews).requireDirectlyMergeable(BRANCH, List.of("expression:net_sales"));
        JsonNode blocked = call("merge", "versionId", BRANCH, "entries", List.of("expression:net_sales"));

        assertThat(notMaintainer.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(blocked.path("success").asBoolean()).isFalse();
        assertThat(blocked.path("error").path("message").asText()).contains("오너 승인 대기");
        verifyNothingWritten();
    }

    @Test
    void 다른_Universe_의_version_에는_카드를_세우지_않는다() throws Exception {
        LayerVersion foreign = version(77L, "theirs", LayerVersionStatus.ACTIVE, 70L, null);
        when(foreign.getUniverseId()).thenReturn(2L);
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED)).when(versions).getMainVersion(2L);

        JsonNode r = call("closeBranch", "versionId", 77L);

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNothingWritten();
    }

    @Test
    void Pull_Request_는_그_제안자만_거둔다() throws Exception {
        version(BRANCH, "fix-revenue", LayerVersionStatus.PR_OPEN, MAIN, "fix revenue");
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "PR 은 그 제안자만 취소할 수 있습니다"))
                .when(reviews).requireProposerToCancel(any());

        JsonNode r = call("withdrawPullRequest", "versionId", BRANCH);

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNothingWritten();
    }

    @Test
    void 상태가_맞지_않는_Branch_에는_카드를_세우지_않는다() throws Exception {
        JsonNode withdrawActive = call("withdrawPullRequest", "versionId", BRANCH);
        JsonNode reopenActive = call("reopenBranch", "versionId", BRANCH);
        version(BRANCH, "fix-revenue", LayerVersionStatus.PR_OPEN, MAIN, "fix revenue");
        JsonNode closeFrozen = call("closeBranch", "versionId", BRANCH);
        JsonNode deleteFrozen = call("deleteVersion", "versionId", BRANCH);

        for (JsonNode r : List.of(withdrawActive, reopenActive, closeFrozen, deleteFrozen)) {
            assertThat(r.path("error").path("code").asText()).as(r.toString())
                    .isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        }
        assertThat(closeFrozen.path("error").path("message").asText()).contains("withdrawPullRequest");
        verifyNothingWritten();
    }

    @Test
    void 닫기와_다시_열기는_카드를_세울_뿐이다() throws Exception {
        JsonNode close = call("closeBranch", "versionId", BRANCH);
        version(BRANCH, "fix-revenue", LayerVersionStatus.CLOSED, MAIN, "fix revenue");
        when(repository.existsById(MAIN)).thenReturn(true);
        JsonNode reopen = call("reopenBranch", "versionId", BRANCH);

        assertThat(close.path("data").path("suggestion").path("act").asText()).isEqualTo("close");
        assertThat(reopen.path("data").path("suggestion").path("act").asText()).isEqualTo("reopen");
        assertThat(reopen.path("data").path("suggestion").path("status").asText()).isEqualTo("CLOSED");
        verify(reviews).requireProposerToReopen(BRANCH);
        verifyNothingWritten();
    }

    @Test
    void Semantic_Layer_Editor_가_아니면_Branch_카드를_세우지_않고_main_되돌리기와_첫_main_은_Approver_몫이다() throws Exception {
        authenticate(Set.of(QuviRole.UNIVERSE_ADMIN));
        JsonNode admin = call("closeBranch", "versionId", BRANCH);

        authenticate(Set.of(QuviRole.SL_EDITOR));
        JsonNode revert = call("revertMain", "versionId", OLD_MAIN);
        JsonNode deleteOldMain = call("deleteVersion", "versionId", OLD_MAIN);
        JsonNode create = call("createMain");

        for (JsonNode r : List.of(admin, revert, deleteOldMain, create)) {
            assertThat(r.path("error").path("code").asText()).as(r.toString()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        }
        verifyNothingWritten();
    }

    @Test
    void main_되돌리기는_옛_commit_에만_서고_카드는_그것을_main_으로_보인다() throws Exception {
        JsonNode current = call("revertMain", "versionId", MAIN);
        JsonNode branch = call("revertMain", "versionId", BRANCH);
        JsonNode old = call("revertMain", "versionId", OLD_MAIN);
        JsonNode delete = call("deleteVersion", "versionId", OLD_MAIN);

        assertThat(current.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(branch.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(old.path("data").path("suggestion").path("act").asText()).isEqualTo("revert");
        assertThat(old.path("data").path("suggestion").path("status").asText()).isEqualTo("MAIN");
        assertThat(delete.path("data").path("suggestion").path("status").asText()).isEqualTo("MAIN");
        verifyNothingWritten();
    }

    @Test
    void 첫_main_은_main_이_없는_Universe_에만_세운다() throws Exception {
        JsonNode exists = call("createMain", "message", "first");
        doThrow(new BusinessException(ExceptionMessage.NOT_FOUND)).when(versions).getMainVersion(UNIVERSE);
        JsonNode none = call("createMain", "message", "first");

        assertThat(exists.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        JsonNode card = none.path("data").path("suggestion");
        assertThat(card.path("act").asText()).isEqualTo("create-version");
        assertThat(card.path("universeId").asLong()).isEqualTo(UNIVERSE);
        assertThat(card.path("message").asText()).isEqualTo("first");
        assertThat(card.has("versionId")).isFalse();
        verifyNothingWritten();
    }

    @Test
    void Pull_Request_열기는_제목이_있어야_하고_고르지_않으면_main_에_오를_수_있는_변경_전부를_싣는다() throws Exception {
        JsonNode untitled = call("openPullRequest", "versionId", BRANCH);
        assertThat(untitled.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verifyNoInteractions(versions, reviews);

        JsonNode r = call("openPullRequest", "versionId", BRANCH, "title", "Revenue fix");
        JsonNode tuning = call("openPullRequest", "versionId", BRANCH, "title", "t",
                "entries", List.of(DiffCategory.TOOL_TUNING.getValue() + ":ExecuteSql"));

        JsonNode card = r.path("data").path("suggestion");
        assertThat(card.path("act").asText()).isEqualTo("open-pr");
        assertThat(card.path("title").asText()).isEqualTo("Revenue fix");
        assertThat(card.path("entries")).hasSize(1);
        assertThat(card.path("entries").get(0).asText()).isEqualTo("expression:net_sales");
        assertThat(tuning.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        verifyNothingWritten();
    }

    @Test
    void 이름만_고쳐도_카드는_지금_message_를_그대로_싣는다() throws Exception {
        JsonNode rename = call("editBranch", "versionId", BRANCH, "branchName", "fix-net-sales");
        JsonNode same = call("editBranch", "versionId", BRANCH, "branchName", "fix-revenue");
        JsonNode none = call("editBranch", "versionId", BRANCH);

        JsonNode card = rename.path("data").path("suggestion");
        assertThat(card.path("newBranchName").asText()).isEqualTo("fix-net-sales");
        assertThat(card.path("message").asText()).isEqualTo("fix revenue");
        assertThat(card.path("currentMessage").asText()).isEqualTo("fix revenue");
        assertThat(same.path("error").path("code").asText()).isEqualTo(ToolResponse.NO_OP_EDIT);
        assertThat(none.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verifyNothingWritten();
    }

    // incident 2026-12-31 (#11833): 대소문자만 다른 이름은 저장이 거절한다 — 누를 수 없는 카드를 세우지 않는다.
    @Test
    void 열린_다른_Branch_와_대소문자만_다른_이름으로_고치는_카드는_세우지_않는다() throws Exception {
        LayerVersion other = version(43L, "Net-Sales", LayerVersionStatus.PR_OPEN, MAIN, null);
        when(repository.findByUniverseIdAndBranchNameNotAndStatusInOrderByCreatedAtDesc(eq(UNIVERSE), eq("main"), any()))
                .thenReturn(List.of(other));

        JsonNode r = call("editBranch", "versionId", BRANCH, "branchName", "net-sales");

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(r.path("error").path("message").asText()).contains("Net-Sales").contains("43");
        verifyNothingWritten();
    }

    @Test
    void 되돌리기는_Branch_의_변경만_고르고_rebase_는_지금의_충돌을_싣는다() throws Exception {
        JsonNode unknown = call("discardChanges", "versionId", BRANCH, "entries", List.of("table:orders"));
        JsonNode discard = call("discardChanges", "versionId", BRANCH,
                "entries", List.of("expression:net_sales"));
        JsonNode upToDate = call("rebaseBranch", "versionId", BRANCH);

        version(BRANCH, "fix-revenue", LayerVersionStatus.ACTIVE, OLD_MAIN, "fix revenue");
        conflicts(List.of("expression:net_sales"));
        JsonNode rebase = call("rebaseBranch", "versionId", BRANCH,
                "resolutions", List.of(Map.of("entryKey", "expression:net_sales", "field", "expr", "choice", "theirs")));
        JsonNode stray = call("rebaseBranch", "versionId", BRANCH,
                "resolutions", List.of(Map.of("entryKey", "table:orders", "field", "label", "choice", "ours")));
        JsonNode badChoice = call("rebaseBranch", "versionId", BRANCH,
                "resolutions", List.of(Map.of("entryKey", "expression:net_sales", "field", "expr", "choice", "both")));

        assertThat(unknown.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(discard.path("data").path("suggestion").path("act").asText()).isEqualTo("discard");
        assertThat(upToDate.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        JsonNode card = rebase.path("data").path("suggestion");
        assertThat(card.path("conflicts").get(0).asText()).isEqualTo("expression:net_sales");
        assertThat(card.path("resolutions").get(0).path("choice").asText()).isEqualTo("theirs");
        assertThat(stray.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(badChoice.path("success").asBoolean()).isFalse();
        verifyNothingWritten();
    }

    @Test
    void 세션_옮기기는_열린_Branch_로만_세운다() throws Exception {
        JsonNode r = call("switchBranch", "versionId", BRANCH);
        assertThat(r.path("data").path("suggestion").path("act").asText()).isEqualTo("switch");
        state.setVersionId(BRANCH);
        assertThat(call("switchBranch", "versionId", BRANCH).path("error").path("code").asText())
                .isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        state.setVersionId(null);
        version(BRANCH, "fix-revenue", LayerVersionStatus.CLOSED, MAIN, "fix revenue");
        assertThat(call("switchBranch", "versionId", BRANCH).path("error").path("message").asText())
                .contains("reopenBranch");
        verifyNothingWritten();
    }

    @Test
    void MCP_에서도_열린_Branch_로_옮기는_카드를_세운다() throws Exception {
        state.setViaMcp(true);

        JsonNode own = call("switchBranch", "versionId", BRANCH);

        assertThat(own.path("data").path("suggestion").path("act").asText()).isEqualTo("switch");
        assertThat(own.path("data").path("suggestion").path("versionId").asLong()).isEqualTo(BRANCH);
        version(BRANCH, "fix-revenue", LayerVersionStatus.CLOSED, MAIN, "fix revenue");
        assertThat(call("switchBranch", "versionId", BRANCH).path("error").path("message").asText())
                .contains("reopenBranch");
        verifyNothingWritten();
    }

    @Test
    void Pull_Request_의_merge_는_kind_pull_request_카드를_세울_뿐_merge_하지_않는다() throws Exception {
        openPullRequest();
        reviewStatus(true, true, true);
        conflicts(List.of("expression:net_sales"));

        JsonNode r = call("merge", "versionId", BRANCH);

        assertThat(r.path("success").asBoolean()).as(r.toString()).isTrue();
        assertThat(r.path("data").path("applied").asBoolean()).isFalse();
        JsonNode card = r.path("data").path("suggestion");
        assertThat(card.path("kind").asText()).isEqualTo("pull-request");
        assertThat(card.path("act").asText()).isEqualTo("merge");
        assertThat(card.path("versionId").asLong()).isEqualTo(BRANCH);
        assertThat(card.path("title").asText()).isEqualTo("fix revenue");
        assertThat(card.has("entries")).isFalse();
        assertThat(card.has("mode")).isFalse();
        assertThat(card.path("conflicts").get(0).asText()).isEqualTo("expression:net_sales");
        assertThat(card.path("affectedTests").get(0).asText()).startsWith("main #7 monthly sales");
        verify(reviews).requireMergeable(BRANCH, null);
        verify(reviews, never()).requireDirectlyMergeable(anyLong(), any());
        verifyNothingWritten();
    }

    @Test
    void 검토가_막은_Pull_Request_는_merge_카드를_세우지_않고_막힌_이유를_돌려준다() throws Exception {
        openPullRequest();
        reviewStatus(true, false, true);
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "cannot merge yet: approvals pending"))
                .when(reviews).requireMergeable(BRANCH, null);

        JsonNode r = call("merge", "versionId", BRANCH);

        assertThat(r.path("success").asBoolean()).isFalse();
        assertThat(r.path("error").path("message").asText()).contains("approvals pending");
        verifyNothingWritten();
    }

    @Test
    void 판정할_수_없는_사람에게는_판정_카드를_닫을_수_없는_사람에게는_닫기_카드를_세우지_않는다() throws Exception {
        openPullRequest();
        reviewStatus(false, false, false);

        JsonNode review = call("reviewPullRequest", "versionId", BRANCH, "verdict", "APPROVED");
        JsonNode decline = call("declinePullRequest", "versionId", BRANCH, "reason", "duplicate");

        for (JsonNode r : List.of(review, decline)) {
            assertThat(r.path("error").path("code").asText()).as(r.toString())
                    .isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        }
        assertThat(decline.path("error").path("message").asText()).contains("withdrawPullRequest");
        verify(versions, never()).review(anyLong(), any());
        verify(versions, never()).declinePullRequest(anyLong(), any());
    }

    @Test
    void 판정과_닫기_카드는_말을_싣고_아무것도_쓰지_않는다() throws Exception {
        openPullRequest();
        reviewStatus(true, false, true);

        JsonNode review = call("reviewPullRequest", "versionId", BRANCH, "verdict", "changes_requested",
                "comment", "use net amount");
        JsonNode decline = call("declinePullRequest", "versionId", BRANCH, "reason", "duplicate");

        JsonNode reviewCard = review.path("data").path("suggestion");
        assertThat(reviewCard.path("kind").asText()).isEqualTo("pull-request");
        assertThat(reviewCard.path("act").asText()).isEqualTo("review");
        assertThat(reviewCard.path("verdict").asText()).isEqualTo("CHANGES_REQUESTED");
        assertThat(reviewCard.path("comment").asText()).isEqualTo("use net amount");
        JsonNode declineCard = decline.path("data").path("suggestion");
        assertThat(declineCard.path("act").asText()).isEqualTo("decline");
        assertThat(declineCard.path("reason").asText()).isEqualTo("duplicate");
        verify(versions, never()).review(anyLong(), any());
        verify(versions, never()).declinePullRequest(anyLong(), any());
        verifyNothingWritten();
    }

    @Test
    void 이유_없는_변경_요청과_닫기는_서버에_묻기_전에_거절한다() throws Exception {
        JsonNode changes = call("reviewPullRequest", "versionId", BRANCH, "verdict", "CHANGES_REQUESTED");
        JsonNode decline = call("declinePullRequest", "versionId", BRANCH);

        assertThat(changes.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(decline.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verifyNoInteractions(versions, reviews);
    }

    @Test
    void 열린_Pull_Request_가_아니면_판정_카드를_세우지_않는다() throws Exception {
        JsonNode r = call("reviewPullRequest", "versionId", BRANCH, "verdict", "APPROVED");

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(r.path("error").path("message").asText()).contains("not an open Pull Request");
    }

    // 접기 전 세 Pull Request 도구는 Auditor 에게 실리지 않았다 — EditVersions 는 실리니 그 op 들이 Auditor 를 거절해야 아무도 얻지 않는다.
    @Test
    void Auditor_는_Pull_Request_의_판정_닫기_merge_카드를_세우지_못한다() throws Exception {
        openPullRequest();
        reviewStatus(true, true, true);
        authenticate(Set.of(QuviRole.AUDITOR));

        JsonNode review = call("reviewPullRequest", "versionId", BRANCH, "verdict", "APPROVED");
        JsonNode decline = call("declinePullRequest", "versionId", BRANCH, "reason", "duplicate");
        JsonNode merge = call("merge", "versionId", BRANCH);

        for (JsonNode r : List.of(review, decline, merge)) {
            assertThat(r.path("error").path("code").asText()).as(r.toString()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        }
        verify(reviews, never()).requireMergeable(anyLong(), any());
    }

    @Test
    void 사람이_없는_turn_에서는_카드를_세우지_않는다() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode r = call("merge", "versionId", BRANCH);

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.TOOL_NOT_AVAILABLE);
        verifyNoInteractions(versions, reviews);
    }

    @Test
    void op_이_없거나_모르는_값이면_카드를_세우지_않는다() throws Exception {
        assertThat(call(null, "versionId", BRANCH).path("error").path("code").asText())
                .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        JsonNode unknown = call("squash", "versionId", BRANCH);
        assertThat(unknown.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(unknown.path("error").path("message").asText()).contains("reviewPullRequest");
        assertThat(call("mergeBranch", "versionId", BRANCH).path("error").path("code").asText())
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verifyNothingWritten();
    }

    @Test
    void op_test_는_사람이_없는_turn_에서도_병합_검증을_카드_없이_돌려_준다_Auditor_도_읽는다() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        authenticate(Set.of(QuviRole.AUDITOR));
        SlValidationResult report = SlValidationResult.builder().totalIssues(1).errorCount(1).warnCount(0)
                .issues(List.of(ValidationIssue.builder().severity(ValidationIssue.Severity.ERROR)
                        .type(ValidationIssue.IssueType.JOIN_PARSE_ERROR).message("cannot parse").entityId(41L)
                        .entityName("orders_customers").entityKind("JOIN").build())).build();
        doReturn(ResponseEntity.ok(SuccessResponse.success(report))).when(versions).previewMergeValidation(BRANCH);

        JsonNode r = call("test", "test", "mergeValidation", "versionId", BRANCH);

        assertThat(r.path("success").asBoolean()).as(r.toString()).isTrue();
        assertThat(r.path("data").has("applied")).as("a preview is no card").isFalse();
        assertThat(r.path("data").path("test").asText()).isEqualTo("mergeValidation");
        JsonNode result = r.path("data").path("result");
        assertThat(result.path("totalIssues").asInt()).isEqualTo(1);
        assertThat(result.path("issues").get(0).path("entityName").asText()).isEqualTo("orders_customers");
        verifyNothingWritten();
    }

    @Test
    void op_test_evalCaseCascade_는_고른_항목으로_깨질_Eval_Case_를_읽고_Auditor_에게는_닫혀_있다() throws Exception {
        EvalCaseMergeCascadeDto cascade = EvalCaseMergeCascadeDto.builder().universeId(UNIVERSE).affected(List.of(
                EvalCaseMergeCascadeDto.AffectedTest.builder().evalCaseId(3).displayNo(3).inputQuestion("sales by region")
                        .reason("Semantic Table 'orders' deleted").deletedEntityKey("table:orders").fixedInBranch(false)
                        .build())).build();
        doReturn(ResponseEntity.ok(SuccessResponse.success(cascade))).when(versions)
                .previewEvalCaseCascade(eq(BRANCH), argThat(r -> List.of("table:orders").equals(r.getSelectedEntries())));

        JsonNode r = call("test", "test", "evalCaseCascade", "versionId", BRANCH, "entries", List.of("table:orders"));

        JsonNode result = r.path("data").path("result");
        assertThat(result.path("affected").get(0).path("displayNo").asInt()).isEqualTo(3);
        assertThat(result.path("empty").asBoolean()).isFalse();
        verifyNothingWritten();

        authenticate(Set.of(QuviRole.AUDITOR));
        JsonNode auditor = call("test", "test", "evalCaseCascade", "versionId", BRANCH, "entries", List.of("table:orders"));
        assertThat(auditor.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verify(versions, times(1)).previewEvalCaseCascade(any(), any());
    }

    @Test
    void op_test_는_받지_않는_칸과_모르는_시험과_빠진_칸을_컨트롤러에_닿기_전에_거절한다() throws Exception {
        JsonNode noTest = call("test", "versionId", BRANCH);
        JsonNode unknown = call("test", "test", "mergeIt", "versionId", BRANCH);
        JsonNode extra = call("test", "test", "mergeValidation", "versionId", BRANCH, "title", "x");
        JsonNode noVersion = call("test", "test", "mergeValidation");
        JsonNode noEntries = call("test", "test", "evalCaseCascade", "versionId", BRANCH);

        assertThat(noTest.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(unknown.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(extra.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(extra.path("error").path("message").asText()).contains("title");
        assertThat(noVersion.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(noEntries.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verify(versions, never()).previewMergeValidation(anyLong());
        verify(versions, never()).previewEvalCaseCascade(anyLong(), any());
    }

    @Test
    void op_test_는_다른_Universe_의_Version_을_컨트롤러가_거절하면_그_말로_거절한다() throws Exception {
        when(versions.previewMergeValidation(BRANCH)).thenThrow(
                new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "Not a Version of this Universe"));

        JsonNode r = call("test", "test", "mergeValidation", "versionId", BRANCH);

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(r.path("error").path("message").asText()).contains("Not a Version of this Universe");
    }

    private void verifyNothingWritten() {
        verify(versions, never()).switchActiveBranch(anyLong(), any());
        verify(versions, never()).openPullRequest(anyLong(), any());
        verify(versions, never()).cancelPullRequest(anyLong());
        verify(versions, never()).closeBranch(anyLong());
        verify(versions, never()).reopenBranch(anyLong());
        verify(versions, never()).mergeBranch(anyLong());
        verify(versions, never()).partialMerge(anyLong(), any());
        verify(versions, never()).mergeFirstImport(anyLong());
        verify(versions, never()).updateBranch(anyLong(), any());
        verify(versions, never()).discardBranchChanges(anyLong(), any());
        verify(versions, never()).rebaseBranch(anyLong(), any());
        verify(versions, never()).revertMain(anyLong());
        verify(versions, never()).deleteVersion(anyLong());
        verify(versions, never()).createVersion(anyLong(), any());
        verify(versions, never()).review(anyLong(), any());
        verify(versions, never()).declinePullRequest(anyLong(), any());
        verify(versions, never()).mergePullRequest(anyLong());
        verify(versions, never()).partialMergePullRequest(anyLong(), any());
    }

    private void openPullRequest() {
        LayerVersion pr = version(BRANCH, "fix-revenue", LayerVersionStatus.PR_OPEN, MAIN, "fix revenue");
        when(pr.getPrTitle()).thenReturn("fix revenue");
    }

    private void reviewStatus(boolean canReview, boolean canMerge, boolean canDecline) {
        SlReviewService.ReviewStatus st = new SlReviewService.ReviewStatus(BRANCH, List.of("proposer"), 1, 0, List.of(),
                List.of(), List.of(), canReview, canMerge, canDecline);
        doReturn(ResponseEntity.ok(SuccessResponse.success(new WithNames<>(st, Map.of()))))
                .when(versions).reviewStatus(BRANCH);
    }

    private LayerVersion version(long id, String name, LayerVersionStatus status, Long source, String message) {
        LayerVersion v = mock(LayerVersion.class);
        when(v.getVersionId()).thenReturn(id);
        when(v.getUniverseId()).thenReturn(UNIVERSE);
        when(v.getBranchName()).thenReturn(name);
        when(v.getStatus()).thenReturn(status);
        when(v.getSourceVersionId()).thenReturn(source);
        when(v.getMessage()).thenReturn(message);
        when(repository.findById(id)).thenReturn(Optional.of(v));
        return v;
    }

    private void conflicts(List<String> conflicting) {
        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.EXPRESSION).name("net_sales")
                        .entryKey("expression:net_sales").build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TOOL_TUNING).name("ExecuteSql")
                        .entryKey(DiffCategory.TOOL_TUNING.getValue() + ":ExecuteSql").build())).build();
        EvalCaseMergeCascadeDto cascade = EvalCaseMergeCascadeDto.builder().affected(List.of(
                EvalCaseMergeCascadeDto.AffectedTest.builder().evalCaseId(9001).displayNo(7).inputQuestion("monthly sales")
                        .reason("references net_sales").build())).build();
        ConflictCheckResult result = ConflictCheckResult.builder()
                .hasConflicts(!conflicting.isEmpty())
                .conflicts(conflicting.stream().map(k -> ConflictCheckResult.ConflictEntry.builder().entryKey(k)
                        .build()).toList())
                .branchDiff(diff)
                .evalCaseCascadePreview(cascade)
                .build();
        doReturn(ResponseEntity.ok(SuccessResponse.success(result))).when(versions).checkConflicts(BRANCH);
        doReturn(ResponseEntity.ok(SuccessResponse.success(cascade))).when(versions)
                .previewEvalCaseCascade(any(), any());
    }

    private JsonNode call(String op, Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        if (op != null) {
            args.put("op", op);
        }
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return JsonMappers.DATE_AS_STRING.readTree(whenSuccess(ToolName.EDIT_VERSIONS.wire(), handler.execute(state, ToolName.EDIT_VERSIONS.wire(), args)));
    }

    private static void authenticate(Set<QuviRole> roles) {
        User user = User.builder().userId("op").build();
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
