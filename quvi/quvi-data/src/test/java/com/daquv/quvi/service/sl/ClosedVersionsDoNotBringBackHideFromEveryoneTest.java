package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.mask.SensitiveAtRestKeyGuard;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — at-rest 키가 없는 배포에서는 닫힌 version 의 정의를 다시 살리는 쓰기(main revert, Branch 변경
 * 되돌리기, 지난 커밋에서 Branch 만들기, 닫힌 Branch 다시 열기)도 Hide from everyone 을 되살리지 못하고, 그것이 없는 정의를 살리는 것은 막지
 * 않는다.
 *
 * <p>통과시키면 저장은 되고 다음 재기동이 선다 — 원인과 결과가 재기동 하나를 사이에 두고 떨어진다. 시나리오는 키가 있을 때
 * 켜 둔 Hide from everyone 을 살아 있는 version 에서만 내린 배포다.
 *
 * <p>테스트 profile 은 키를 든다. 그래서 공유 context 의 가드 bean 이 읽는 cipher 만 키 없는 것으로 바꿨다가 되돌린다.
 *
 * Rule: DM-I7
 */
class ClosedVersionsDoNotBringBackHideFromEveryoneTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlBranchService branchService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SensitiveAtRestKeyGuard guard;
    @PersistenceContext private EntityManager em;

    private Object keyedCipher;
    private Long universeId;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        keyedCipher = ReflectionTestUtils.getField(guard, "storedValueCipher");
    }

    @AfterEach
    void restoreKey() {
        ReflectionTestUtils.setField(guard, "storedValueCipher", keyedCipher);
    }

    private void dropKey() {
        ReflectionTestUtils.setField(guard, "storedValueCipher", new StoredValueCipher(SecretCipher.disabled()));
    }

    /** 키가 있던 시절의 main — ssn 이 Hide from everyone 이다. */
    private LayerVersion mainHidingSsn() {
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("emp")
                .tableName("t_emp")
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(main.getVersionId())
                .tableId(table.getTableId())
                .name("ssn")
                .column("ssn")
                .type("varchar")
                .visibility(ColumnVisibility.INCLUDED)
                .maskLevel(MaskLevel.HIDE_FROM_EVERYONE)
                .build());
        em.flush();
        return main;
    }

    private SemanticColumn ssnOf(Long versionId) {
        return columnRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(c -> "ssn".equals(c.getName()))
                .findFirst().orElseThrow();
    }

    /** 살아 있는 version 에서만 내린다 — 닫힌 이력에는 그대로 남는다. */
    private void lower(Long versionId) {
        SemanticColumn ssn = ssnOf(versionId);
        ssn.updateMasking(MaskLevel.NONE, null);
        columnRepository.save(ssn);
        em.flush();
    }

    @Test
    void revertingToAMainThatHidesFromEveryoneIsRefusedWithoutAKey() {
        LayerVersion hiding = mainHidingSsn();
        LayerVersion lowered = branchService.advanceMain(universeId, "lowered", "tester");
        lower(lowered.getVersionId());
        dropKey();

        assertThatThrownBy(() -> versionService.revertMain("tester", hiding.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY")
                .hasMessageContaining("ssn");
        assertThat(versionService.getMainVersionForUniverse(universeId).getVersionId())
                .as("거부된 revert 는 새 main 을 남기지 않는다")
                .isEqualTo(lowered.getVersionId());
    }

    @Test
    void revertingToAMainWithoutItStillWorksWithoutAKey() {
        mainHidingSsn();
        LayerVersion lowered = branchService.advanceMain(universeId, "lowered", "tester");
        lower(lowered.getVersionId());
        branchService.advanceMain(universeId, "later", "tester");
        dropKey();

        LayerVersion reverted = versionService.revertMain("tester", lowered.getVersionId());

        assertThat(ssnOf(reverted.getVersionId()).getMaskLevel()).isEqualTo(MaskLevel.NONE);
    }

    @Test
    void aBranchFromAPastCommitThatHidesFromEveryoneIsRefusedWithoutAKey() {
        LayerVersion hiding = mainHidingSsn();
        LayerVersion lowered = branchService.advanceMain(universeId, "lowered", "tester");
        lower(lowered.getVersionId());
        dropKey();

        assertThatThrownBy(() -> versionService.createBranchForUniverse(
                universeId, "tester/old", "from v1", "tester", hiding.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY");
        assertThatCode(() -> versionService.createBranchForUniverse(
                universeId, "tester/now", "from main", "tester", lowered.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void discardingBackToABaseThatHidesFromEveryoneIsRefusedWithoutAKey() {
        mainHidingSsn();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "tester/lower", "lower", "tester");
        lower(branch.getVersionId());
        LayerVersion lowered = branchService.advanceMain(universeId, "lowered", "tester");
        lower(lowered.getVersionId());
        dropKey();

        String ssnKey = "column:" + universeSourceIdFor(DB_CONN_ID) + ":t_emp.ssn";
        assertThatThrownBy(() -> versionService.discardBranchChanges("tester", branch.getVersionId(), List.of(ssnKey)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY");
    }

    @Test
    void reopeningAClosedBranchThatHidesFromEveryoneIsRefusedWithoutAKey() {
        mainHidingSsn();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "tester/closed", "closed", "tester");
        branchService.closeBranch(branch.getVersionId(), "tester");
        dropKey();

        assertThatThrownBy(() -> branchService.reopenBranch(branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY")
                .hasMessageContaining("ssn");
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus())
                .as("거부된 다시 열기는 Branch 를 닫힌 채로 둔다")
                .isEqualTo(LayerVersionStatus.CLOSED);
    }

    @Test
    void reopeningAClosedBranchWithoutItStillWorksWithoutAKey() {
        mainHidingSsn();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "tester/lowered", "lowered", "tester");
        lower(branch.getVersionId());
        branchService.closeBranch(branch.getVersionId(), "tester");
        dropKey();

        LayerVersion reopened = branchService.reopenBranch(branch.getVersionId());

        assertThat(reopened.getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
    }
}
