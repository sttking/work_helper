package com.daquv.quvi.service.sl;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Universe 당 ACTIVE 인 main 은 정확히 하나다. main 을 advance 시키는
 * 경로(merge·partial merge·revert)가 동시에 돌아도 그 수가 둘이 되지 않는다.
 *
 * <p>직렬화는 "옛 main 을 ACTIVE 에서 내리는" 조건부 UPDATE 가 한 쪽만 통과시키는 것으로 성립한다.
 * 두 요청이 같은 main 을 읽고 각자 새 main 을 만들면 ACTIVE 행이 둘이 되고, 그 순간
 * {@code findByUniverseIdAndBranchNameAndStatus} 의 단건 계약이 깨져 그 Universe 의 SL 조회가
 * 통째로 실패한다. 진 쪽이 0 행을 받는다는 게 서비스가 중단을 판정하는 유일한 신호라, 그 신호를
 * 여기서 잠근다.
 *
 * <p>상대가 아직 커밋 전이면 같은 번호를 골라 고유성이 잡는다 — 그때 진 쪽도 같은 까닭을 듣는다
 * (incident 2026-12-31, #12073: 500 "알 수 없는 에러" 를 받았다).
 *
 * Rule: SV-I19
 */
@DisplayName("main 은퇴 조건부 UPDATE — 동시 advance 에서 한 쪽만 통과")
class SlMainRetirementConcurrencyTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 990501;

    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private EntityManager em;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private PlatformTransactionManager transactionManager;

    private LayerVersion givenActiveMain(int version) {
        LayerVersion main = versionRepository.saveAndFlush(LayerVersion.builder()
                
                .universeId(universeIdFor(DB_CONN_ID))
                .version(version)
                .branchName(MAIN_BRANCH_NAME)
                .message("main v" + version)
                .status(LayerVersionStatus.ACTIVE)
                .createdBy("tester")
                .build());
        em.flush();
        em.clear();
        return main;
    }

    /**
     * 다른 요청이 다음 번호를 먼저 쥔 상태를 트랜잭션 하나로 만든다 — 번호는 "최댓값 + 1" 이라, int 최댓값과 그 다음 값(int
     * 최솟값)을 든 행이 있으면 다음 번호는 이미 있는 번호다. 제약도 예외도 실제 DB 의 것이다.
     */
    private void givenNextNumberAlreadyTaken(String branchName, LayerVersionStatus status) {
        for (int version : new int[]{Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            versionRepository.save(LayerVersion.builder()
                    .universeId(universeIdFor(DB_CONN_ID))
                    .version(version)
                    .branchName(branchName)
                    .message("taken")
                    .status(status)
                    .createdBy("other")
                    .build());
        }
        em.flush();
        em.clear();
    }

    private void assertNothingCanBeCommitted() {
        assertThat(transactionManager.getTransaction(new DefaultTransactionDefinition()).isRollbackOnly()).isTrue();
        em.clear();
    }

    @Test
    @DisplayName("다른 merge 가 같은 번호를 먼저 쥐면 merge 는 새로고침 안내로 거절되고 전부 되돌려진다")
    void mergeLosingTheNumberIsToldAnotherMergeLanded() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/race", "msg", "tester");
        givenNextNumberAlreadyTaken(MAIN_BRANCH_NAME, LayerVersionStatus.MERGED);

        assertThatThrownBy(() -> mergeService.merge("tester", branch.getVersionId()))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessage()).contains("방금 반영되었습니다").contains("새로고침");
                });
        assertNothingCanBeCommitted();
    }

    @Test
    @DisplayName("같은 이름의 Branch 가 같은 번호를 먼저 쥐면 만들기는 이름이 겹친다고 거절된다")
    void createLosingTheNumberIsToldTheNameIsTaken() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        givenNextNumberAlreadyTaken("tester/same", LayerVersionStatus.CLOSED);

        assertThatThrownBy(() -> versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/same", "msg", "tester"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("이미 활성 상태인 Branch 가 존재합니다: tester/same");
        assertNothingCanBeCommitted();
    }

    @Test
    @DisplayName("같은 main 을 두 번 내리면 두 번째는 0 행 — 진 쪽이 중단 신호를 받는다")
    void secondRetirementAffectsNoRow() {
        LayerVersion main = givenActiveMain(1);

        // 두 요청이 같은 main 을 읽고 각자 advance 를 시도한 상황. 먼저 커밋한 쪽만 통과한다.
        assertThat(versionRepository.retireActiveMain(main.getVersionId())).isEqualTo(1);
        assertThat(versionRepository.retireActiveMain(main.getVersionId())).isZero();
    }

    @Test
    @DisplayName("내려간 뒤에는 그 연결의 ACTIVE main 조회가 비어 — 단건 계약이 유지된다")
    void retiredMainLeavesNoActiveRow() {
        LayerVersion main = givenActiveMain(1);

        versionRepository.retireActiveMain(main.getVersionId());

        // bulk UPDATE 는 영속성 컨텍스트를 거치지 않는다 — 남아 있는 managed 사본은 ACTIVE 인 채
        // stale 하므로, DB 상태를 보려면 컨텍스트를 비워야 한다(retireActiveMain 의 호출 계약).
        em.clear();
        assertThat(versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeIdFor(DB_CONN_ID), MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)).isEmpty();
        assertThat(versionRepository.findById(main.getVersionId()))
                .get()
                .extracting(LayerVersion::getStatus)
                .isEqualTo(LayerVersionStatus.MERGED);
    }

    @Test
    @DisplayName("ACTIVE 가 아닌 커밋은 내리지 않는다 — 조건이 상태에 걸려 있다")
    void nonActiveCommitIsNotRetired() {
        LayerVersion closed = versionRepository.saveAndFlush(LayerVersion.builder()
                
                .universeId(universeIdFor(DB_CONN_ID))
                .version(2)
                .branchName(MAIN_BRANCH_NAME)
                .message("closed")
                .status(LayerVersionStatus.CLOSED)
                .createdBy("tester")
                .build());
        em.flush();
        em.clear();

        assertThat(versionRepository.retireActiveMain(closed.getVersionId())).isZero();

        em.clear();
        assertThat(versionRepository.findById(closed.getVersionId()))
                .get()
                .extracting(LayerVersion::getStatus)
                .isEqualTo(LayerVersionStatus.CLOSED);
    }
}
