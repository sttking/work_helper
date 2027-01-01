package com.daquv.quvi.service.sl;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.service.sl.spec.EntityDiffApplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `SlVersionDiffApplyService` 의 applier registry 완전성. SL diff/apply 의
 *          dispatch 구조는 `DiffCategory` enum 별 `EntityDiffApplier` 매핑이 1:1 이어야 한다.
 *            (1) `DiffCategory.values()` 의 모든 enum 에 매핑된 applier 존재 (누락 즉시 fail)
 *            (2) registry 의 key 셋이 enum 밖 항목을 포함하지 않음 (실수 등록 차단)
 *          새 카테고리 enum 추가 후 `initApplierRegistry()` 에 등록 빠뜨리면 그 카테고리의
 *          diff 가 silent 하게 apply 안 됨 (merge 가 누락) — 본 테스트가 빨강으로 잡는다.
 *          real Spring context 통합 (`BaseIntegrationTest`) 으로 wiring 까지 같이 검증.
 */
@DisplayName("EntityDiffApplier registry — 모든 DiffCategory 커버")
class ApplierRegistryCompletenessTest extends BaseIntegrationTest {

    @Autowired private SlVersionDiffApplyService applyService;

    @Test
    void everyDiffCategoryHasRegisteredApplier() {
        Map<DiffCategory, EntityDiffApplier> registry = applyService.applierRegistrySnapshot();

        for (DiffCategory cat : DiffCategory.values()) {
            assertThat(registry.get(cat))
                    .as("DiffCategory.%s 에 대응하는 EntityDiffApplier 가 등록되어야 함", cat.name())
                    .isNotNull();
        }

        assertThat(registry.keySet())
                .as("registry 에 DiffCategory enum 밖의 알 수 없는 키가 없어야 함")
                .containsExactlyInAnyOrder(DiffCategory.values());
    }
}
