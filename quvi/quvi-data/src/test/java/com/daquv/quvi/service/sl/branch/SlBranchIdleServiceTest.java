package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 방치된 branch 는 운영자가 쓴 규칙이 있을 때만, 그 일수보다 오래 안 쓴 것만 닫힌다.
 *          닫는 것은 상태만 바꿔 정의 data 는 남고, 닫힌 branch 는 다시 열 수 있다.
 *
 *          규칙이 없는 범위에서 닫히거나, 방금 쓴 branch 가 닫히거나, 닫으면서 data 가 사라지면 사람이 하던 작업이
 *          말없이 끊긴다 — 되돌릴 길(다시 열기)이 있어도 모르고 지나간 작업은 되돌려 달라는 요청조차 못 한다.
 *
 * Rule: SV-I25, SV-I26
 */
@DisplayName("방치 branch 자동 닫기 — 규칙이 있을 때만, 방치된 것만, 데이터는 남기고")
class SlBranchIdleServiceTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final int IDLE_DAYS = 30;

    @Autowired private SlBranchIdleService idleService;
    @Autowired private SlBranchService branchService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private JdbcTemplate jdbc;
    @PersistenceContext private EntityManager entityManager;

    private Long universeId() {
        return universeIdFor(DB_CONN_ID);
    }

    private LayerVersion branch(String name) {
        if (versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeId(), MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE).isEmpty()) {
            versionService.createVersionForUniverse(universeId(), "initial main");
        }
        return versionService.createBranchForUniverse(universeId(), name, "msg", "tester");
    }

    /** 만든 시각을 {@code days} 일 전으로 되돌린다 — 쓴 시각이 한 번도 찍힌 적 없는 옛 branch 를 흉내 낸다. */
    private void createdDaysAgo(LayerVersion branch, int days) {
        entityManager.flush();
        jdbc.update("UPDATE quvi_layer_version SET created_at = ? WHERE version_id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(days)), branch.getVersionId());
        entityManager.clear();
    }

    private LayerVersionStatus statusOf(LayerVersion branch) {
        entityManager.clear();
        return versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus();
    }

    @Test
    @DisplayName("규칙을 쓰지 않은 범위에서는 아무리 오래된 branch 도 닫지 않는다")
    void noRule_closesNothing() {
        LayerVersion old = branch("tester/old");
        createdDaysAgo(old, 400);

        assertThat(idleService.idleDaysOf(universeId())).isNull();
        idleService.sweepAll();

        assertThat(statusOf(old)).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    @DisplayName("규칙의 일수보다 오래 안 쓴 살아 있는 branch 만 닫고, 최근 것과 main 은 그대로 둔다")
    void rule_closesOnlyIdleBranches() {
        LayerVersion old = branch("tester/old");
        LayerVersion recent = branch("tester/recent");
        createdDaysAgo(old, IDLE_DAYS + 1);
        createdDaysAgo(recent, IDLE_DAYS - 1);
        idleService.save(universeId(), IDLE_DAYS);

        int closed = idleService.sweep(universeId(), IDLE_DAYS, LocalDateTime.now());

        assertThat(closed).isEqualTo(1);
        assertThat(statusOf(old)).isEqualTo(LayerVersionStatus.CLOSED);
        assertThat(statusOf(recent)).isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeId(), MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)).isPresent();
    }

    @Test
    @DisplayName("만든 지 오래됐어도 최근에 쓴 시각이 찍힌 branch 는 닫지 않는다")
    void recentWrite_keepsOldBranchOpen() {
        LayerVersion old = branch("tester/old-but-busy");
        createdDaysAgo(old, 400);
        LocalDateTime now = LocalDateTime.now();
        versionRepository.touchLastModified(old.getVersionId(), now.minusDays(1), now);
        entityManager.clear();

        int closed = idleService.sweep(universeId(), IDLE_DAYS, now);

        assertThat(closed).isZero();
        assertThat(statusOf(old)).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    @DisplayName("후보를 읽은 뒤 누가 썼으면 닫히지 않는다 — 방치 판정은 닫는 순간 DB 가 다시 잰다")
    void writeAfterCandidateRead_isNotClosed() {
        LayerVersion branch = branch("tester/raced");
        createdDaysAgo(branch, 400);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusDays(IDLE_DAYS);
        assertThat(versionRepository.findIdleActiveBranches(universeId(), MAIN_BRANCH_NAME, cutoff))
                .extracting(LayerVersion::getVersionId).contains(branch.getVersionId());

        versionRepository.touchLastModified(branch.getVersionId(), now, now);
        entityManager.clear();

        assertThat(versionRepository.closeIfIdle(branch.getVersionId(), MAIN_BRANCH_NAME, cutoff, now,
                "branch-auto-close", IDLE_DAYS)).isZero();
        assertThat(statusOf(branch)).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    @DisplayName("닫아도 branch 의 정의 data 는 남는다")
    void closing_keepsDefinitionData() {
        LayerVersion branch = branch("tester/with-model");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_a").tableName("t_a").build());
        createdDaysAgo(branch, IDLE_DAYS + 1);

        idleService.sweep(universeId(), IDLE_DAYS, LocalDateTime.now());

        assertThat(statusOf(branch)).isEqualTo(LayerVersionStatus.CLOSED);
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()))
                .extracting(SemanticTable::getTableName).containsExactly("t_a");
    }

    @Test
    @DisplayName("닫힌 branch 를 다시 열면 이어서 쓸 수 있고, 곧바로 다시 닫히지 않는다")
    void reopen_restoresBranch_andIsNotImmediatelyClosedAgain() {
        LayerVersion branch = branch("tester/revived");
        createdDaysAgo(branch, IDLE_DAYS + 1);
        idleService.sweep(universeId(), IDLE_DAYS, LocalDateTime.now());
        assertThat(statusOf(branch)).isEqualTo(LayerVersionStatus.CLOSED);

        LayerVersion reopened = branchService.reopenBranch(branch.getVersionId());

        assertThat(reopened.getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(idleService.sweep(universeId(), IDLE_DAYS, LocalDateTime.now())).isZero();
        assertThat(statusOf(branch)).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    @DisplayName("닫힌 branch 는 누가·왜 닫았는지 남고(규칙이면 그 일수), 다시 열면 그 기록이 지워진다")
    void closedInfo_recordedPerReason_andClearedOnReopen() {
        LayerVersion idle = branch("tester/idle");
        LayerVersion manual = branch("tester/manual");
        createdDaysAgo(idle, IDLE_DAYS + 1);
        idleService.sweep(universeId(), IDLE_DAYS, LocalDateTime.now());
        branchService.closeBranch(manual.getVersionId(), "alice");
        entityManager.flush();
        entityManager.clear();

        LayerVersion autoClosed = versionRepository.findById(idle.getVersionId()).orElseThrow();
        assertThat(autoClosed.getClosedIdleDays()).isEqualTo(IDLE_DAYS);
        assertThat(autoClosed.getClosedBy()).isEqualTo("branch-auto-close");
        assertThat(autoClosed.getClosedAt()).isNotNull();
        LayerVersion byHand = versionRepository.findById(manual.getVersionId()).orElseThrow();
        assertThat(byHand.getClosedIdleDays()).isNull();
        assertThat(byHand.getClosedBy()).isEqualTo("alice");
        assertThat(byHand.getClosedAt()).isNotNull();

        LayerVersion reopened = branchService.reopenBranch(idle.getVersionId());
        assertThat(reopened.getClosedAt()).isNull();
        assertThat(reopened.getClosedBy()).isNull();
        assertThat(reopened.getClosedIdleDays()).isNull();
    }

    @Test
    @DisplayName("저장 전 영향 미리보기는 같은 일수로 훑을 때 닫힐 branch 와 같고, 아무것도 닫지 않는다")
    void preview_matchesSweep_withoutClosing() {
        LayerVersion older = branch("tester/older");
        LayerVersion old = branch("tester/old");
        LayerVersion recent = branch("tester/recent");
        createdDaysAgo(older, IDLE_DAYS + 10);
        createdDaysAgo(old, IDLE_DAYS + 1);
        createdDaysAgo(recent, IDLE_DAYS - 1);

        assertThat(idleService.preview(universeId(), IDLE_DAYS))
                .extracting(LayerVersion::getVersionId)
                .containsExactly(older.getVersionId(), old.getVersionId());
        assertThat(statusOf(older)).isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(statusOf(old)).isEqualTo(LayerVersionStatus.ACTIVE);

        assertThat(idleService.sweep(universeId(), IDLE_DAYS, LocalDateTime.now())).isEqualTo(2);
        assertThatThrownBy(() -> idleService.preview(universeId(), 0)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("같은 이름의 살아 있는 branch 가 있으면 닫힌 branch 를 다시 열 수 없다")
    void reopen_rejectedWhenNameTakenByActiveBranch() {
        LayerVersion first = branch("tester/dup");
        branchService.closeBranch(first.getVersionId(), "tester");
        branch("tester/dup");

        assertThatThrownBy(() -> branchService.reopenBranch(first.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 활성 상태인 Branch 가 존재합니다");
    }

    @Test
    @DisplayName("다시 연 branch 는 그 이름의 다음 번호를 든다 — 그사이 같은 이름으로 살아난 branch 와 같은 번호를 골라 고유성에 걸린다")
    void reopen_takesNextNumberForItsName() {
        LayerVersion older = branch("tester/renum");
        branchService.closeBranch(older.getVersionId(), "tester");
        LayerVersion newer = branch("tester/renum");
        branchService.closeBranch(newer.getVersionId(), "tester");
        int highest = versionRepository.findMaxVersionByUniverseIdAndBranchName(universeId(), "tester/renum");

        LayerVersion reopened = branchService.reopenBranch(older.getVersionId());

        // 닫을 때의 번호로 열리면 같은 창에 든 fork·rename·reopen 의 다음 번호(highest + 1)와 갈려 둘 다 살아남는다.
        assertThat(reopened.getVersion()).isEqualTo(highest + 1);
    }

    @Test
    @DisplayName("같은 이름의 branch 에 PR 이 열려 있어도 닫힌 branch 를 다시 열 수 없다 — PR 취소 뒤 활성 이름이 겹친다")
    void reopen_rejectedWhenNameTakenByPrOpenBranch() {
        LayerVersion closed = branch("tester/dup-pr");
        branchService.closeBranch(closed.getVersionId(), "tester");
        LayerVersion frozen = branch("tester/dup-pr");
        tableRepository.save(SemanticTable.builder()
                .versionId(frozen.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_dup_pr")
                .tableName("t_dup_pr")
                .build());
        versionService.openPullRequest(frozen.getVersionId(), "PR", "desc", List.of("table:t_dup_pr"));

        assertThatThrownBy(() -> branchService.reopenBranch(closed.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 활성 상태인 Branch 가 존재합니다");
        assertThat(statusOf(closed)).isEqualTo(LayerVersionStatus.CLOSED);
    }

    @Test
    @DisplayName("오래 열려 있던 PR 을 취소해 풀린 branch 는 곧바로 방치로 닫히지 않는다")
    void cancelPullRequest_isNotImmediatelyClosed() {
        LayerVersion branch = branch("tester/long-pr");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_long_pr")
                .tableName("t_long_pr")
                .build());
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of("table:t_long_pr"));
        entityManager.flush();
        Timestamp longAgo = Timestamp.valueOf(LocalDateTime.now().minusDays(IDLE_DAYS + 1));
        jdbc.update("UPDATE quvi_layer_version SET created_at = ?, last_modified_at = ? WHERE version_id = ?",
                longAgo, longAgo, branch.getVersionId());
        entityManager.clear();
        LocalDateTime now = LocalDateTime.now();

        versionService.cancelPullRequest(branch.getVersionId());
        entityManager.flush();
        entityManager.clear();

        assertThat(versionRepository.findIdleActiveBranches(universeId(), MAIN_BRANCH_NAME, now.minusDays(IDLE_DAYS)))
                .extracting(LayerVersion::getVersionId).doesNotContain(branch.getVersionId());
    }

    @Test
    @DisplayName("rebase 한 branch 는 그 rebase 로부터 방치를 잰다 — 옛 편집 시각으로 곧바로 닫히지 않는다")
    void rebase_movesLastWrittenTime() {
        LayerVersion branch = branch("tester/rebased");
        LayerVersion advancing = versionService.createBranchForUniverse(universeId(), "tester/advance", "msg", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(advancing.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_advance")
                .tableName("t_advance")
                .build());
        mergeService.merge("tester", advancing.getVersionId());
        entityManager.flush();
        Timestamp longAgo = Timestamp.valueOf(LocalDateTime.now().minusDays(IDLE_DAYS + 1));
        jdbc.update("UPDATE quvi_layer_version SET created_at = ?, last_modified_at = ? WHERE version_id = ?",
                longAgo, longAgo, branch.getVersionId());
        entityManager.clear();
        LocalDateTime now = LocalDateTime.now();

        assertThat(versionService.rebaseBranch("tester", branch.getVersionId(), null).getStatus())
                .isEqualTo(RebaseResult.Status.APPLIED);
        entityManager.flush();
        entityManager.clear();

        assertThat(versionRepository.findIdleActiveBranches(universeId(), MAIN_BRANCH_NAME, now.minusDays(IDLE_DAYS)))
                .extracting(LayerVersion::getVersionId).doesNotContain(branch.getVersionId());
    }

    @Test
    @DisplayName("닫히지 않은 branch 와 main 은 다시 열 수 없다")
    void reopen_rejectedForNonClosed() {
        LayerVersion active = branch("tester/still-open");
        Long mainId = versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeId(), MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE).orElseThrow().getVersionId();

        assertThatThrownBy(() -> branchService.reopenBranch(active.getVersionId()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> branchService.reopenBranch(mainId))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("규칙은 1일 이상만 쓸 수 있고, 비우면 내려간다")
    void ruleValidation_andRemoval() {
        assertThatThrownBy(() -> idleService.save(universeId(), 0)).isInstanceOf(BusinessException.class);

        idleService.save(universeId(), 14);
        assertThat(idleService.idleDaysOf(universeId())).isEqualTo(14);

        idleService.save(universeId(), null);
        assertThat(idleService.idleDaysOf(universeId())).isNull();
    }

    @Test
    @DisplayName("마지막 정리 시각은 규칙과 같은 설정 행에 남고, 규칙을 내리면 함께 비워진다")
    void lastSweptAt_livesWithTheRuleAndGoesWithIt() {
        idleService.save(universeId(), IDLE_DAYS);
        assertThat(idleService.lastSweptAtOf(universeId())).isNull();

        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 3, 0);
        idleService.sweepAll(now);
        entityManager.flush();
        entityManager.clear();
        assertThat(idleService.lastSweptAtOf(universeId())).isEqualTo(now);
        assertThat(idleService.idleDaysOf(universeId())).isEqualTo(IDLE_DAYS);

        idleService.save(universeId(), null);
        entityManager.flush();
        entityManager.clear();
        assertThat(idleService.lastSweptAtOf(universeId())).isNull();
    }

    @Test
    @DisplayName("다음 정리까지 남은 분은 서버 시각으로 재고, 한 번도 안 훑었거나 이미 지났으면 싣지 않는다")
    void minutesUntilNextSweep() {
        LocalDateTime lastSweptAt = LocalDateTime.of(2026, 1, 1, 0, 0);
        LocalDateTime nextSweep = lastSweptAt.plus(Duration.ofMillis(idleService.intervalMs()));

        assertThat(idleService.minutesUntilNextSweep(null, nextSweep)).isNull();
        assertThat(idleService.minutesUntilNextSweep(lastSweptAt, nextSweep.minusSeconds(90))).isEqualTo(1L);
        assertThat(idleService.minutesUntilNextSweep(lastSweptAt, nextSweep)).isZero();
        assertThat(idleService.minutesUntilNextSweep(lastSweptAt, nextSweep.plusMinutes(1))).isNull();
    }
}
