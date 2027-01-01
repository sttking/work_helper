package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.branchcontext.BranchNameGenerator;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — branch 이름·설명은 편집할 수 있다(이름은 identity 가 아니라 라벨이라
 *          바꿀 수 있고, 생성 때와 같은 이름 규칙을 다시 통과한다). PR freeze 는 이름 편집에도
 *          걸린다.
 *
 *          이름 규칙을 create 와 rename 이 각자 들고 있으면 한쪽만 느슨해져 활성 branch 이름이 겹치는
 *          상태가 만들어진다 — {@code findByUniverseIdAndBranchNameAndStatus} 가 단일 결과를
 *          가정하므로 그 상태는 조회 시점에 터진다.
 *          (저장 폭 상한은 별도 property 테스트 — {@link SlLayerVersionTextLimitTest})
 *
 * Rule: SV-C3, SV-I10
 */
@DisplayName("SL branch rename — 생성 후 이름·설명 편집")
class SlBranchRenameTest extends BaseSlIntegrationTest {

    @Autowired private SlBranchService branchService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private BranchNameGenerator branchNameGenerator;

    private static final Integer DB_CONN_ID = 1;

    /** main + branch 를 만들고 branch 에 model 하나를 심는다 — rename 이 데이터를 건드리지 않음을 볼 용도. */
    private LayerVersion branchWithOneTable(String branchName, String tableName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), branchName, "before", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(tableName)
                .tableName(tableName)
                .build());
        return branch;
    }

    @Test
    @DisplayName("이름·설명을 바꿔도 versionId 와 branch 데이터는 그대로다")
    void rename_keepsVersionIdAndData() {
        // Given
        LayerVersion branch = branchWithOneTable("tester/old-name", "t_a");
        Long versionId = branch.getVersionId();

        // When
        LayerVersion renamed = branchService.updateBranch(versionId, "tester/new-name", "배송비 컬럼 추가");

        // Then: 새 version 이 생기지 않고, 같은 versionId 아래 데이터가 유지된다
        assertThat(renamed.getVersionId()).isEqualTo(versionId);
        assertThat(renamed.getBranchName()).isEqualTo("tester/new-name");
        assertThat(renamed.getMessage()).isEqualTo("배송비 컬럼 추가");
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(versionId))
                .extracting(SemanticTable::getTableName)
                .containsExactly("t_a");
    }

    @Test
    @DisplayName("사람 없는 run 이 열린 Branch 와 같은 이름을 지으면 번호를 붙인 첫 빈 이름을 받는다")
    void unusedName_numbersPastOpenBranches() {
        // Given
        branchWithOneTable("fix-revenue", "t_a");
        Long universeId = universeIdFor(DB_CONN_ID);

        // When / Then: 겹치지 않으면 그대로, 겹치면 -2, 그것도 열려 있으면 -3
        assertThat(branchService.unusedBranchName(universeId, "add-join")).isEqualTo("add-join");
        assertThat(branchService.unusedBranchName(universeId, "fix-revenue")).isEqualTo("fix-revenue-2");
        versionService.createBranchForUniverse(universeId, "fix-revenue-2", "again", "tester");
        assertThat(branchService.unusedBranchName(universeId, "fix-revenue")).isEqualTo("fix-revenue-3");
    }

    @Test
    @DisplayName("이름을 그대로 두고 설명만 바꾸는 것은 자기 자신과의 충돌이 아니다")
    void rename_sameNameMessageOnly_allowed() {
        // Given
        LayerVersion branch = branchWithOneTable("tester/keep", "t_a");

        // When / Then: 중복 검사가 자기 자신을 잡으면 설명 편집이 영영 막힌다
        LayerVersion updated = branchService.updateBranch(
                branch.getVersionId(), "tester/keep", "join 조건 수정");
        assertThat(updated.getBranchName()).isEqualTo("tester/keep");
        assertThat(updated.getMessage()).isEqualTo("join 조건 수정");
    }

    @Test
    @DisplayName("다른 활성 branch 와 같은 이름으로는 못 바꾼다")
    void rename_toExistingActiveBranchName_rejected() {
        // Given: 활성 branch 두 개
        LayerVersion first = branchWithOneTable("tester/first", "t_a");
        versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "tester/second", "msg", "tester");

        // When / Then
        assertThatThrownBy(() ->
                branchService.updateBranch(first.getVersionId(), "tester/second", "msg"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 활성 상태인 Branch 가 존재합니다");
    }

    @Test
    @DisplayName("'main' 또는 빈 이름으로는 못 바꾼다")
    void rename_toReservedOrBlankName_rejected() {
        // Given
        LayerVersion branch = branchWithOneTable("tester/named", "t_a");

        // When / Then
        assertThatThrownBy(() -> branchService.updateBranch(branch.getVersionId(), "main", "msg"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> branchService.updateBranch(branch.getVersionId(), "   ", "msg"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("대소문자만 다른 'main' 도 막는다 — 생성·수정 모두")
    void reservedName_isCaseInsensitive() {
        // Given: agent 의 branch 판정이 equalsIgnoreCase 라 "MAIN" 은 main 으로 취급된다.
        // 통과시키면 그 branch 를 쥔 session 이 매 턴 새로 fork 를 뜬다.
        LayerVersion branch = branchWithOneTable("tester/case", "t_a");

        // When / Then
        assertThatThrownBy(() -> branchService.updateBranch(branch.getVersionId(), "MAIN", "msg"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "Main", "msg", "tester"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("대소문자만 다른 이름은 같은 이름이다 — 생성·수정 모두 거절하고, 사람 없는 run 은 번호를 붙인다")
    void caseOnlyDifferentName_isTaken() {
        // incident: 2026-12-31 doc-x 가 있는데 DOC-x 가 함께 만들어져 이름으로 부르는 자리가 둘을 가르지 못했다 (#11833)
        // Given
        branchWithOneTable("tester/doc-x", "t_a");
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion other = versionService.createBranchForUniverse(universeId, "tester/other", "msg", "tester");

        // When / Then: 문장은 이미 있는 쪽의 이름을 든다
        assertThatThrownBy(() -> versionService.createBranchForUniverse(universeId, "Tester/DOC-x", "msg", "tester"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("이미 활성 상태인 Branch 가 존재합니다: tester/doc-x");
        assertThatThrownBy(() -> branchService.updateBranch(other.getVersionId(), "Tester/DOC-x", "msg"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("이미 활성 상태인 Branch 가 존재합니다: tester/doc-x");
        assertThat(branchService.unusedBranchName(universeId, "Tester/DOC-x")).isEqualTo("Tester/DOC-x-2");
    }

    @Test
    @DisplayName("자기 이름의 대소문자만 바꾸는 것은 자기 자신과의 충돌이 아니다")
    void rename_ownNameToOtherCase_allowed() {
        LayerVersion branch = branchWithOneTable("tester/lowered", "t_a");

        assertThat(branchService.updateBranch(branch.getVersionId(), "tester/Lowered", "msg").getBranchName())
                .isEqualTo("tester/Lowered");
    }

    @Test
    @DisplayName("이미 대소문자만 다른 이름이 함께 살아 있어도 이름을 그대로 둔 수정과 다시 열기는 된다")
    void branchesAlreadyDifferingOnlyByCase_canStillBeEditedAndReopened() {
        // Given: 이 규칙이 생기기 전에 만들어진 한 쌍 — 서비스는 이제 만들어 주지 않으므로 행을 직접 바꾼다
        LayerVersion first = branchWithOneTable("tester/twin", "t_a");
        LayerVersion second = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/second", "msg", "tester");
        versionRepository.editBranchInfoIfActive(second.getVersionId(), "Tester/Twin", 1, "msg");

        // When / Then
        assertThat(branchService.updateBranch(first.getVersionId(), "tester/twin", "설명만 고침").getMessage())
                .isEqualTo("설명만 고침");
        branchService.closeBranch(first.getVersionId(), "tester");
        assertThat(branchService.reopenBranch(first.getVersionId()).getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    @DisplayName("id 가 대소문자만 다른 두 사람의 자동 Branch 이름은 겹치지 않는다")
    void generatedNames_ofPeopleDifferingOnlyByCase_doNotCollide() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createBranchForUniverse(universeId,
                branchNameGenerator.nextName(BranchNameGenerator.PREFIX_MCP, "User1", universeId), "msg", "User1");

        String second = branchNameGenerator.nextName(BranchNameGenerator.PREFIX_MCP, "user1", universeId);

        assertThatCode(() -> versionService.createBranchForUniverse(universeId, second, "msg", "user1"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("앞뒤 공백은 제거하고 저장한다 — 공백만 다른 이름은 같은 이름이다")
    void branchName_isTrimmedOnBothPaths() {
        // Given: 검사·중복 판정·저장 중 한 곳이라도 원문을 쓰면 " x" 와 "x" 가 동시에 활성이 된다
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion created = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "  tester/spaced  ", "msg", "tester");

        // Then: 저장된 이름 자체가 trim 된 값이다
        assertThat(created.getBranchName()).isEqualTo("tester/spaced");

        // When / Then: 다른 branch 가 공백만 덧붙여 같은 이름을 차지하지 못한다
        LayerVersion other = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "tester/other", "msg", "tester");
        assertThatThrownBy(() ->
                branchService.updateBranch(other.getVersionId(), " tester/spaced ", "msg"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 활성 상태인 Branch 가 존재합니다");
    }

    @Test
    @DisplayName("main commit 자체는 rename 대상이 아니다")
    void rename_mainCommit_rejected() {
        // Given
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");

        // When / Then
        assertThatThrownBy(() ->
                branchService.updateBranch(main.getVersionId(), "tester/whatever", "msg"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("PR이 열린 branch는 이름도 못 바꾼다 — 취소해야 편집이 재개된다")
    void rename_onPrOpenBranch_rejected() {
        // Given
        LayerVersion branch = branchWithOneTable("tester/frozen", "t_a");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of("table:t_a"));

        // When / Then
        assertThatThrownBy(() ->
                branchService.updateBranch(branch.getVersionId(), "tester/renamed", "msg"))
                .isInstanceOf(BusinessException.class);

        versionService.cancelPullRequest(branch.getVersionId());
        assertThatCode(() ->
                branchService.updateBranch(branch.getVersionId(), "tester/renamed", "msg"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("닫힌 branch 가 쓰던 이름으로도 바꿀 수 있다 — 번호가 새 이름의 다음 번호로 옮겨진다")
    void rename_toNameOfClosedBranch_takesNextVersion() {
        // incident: 2026-11-23 닫힌 branch 와 같은 이름·같은 번호가 되어 유일 제약이 깨지고 새로고침 안내 409 만 나왔다 (#7279)
        // Given: "tester/reused" 1번이 닫혀 있고, 다른 활성 branch 가 1번이다
        LayerVersion closed = branchWithOneTable("tester/reused", "t_a");
        branchService.closeBranch(closed.getVersionId(), "tester");
        LayerVersion other = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/other", "msg", "tester");
        assertThat(other.getVersion()).isEqualTo(1);

        // When
        LayerVersion renamed = branchService.updateBranch(other.getVersionId(), "tester/reused", "msg");

        // Then
        assertThat(renamed.getBranchName()).isEqualTo("tester/reused");
        assertThat(renamed.getVersion()).isEqualTo(2);
        assertThat(renamed.getVersionId()).isEqualTo(other.getVersionId());
    }
}
