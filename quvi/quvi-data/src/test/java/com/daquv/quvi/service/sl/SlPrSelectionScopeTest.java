package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import com.daquv.quvi.fixture.SlReviewFixtures;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 선택 집합의 모든 항목은 merge 시점의 branch 변경분에서 발견되어야 하고,
 *          하나라도 발견되지 않으면 merge 는 거부된다. 반영 범위는 고정된 선택 집합의
 *          부분집합이며 없던 항목을 더할 수 없다.
 *
 *          incident: 매칭 실패한 선택이 필터에서 조용히 탈락해, 고른 것 중 일부가 빠진 채 merge 가
 *          성공으로 보고됐다. 승인자 재선택 경로도 임의 키를 받아 제안되지 않은 변경이 승인자 손을
 *          거쳐 운영에 들어갈 수 있었다. 둘 다 <b>조용한</b> 실패라 거부로 바꿨다.
 *
 *          incident (2026-10-19): 같은 main 에서 갈라진 branch 둘 중 하나가 먼저 merge 된 뒤 나머지를
 *          전부 골라 바로 merge 하면 "선택한 항목이 Branch 변경분에 없습니다" 로 거부됐다 — 같은 선택을 PR 로
 *          열어 merge 하면 들어갔다. 바로 merge 가 선택을 현재 main 과의 차이로 만들어 먼저 들어온 항목이 섞였다.
 *
 * Rule: SV-C15, SV-I11
 */
@DisplayName("SL PR 선택 범위 — 미발견 거부 / 승인은 부분집합만")
class SlPrSelectionScopeTest extends BaseSlIntegrationTest {

    @AfterEach
    void leaveTheApprover() {
        SecurityContextHolder.clearContext();
    }

    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @Autowired private SlReviewService reviewService;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;

    private static final Integer DB_CONN_ID = 1;

