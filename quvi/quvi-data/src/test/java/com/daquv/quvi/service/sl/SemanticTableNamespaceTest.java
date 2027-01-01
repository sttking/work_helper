package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 한 version 안에서 model 의 논리 이름은 유일하다. 정량 invariant: 같은
 * {@code (version_id, name)} 을 든 행 = 최대 1.
 *
 * <p>이 이름은 agent 가 {@code GetTableSchema} 인자와 SQL 에 쓰는 평평한 핸들이고 federation 적재명도
 * 여기서 나온다. 겹치면 agent 가 가리킨 것과 시스템이 고른 것이 갈린다.
 *
 * <p>함께 잠그는 것(invariant): <b>물리 이름은 소스 안에서만 유일하다</b> — 두 소스에 같은 물리
 * 테이블명이 있어도 각각 등록되고, 그 둘을 물리명만으로 지목하면 답하지 않는다.
 *
 * Rule: FED-I7
 */
@DisplayName("Semantic model 이름공간 — 논리는 version, 물리는 소스")
class SemanticTableNamespaceTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;

    private static final Integer SOURCE_A = 1;
    private static final Integer SOURCE_B = 2;

    @Test
    @DisplayName("같은 version 에 같은 논리 이름을 둘 넣을 수 없다")
    void duplicateLogicalName_inSameVersion_rejected() {
        LayerVersion version = versionService.createVersionForUniverse(universeIdFor(SOURCE_A), "init");
        tableRepository.saveAndFlush(model(version, SOURCE_A, "주문", "orders"));

        assertThatThrownBy(() ->
                tableRepository.saveAndFlush(model(version, SOURCE_B, "주문", "auftraege")))
                .as("논리 이름은 소스를 가로질러 유일해야 한다")
                .isInstanceOf(Exception.class);
    }

    @Test
    @DisplayName("두 소스의 같은 물리 테이블명은 논리 이름이 다르면 둘 다 등록된다")
    void samePhysicalName_acrossSources_bothRegistered() {
        LayerVersion version = versionService.createVersionForUniverse(universeIdFor(SOURCE_A), "init");
        tableRepository.saveAndFlush(model(version, SOURCE_A, "본사주문", "orders"));
        tableRepository.saveAndFlush(model(version, SOURCE_B, "지사주문", "orders"));

        assertThat(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(version.getVersionId(), "orders"))
                .as("물리 유일성은 소스 안에서만 성립한다")
                .hasSize(2);
    }

    @Test
    @DisplayName("소스 둘이 든 물리명으로는 model 을 지목할 수 없다 — 논리 이름으로만 닿는다")
    void ambiguousPhysicalName_resolvesToNothing_butLogicalNameStillResolves() {
        LayerVersion version = versionService.createVersionForUniverse(universeIdFor(SOURCE_A), "init");
        tableRepository.saveAndFlush(model(version, SOURCE_A, "본사주문", "orders"));
        tableRepository.saveAndFlush(model(version, SOURCE_B, "지사주문", "orders"));
        Long versionId = version.getVersionId();

        assertThat(SemanticIdentityHelper.resolveTable(tableRepository, versionId, "orders"))
                .as("어느 소스인지 정할 수 없으면 아무거나 고르지 않는다")
                .isEmpty();
        assertThat(SemanticIdentityHelper.resolveTable(tableRepository, versionId, "지사주문"))
                .get()
                .extracting(SemanticTable::getUniverseSourceId)
                .isEqualTo(universeSourceIdFor(SOURCE_B));
    }

    private SemanticTable model(LayerVersion version, Integer sourceId, String name, String tableName) {
        return SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(sourceId))
                .name(name)
                .tableName(tableName)
                .build();
    }
}
