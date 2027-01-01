package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-10-14 버그배시: 오너가 있는 두 Model 사이의 Join 하나만 바꾼 PR 이 Model Owner 승인 없이
 * merge 됐다. Join 항목의 이름은 expr 인데 그것을 {@code "A -> B"} 로 쪼개 테이블 이름으로 읽어, 어느 오너에도 맞지 않았다.
 *
 * Rule: SV-I22
 */
class SlJoinPrOwnerRequirementTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String PROPOSER = "tester";

    @Autowired private SlVersionService versionService;
    @Autowired private SlReviewService reviewService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private SlTableOwnerRepository ownerRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aPrThatOnlyChangesAJoinBetweenTwoOwnedTablesWaitsForTheirOwners() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "t_jo_left");
        model(main.getVersionId(), "t_jo_right");
        owner("t_jo_left", "owner_left");
        owner("t_jo_right", "owner_right");

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "feat-join", "msg", PROPOSER);
        joinRepository.save(SemanticJoin.builder().name("join_" + System.nanoTime())
                .versionId(branch.getVersionId())
                .expr("INNER JOIN t_jo_right ON t_jo_right.id = t_jo_left.id")
                .build());

        SlDiffResult diff = versionService.diffVersions(main.getVersionId(), branch.getVersionId());
        List<String> keys = diff.getEntries().stream().map(SlDiffResult.DiffEntry::getEntryKey).toList();
        assertThat(diff.getEntries()).extracting(SlDiffResult.DiffEntry::getCategory).containsOnly(DiffCategory.JOIN);
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", keys);

        actAs("approver1", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);

        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.ownerRequirements()).extracting(SlReviewService.OwnerRequirement::tableName)
                .containsExactlyInAnyOrder("t_jo_left", "t_jo_right");
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Semantic Table Owner");
    }

    /** 닿는 Model 을 가리지 못한 Join 은 오너 요건을 건너뛰지 않고 merge 를 막는다. */
    @Test
    void aJoinWhoseTablesCannotBeToldApartBlocksTheMerge() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "t_jo_owned");
        owner("t_jo_owned", "owner_owned");

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "feat-join-x", "msg", PROPOSER);
        joinRepository.save(SemanticJoin.builder().name("join_nowhere")
                .versionId(branch.getVersionId())
                .expr("INNER JOIN t_jo_nowhere ON t_jo_nowhere.id = t_jo_elsewhere.id")
                .build());

        actAs("approver1", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).blockers())
                .anyMatch(b -> b.contains("join_nowhere"));
    }

    /** 지운 Model 만 고른 PR 도 merge 가 함께 지우는 Join 의 반대편 Model 오너를 기다린다. */
    @Test
    void aPrSelectingOnlyADeletedTableWaitsForTheOwnerOfTheOtherSideOfItsJoin() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "t_dp_gone");
        model(main.getVersionId(), "t_dp_kept");
        owner("t_dp_kept", "owner_kept");
        joinRepository.save(SemanticJoin.builder().name("t_dp_gone -> t_dp_kept")
                .versionId(main.getVersionId())
                .expr("INNER JOIN t_dp_kept ON t_dp_kept.id = t_dp_gone.id")
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "feat-delete-model", "msg", PROPOSER);
        tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()).stream()
                .filter(m -> "t_dp_gone".equals(m.getTableName())).forEach(tableRepository::delete);
        joinRepository.findByVersionIdAndName(branch.getVersionId(), "t_dp_gone -> t_dp_kept")
                .ifPresent(joinRepository::delete);

        SlDiffResult diff = versionService.diffVersions(main.getVersionId(), branch.getVersionId());
        List<String> tableKeys = diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.TABLE).map(SlDiffResult.DiffEntry::getEntryKey).toList();
        assertThat(diff.getEntries()).extracting(SlDiffResult.DiffEntry::getCategory)
                .contains(DiffCategory.TABLE, DiffCategory.JOIN);
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", tableKeys);

        actAs("approver1", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);
        assertThat(reviewService.status(branch.getVersionId()).ownerRequirements())
                .extracting(SlReviewService.OwnerRequirement::tableName).contains("t_dp_kept");
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Semantic Table Owner");
    }

    private void model(Long versionId, String tableName) {
        tableRepository.save(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(tableName)
                .tableName(tableName)
                .build());
    }

    private void owner(String tableName, String userId) {
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName(tableName)
                .userId(userId)
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());
    }

    private void actAs(String userId, QuviRole... roles) {
        User user = userRepository.findLive(userId).orElseGet(() -> userRepository.save(
                User.builder().userId(userId).userPwd("").userNm(userId).build()));
        userRoleRepository.deleteAllInBatch(userRoleRepository.findByUserId(userId));
        for (QuviRole role : roles) {
            userRoleRepository.save(UserRole.builder().userId(userId).role(role)
                    .source(UserRoleSource.DIRECT).grantedBy("test").build());
        }
        userRoleRepository.flush();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.copyOf(List.of(roles)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