    /** branch 에 model 2개(t_a, t_b)를 추가해 diff 항목 2건을 만든다. */
    private LayerVersion branchWithTwoAddedTables(String branchName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), branchName, "msg", "tester");
        for (String t : List.of("t_a", "t_b")) {
            tableRepository.save(SemanticTable.builder()
                    .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name(t).tableName(t).build());
        }
        return branch;
    }

    @Test
    @DisplayName("branch 변경분에 없는 항목을 선택하면 merge가 거부된다 (조용한 누락 금지)")
    void partialMerge_selectionMissingFromDiff_rejected() {
        // Given: 실재하지 않는 항목을 섞어 고른다 (freeze 가 뚫렸을 때의 상태를 모사)
        LayerVersion branch = branchWithTwoAddedTables("feat-missing");

        // When / Then
        assertThatThrownBy(() -> mergeService.partialMerge("tester", branch.getVersionId(),
                PrSelectionMatcher.ofPlainKeys(
                        List.of(tableKey(DB_CONN_ID, "t_a"), tableKey(DB_CONN_ID, "t_ghost")))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(tableKey(DB_CONN_ID, "t_ghost"));
    }

    @Test
    @DisplayName("승인자가 PR에 제안되지 않은 항목을 넣으면 merge가 거부된다")
    void mergePullRequest_keyOutsideProposal_rejected() {
        // Given: t_a 만 제안된 PR
        LayerVersion branch = branchWithTwoAddedTables("feat-outside");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));

        // When / Then: 승인자가 제안 밖의 t_b 를 끼워 넣으려 하면 거부
        assertThatThrownBy(() -> versionService.mergePullRequest("tester", branch.getVersionId(),
                List.of(tableKey(DB_CONN_ID, "t_a"), tableKey(DB_CONN_ID, "t_b"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(tableKey(DB_CONN_ID, "t_b"));
    }

    @Test
    @DisplayName("승인자가 좁혀도 고정된 선택 중 diff 에서 사라진 항목이 있으면 merge가 거부된다")
    void mergePullRequest_fixedItemGoneFromDiff_rejectedEvenWhenNarrowedPast() {
        // Given: t_a, t_b 가 제안된 PR 인데 t_b 가 branch 변경분에서 사라졌다 (freeze 가 뚫린 상태를 모사)
        LayerVersion branch = branchWithTwoAddedTables("feat-gone");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc",
                List.of(tableKey(DB_CONN_ID, "t_a"), tableKey(DB_CONN_ID, "t_b")));
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeIdFor(DB_CONN_ID), branch.getVersionId());
        tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()).stream()
                .filter(t -> "t_b".equals(t.getTableName()))
                .forEach(tableRepository::delete);
        tableRepository.flush();

        // When / Then: 승인자가 t_a 만 골라도 t_b 의 미발견이 드러나 거부
        assertThatThrownBy(() -> versionService.mergePullRequest("tester", branch.getVersionId(),
                List.of(tableKey(DB_CONN_ID, "t_a"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(tableKey(DB_CONN_ID, "t_b"));
    }

    @Test
    @DisplayName("승인자가 제안의 부분집합으로 좁히는 것은 허용된다")
    void mergePullRequest_narrowingToSubset_allowed() {
        // Given: t_a, t_b 둘 다 제안된 PR
        LayerVersion branch = branchWithTwoAddedTables("feat-narrow");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc",
                List.of(tableKey(DB_CONN_ID, "t_a"), tableKey(DB_CONN_ID, "t_b")));

        // When: 승인자가 t_a 만 반영
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeIdFor(DB_CONN_ID), branch.getVersionId());
        LayerVersion newMain = versionService.mergePullRequest("tester", branch.getVersionId(),
                List.of(tableKey(DB_CONN_ID, "t_a")));

        // Then: 좁힌 대로만 반영된다
        List<String> tables = tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId())
                .stream().map(SemanticTable::getTableName).toList();
        assertThat(tables).contains("t_a");
        assertThat(tables).doesNotContain("t_b");
    }

    @Test
    @DisplayName("제안 전량을 그대로 merge하면 전부 반영된다")
    void mergePullRequest_storedSelection_appliedInFull() {
        // Given
        LayerVersion branch = branchWithTwoAddedTables("feat-full");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc",
                List.of(tableKey(DB_CONN_ID, "t_a"), tableKey(DB_CONN_ID, "t_b")));

        // When: 저장된 선택 그대로 (승인자 재선택 없음)
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeIdFor(DB_CONN_ID), branch.getVersionId());
        LayerVersion newMain = versionService.mergePullRequest("tester", branch.getVersionId());

        // Then
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getTableName)
                .contains("t_a", "t_b");
    }

    @Test
    @DisplayName("고정된 선택이 빈 PR 을 통째로 merge하면 branch 전체를 들이지 않고 거부된다")
    void mergePullRequest_emptyStoredSelection_rejected() {
        // Given: 열린 PR 의 선택 집합이 비었다 (열 때 최소 1개를 요구하니 깨진 기록을 모사)
        LayerVersion branch = branchWithTwoAddedTables("feat-empty");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeIdFor(DB_CONN_ID), branch.getVersionId());
        prSelectedEntryRepository.deleteByVersionId(branch.getVersionId());
        prSelectedEntryRepository.flush();

        // When / Then
        assertThatThrownBy(() -> versionService.mergePullRequest("tester", branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("선택 항목이 없어");
    }

    @Test
    @DisplayName("같은 main 에서 갈라진 branch 가 먼저 merge 돼도 나머지 branch 를 전부 골라 바로 merge 할 수 있다")
    void mergeDirectly_afterSiblingBranchMerged_mergesEverything() {
        // Given: 같은 main 에서 두 branch 가 각자 model 을 더하고, 앞 branch 가 먼저 들어간다
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion first = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-first", "msg", "tester");
        LayerVersion second = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-second", "msg", "tester");
        addTable(first, "t_first");
        addTable(second, "t_second");
        actAsMaintainer("tester");
        versionService.mergeDirectly("tester", first.getVersionId(), null);

        // When: 나머지 branch 를 전부 골라 바로 merge
        LayerVersion newMain = versionService.mergeDirectly("tester", second.getVersionId(), null);

        // Then: 먼저 들어간 것도 지워지지 않고 둘 다 main 에 있다
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getTableName)
                .contains("t_first", "t_second");
    }

    private void addTable(LayerVersion branch, String table) {
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name(table).tableName(table).build());
    }

    private void actAsMaintainer(String userId) {
        User user = userRepository.findLive(userId).orElseGet(() -> userRepository.save(
                User.builder().userId(userId).userPwd("").userNm(userId).build()));
        userRoleRepository.deleteAllInBatch(userRoleRepository.findByUserId(userId));
        userRoleRepository.save(UserRole.builder().userId(userId).role(QuviRole.SL_MAINTAINER)
                .source(UserRoleSource.DIRECT).grantedBy("test").build());
        userRoleRepository.flush();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(QuviRole.SL_MAINTAINER));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
