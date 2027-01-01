package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — {@code resolveTable} 의 우선순위를 물리→논리에서 논리→물리로 뒤집었다.
 * 소스가 하나인 version(오늘 배포의 전부)에서는 <b>뒤집기 전과 같은 답</b>이 나와야 한다.
 *
 * <p>입력 → 출력만 본다. 어느 lookup 을 몇 번 탔는지는 잠그지 않는다 — 그게 바뀌는 것이 이 변경이다.
 */
@DisplayName("resolveTable — 소스 하나짜리 version 에서 뒤집기 전과 같은 답")
class SemanticIdentityHelperResolveTableTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;

    private static final Integer SOURCE = 1;

    @Test
    @DisplayName("wrapping 이름과 물리 테이블명 둘 다 같은 model 로 해석된다")
    void bothIdentifiers_resolveToSameTable() {
        Long versionId = seed("주문", "t_orders");

        Long byLogical = SemanticIdentityHelper.resolveTable(tableRepository, versionId, "주문")
                .orElseThrow().getTableId();
        Long byPhysical = SemanticIdentityHelper.resolveTable(tableRepository, versionId, "t_orders")
                .orElseThrow().getTableId();

        assertThat(byLogical).isEqualTo(byPhysical);
    }

    @Test
    @DisplayName("물리 테이블명 해석은 대소문자를 가리지 않는다")
    void physicalLookup_isCaseInsensitive() {
        Long versionId = seed("주문", "t_orders");

        assertThat(SemanticIdentityHelper.resolveTable(tableRepository, versionId, "T_ORDERS"))
                .isPresent();
    }

    @Test
    @DisplayName("wrapping 이름이 없으면 물리명이 곧 논리 이름이라 그대로 해석된다")
    void withoutWrappingName_physicalNameIsTheHandle() {
        Long versionId = seed(null, "t_orders");

        assertThat(SemanticIdentityHelper.resolveTable(tableRepository, versionId, "t_orders"))
                .isPresent();
    }

    @Test
    @DisplayName("어느 축에도 없는 식별자는 빈 값")
    void unknownIdentifier_resolvesToEmpty() {
        Long versionId = seed("주문", "t_orders");

        assertThat(SemanticIdentityHelper.resolveTable(tableRepository, versionId, "t_customers"))
                .isEmpty();
    }

    private Long seed(String name, String tableName) {
        LayerVersion version = versionService.createVersionForUniverse(universeIdFor(SOURCE), "init");
        tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(SOURCE))
                .name(name)
                .tableName(tableName)
                .build());
        return version.getVersionId();
    }
}
