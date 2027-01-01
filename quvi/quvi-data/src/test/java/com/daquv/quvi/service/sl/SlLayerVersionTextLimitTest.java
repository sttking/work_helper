package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlPullRequestService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — {@code quvi_layer_version} 의 사용자 입력 텍스트(Branch 이름·변경 내용, PR
 *          제목·설명)는 어느 진입점으로 들어와도 컬럼 폭을 넘겨 저장되지 않는다. 넘기면 DB 가 거절해
 *          Branch 생성·수정이나 PR open 이 통째로 500 이 되고, 사용자에게는 원인 없는 일반 오류만
 *          보인다.
 *
 *          경계값 케이스가 핵심이다: 상한 단위가 <b>문자 수가 아니라 바이트</b>라는 것이 이 property
 *          의 전부다. 문자 수로 재는 구현으로 바뀌어도 ASCII 만 쓰는 테스트는 전부 통과하고 Oracle
 *          배포만 조용히 터진다 — 그래서 케이스를 전부 한글로 쓴다.
 */
@DisplayName("SL version 텍스트 저장 폭 — 바이트 기준 상한")
class SlLayerVersionTextLimitTest extends BaseSlIntegrationTest {

    @Autowired private SlBranchService branchService;
    @Autowired private SlPullRequestService pullRequestService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;

    private static final Integer DB_CONN_ID = 1;

    private LayerVersion branchWithTable(String branchName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), branchName, "msg", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_a")
                .tableName("t_a")
                .build());
        return branch;
    }

    @Test
    @DisplayName("Branch 이름 200바이트 초과 → 생성·수정 모두 거부")
    void branchName_overBudget_rejectedOnBothPaths() {
        // Given: 한글 67자 = 201 바이트
        String tooLong = "가".repeat(67);
        LayerVersion existing = branchWithTable("tester/name-len");

        // When / Then
        assertThatThrownBy(() -> branchService.updateBranch(existing.getVersionId(), tooLong, "msg"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Branch 이름이 너무 깁니다");
        assertThatThrownBy(() -> versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), tooLong, "msg", "tester"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Branch 이름이 너무 깁니다");
    }

    @Test
    @DisplayName("변경 내용 1000바이트 초과 → 생성·수정 모두 거부 (잘라 저장하지 않는다)")
    void branchMessage_overBudget_rejectedOnBothPaths() {
        // Given: 한글 334자 = 1002 바이트
        String tooLong = "가".repeat(334);
        LayerVersion existing = branchWithTable("tester/msg-len");

        // When / Then: 조용히 자르면 무엇이 사라졌는지 알 방법이 없으므로 거부한다
        assertThatThrownBy(() ->
                branchService.updateBranch(existing.getVersionId(), "tester/msg-len", tooLong))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("변경 내용이 너무 깁니다");
        assertThatThrownBy(() ->
                versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "tester/msg-len2", tooLong, "tester"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("변경 내용이 너무 깁니다");
    }

    @Test
    @DisplayName("PR 제목 500바이트 초과 → 거부")
    void prTitle_overBudget_rejected() {
        // Given: 한글 167자 = 501 바이트
        LayerVersion branch = branchWithTable("tester/pr-title");

        // When / Then
        assertThatThrownBy(() -> pullRequestService.openPullRequest(
                branch.getVersionId(), "가".repeat(167), "desc", List.of("table:t_a")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("PR 제목이 너무 깁니다");
    }

    @Test
    @DisplayName("PR 설명 2000바이트 초과 → 거부")
    void prDescription_overBudget_rejected() {
        // Given: 한글 667자 = 2001 바이트
        LayerVersion branch = branchWithTable("tester/pr-desc");

        // When / Then
        assertThatThrownBy(() -> pullRequestService.openPullRequest(
                branch.getVersionId(), "title", "가".repeat(667), List.of("table:t_a")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("PR 설명이 너무 깁니다");
    }

    @Test
    @DisplayName("예산 안이면 통과 — 이름 66자·변경 내용 333자 (문자 수가 아니라 바이트가 기준)")
    void branchText_atBudget_allowed() {
        // Given: 198 바이트 이름 + 999 바이트 변경 내용
        LayerVersion existing = branchWithTable("tester/budget");

        // When
        LayerVersion updated = branchService.updateBranch(
                existing.getVersionId(), "가".repeat(66), "나".repeat(333));

        // Then
        assertThat(updated.getBranchName()).hasSize(66);
        assertThat(updated.getMessage()).hasSize(333);
    }

    @Test
    @DisplayName("예산 안이면 통과 — PR 제목 166자·설명 666자")
    void prText_atBudget_allowed() {
        // Given: 498 바이트 제목 + 1998 바이트 설명
        LayerVersion branch = branchWithTable("tester/pr-budget");

        // When / Then
        assertThatCode(() -> pullRequestService.openPullRequest(
                branch.getVersionId(), "가".repeat(166), "나".repeat(666), List.of("table:t_a")))
                .doesNotThrowAnyException();
    }
}
