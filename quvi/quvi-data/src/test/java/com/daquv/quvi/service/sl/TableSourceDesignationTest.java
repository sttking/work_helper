package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 물리 테이블에서 오지 않은 model 의 소스 좌표는, 소스가 하나면 유도하고 여럿이면
 * <b>지목</b>을 요구한다. 지목은 DB Source 로 받아 그 version 의 Universe 로 binding 을 풀며, 요청의 binding id
 * 는 좌표로 쓰지 않는다.
 *
 * <p>아무 소스나 골라 저장하면 그 오류는 실패로 드러나지 않는다 — 질의가 엉뚱한 DB 로 가서 빈 결과를
 * 낼 때에야 보인다.
 *
 * Rule: SL-I7, SL-I8
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("model 생성의 소스 좌표 — 유도 아니면 지목")
class TableSourceDesignationTest {

    private static final Long VERSION_ID = 1L;
    private static final Long UNIVERSE_ID = 7L;
    private static final Long BINDING = 51L;
    private static final Long CONNECTION_ID = 900L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;

    @Mock private SemanticContexts semanticContexts;

    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private SemanticLayerService service;

    @Test
    @DisplayName("소스가 하나뿐이면 지목 없이 유도한다")
    void singleSource_derivesCoordinate() {
        givenVersion();
        given(universeService.findSoleDbBindingIdForUniverse(UNIVERSE_ID)).willReturn(BINDING);
        given(tableRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        service.createTable(VERSION_ID, dto(null));

        ArgumentCaptor<SemanticTable> saved = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).save(saved.capture());
        assertThat(saved.getValue().getUniverseSourceId()).isEqualTo(BINDING);
    }

    @Test
    @DisplayName("소스가 여럿인데 지목이 없으면 거부한다")
    void multiSourceWithoutDesignation_rejected() {
        givenVersion();
        given(universeService.findSoleDbBindingIdForUniverse(UNIVERSE_ID)).willReturn(null);

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto(null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("지목");
    }

    @Test
    @DisplayName("Universe 가 묶지 않은 DB Source 를 지목하면 거부한다")
    void designationOutsideUniverse_rejected() {
        givenVersion();
        given(universeService.universeSourceIdFor(UNIVERSE_ID, CONNECTION_ID)).willReturn(null);

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto(CONNECTION_ID)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("묶여 있지 않");
    }

    @Test
    @DisplayName("자기 Universe 가 묶은 DB Source 를 지목하면 그 Universe 의 binding 으로 저장한다")
    void designationWithinUniverse_mappedToBinding() {
        givenVersion();
        given(universeService.universeSourceIdFor(UNIVERSE_ID, CONNECTION_ID)).willReturn(BINDING);
        given(tableRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        service.createTable(VERSION_ID, dto(CONNECTION_ID));

        ArgumentCaptor<SemanticTable> saved = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).save(saved.capture());
        assertThat(saved.getValue().getUniverseSourceId()).isEqualTo(BINDING);
    }

    private void givenVersion() {
        given(layerVersionRepository.findById(VERSION_ID)).willReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));
    }

    private SlTableDto dto(Long connectionId) {
        SlTableDto dto = new SlTableDto();
        dto.setName("orders");
        dto.setTableName("orders");
        dto.setConnectionId(connectionId);
        return dto;
    }
}
