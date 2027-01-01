package com.daquv.quvi.service.universe;


import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UniverseSourceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — DbSource → Universe 되짚기는 답이 하나일 때만 답한다. 같은 DbSource 위에
 * Universe 를 둘 이상 세우는 것은 허용되므로(소스 집합에 UNIQUE 가 없다 — 같은 소스 위에 다른 모델링이
 * 앉는 것이 정상이다) 그때 되짚기에는 답이 없다.
 *
 * <p>아무 것이나 고르면 안 되는 이유가 이 잠금의 전부다: 이 값을 쓰는 자리가 권한 셰이핑이라, 틀린
 * Universe 를 고르면 다른 Universe 의 Access Rule 으로 필터된 행이 조용히 나간다.
 */
@ExtendWith(MockitoExtension.class)
class UniverseReverseLookupTest {

    private static final Long CONNECTION_ID = 7L;

    @Mock private UniverseSourceRepository universeSourceRepository;

    @InjectMocks private UniverseService universeService;

    @Test
    void answersWhenExactlyOneUniverseHoldsTheConnection() {
        bindings(binding(41L));

        assertThat(universeService.universeIdForDbConnection(CONNECTION_ID)).isEqualTo(41L);
    }

    @Test
    void returnsNullWhenNoUniverseHoldsTheConnection() {
        bindings();

        assertThat(universeService.universeIdForDbConnection(CONNECTION_ID))
                .as("카탈로그에만 앉아 있는 DbSource 이라 anchor 가 없다 — 실패가 아니라 없음이다")
                .isNull();
    }

    @Test
    void throwsWhenSeveralUniversesHoldTheConnection() {
        bindings(binding(41L), binding(42L));

        assertThatThrownBy(() -> universeService.universeIdForDbConnection(CONNECTION_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("dbConnectionId=" + CONNECTION_ID);
    }

    private void bindings(UniverseSource... sources) {
        when(universeSourceRepository.findAllBySourceKindAndSourceId(
                UniverseSourceKind.DB, CONNECTION_ID)).thenReturn(List.of(sources));
    }

    private static UniverseSource binding(Long universeId) {
        return UniverseSource.builder()
                .universeId(universeId)
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(CONNECTION_ID)
                .build();
    }
}
