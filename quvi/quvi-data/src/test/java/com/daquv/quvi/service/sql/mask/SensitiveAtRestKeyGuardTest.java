package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sl.SlVersionService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Table;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 다시 실행될 수 있는 version 에 Masking 대상 컬럼이 있는데 at-rest 키가 없으면 앱은 뜨지 않고,
 * Masking 대상 컬럼이 없거나 닫힌 version 에만 남아 있으면 키 없이도 뜬다.
 *
 * <p>개수 질의(JPQL 하위 질의)를 실제 DB 에 태운다 — mock 으로 두면 "닫힌 version 은 세지 않는다" 가
 * 질의가 아니라 stub 에서 참이 된다.
 *
 * Rule: DM-I7, SEC-A4, SEC-I7
 */
class SensitiveAtRestKeyGuardTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @PersistenceContext private EntityManager em;

    private SensitiveAtRestKeyGuard keylessGuard;
    private LayerVersion branch;

    @BeforeEach
    void setUp() {
        keylessGuard = new SensitiveAtRestKeyGuard(columnRepository, new StoredValueCipher(SecretCipher.disabled()));
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/masking", "Masking", "tester");
    }

    private void givenColumn(boolean sensitive) {
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("emp")
                .tableName("emp")
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(branch.getVersionId())
                .tableId(model.getTableId())
                .name("ssn")
                .column("ssn")
                .type("varchar")
                .visibility(ColumnVisibility.INCLUDED)
                .maskLevel(sensitive ? MaskLevel.HIDE_FROM_EVERYONE : MaskLevel.NONE)
                .build());
        em.flush();
    }

    @Test
    void aLiveSensitiveColumnWithoutAKeyStopsStartup() {
        givenColumn(true);

        assertThatThrownBy(keylessGuard::refuseToRunWithoutKey)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY");
    }

    @Test
    void theRefusalNamesTheTablesTheOperatorMustLowerInTheDb() {
        // 화면에 닿을 수 없으니 이 안내가 유일한 출구다 — 표가 개명되면 안내도 따라가야 한다.
        givenColumn(true);

        assertThatThrownBy(keylessGuard::refuseToRunWithoutKey)
                .hasMessageContaining(SemanticColumn.class.getAnnotation(Table.class).name() + " ")
                .hasMessageContaining(LayerVersion.class.getAnnotation(Table.class).name() + ".status");
    }

    @Test
    void noSensitiveColumnStartsWithoutAKey() {
        givenColumn(false);

        assertThatCode(keylessGuard::refuseToRunWithoutKey).doesNotThrowAnyException();
    }

    @Test
    void aSensitiveColumnLeftOnlyInAClosedVersionStartsWithoutAKey() {
        // 닫힌 이력은 다시 실행되지 않는다 — 세면 이미 끈 Masking 때문에 키 없는 배포가 영영 못 뜬다.
        givenColumn(true);
        LayerVersion closed = versionRepository.findById(branch.getVersionId()).orElseThrow();
        closed.close("tester");
        versionRepository.save(closed);
        em.flush();

        assertThatCode(keylessGuard::refuseToRunWithoutKey).doesNotThrowAnyException();
    }
}
