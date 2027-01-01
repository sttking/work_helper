package com.daquv.quvi.service.sl;

import java.util.Optional;

import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.document.DocumentMaskingGuard;

import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — at-rest 키가 없는 배포에서는 element 의 Masking 을 <b>켤 수 없고</b>, 끌 수는 있다.
 *
 * <p>켜는 저장을 통과시키면 저장은 성공하고 다음 재기동에서 기동 가드가 앱을 세운다 — 원인(체크박스)과
 * 결과(기동 실패)가 재기동 하나를 사이에 두고 떨어져 운영자가 둘을 잇지 못한다. 끄는 저장까지 막으면
 * 가드가 안내하는 탈출구("그 컬럼의 Masking 을 끄세요")가 닫힌다. 두 방향을 함께 잠근다.
 *
 * <p>거부가 rename·EXCLUDED cascade <b>앞</b>에서 일어나는지도 본다 — 뒤에서 거부하면 파생 정의를 이미
 * 고쳐 쓴 다음이라, 트랜잭션 롤백에 기대야 원상태가 된다. 그래서 cascade 협력자를 주입하지 않는다:
 * 앞에서 거부하지 않으면 이 테스트는 NPE 로 먼저 깨진다.
 *
 * Rule: DM-I7, SL-I15
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MaskingNeedsAtRestKeyTest {

    private static final Long VERSION_ID = 7L;
    private static final Long ELEMENT_ID = 11L;
    private static final Long MODEL_ID = 3L;

    @Mock
    private SemanticColumnRepository columnRepository;
    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private VersionWriteGuard versionWriteGuard;
    @Mock
    private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock
    private StoredValueCipher storedValueCipher;

    @Mock private SemanticContexts semanticContexts;

    @Mock private DocumentMaskingGuard documentMaskingGuard;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private SemanticLayerService service;

    private SemanticColumn element;

    @BeforeEach
    void setUp() {
        element = SemanticColumn.builder()
                .versionId(VERSION_ID).tableId(MODEL_ID)
                .name("ssn").column("ssn").visibility(ColumnVisibility.INCLUDED)
                .build();
        when(columnRepository.findById(any())).thenReturn(Optional.of(element));
        when(tableRepository.findById(any())).thenReturn(Optional.of(
                SemanticTable.builder().versionId(VERSION_ID).name("emp").tableName("emp").build()));
        when(columnRepository.save(any(SemanticColumn.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    /** 이름·종류를 그대로 둔 요청 — cascade 가 끼어들 이유를 없애 Masking 판정만 본다. */
    private static SlColumnDto dto(Boolean sensitive) {
        SlColumnDto dto = new SlColumnDto();
        dto.setName("ssn");
        dto.setVisibility(ColumnVisibility.INCLUDED);
        dto.setMaskLevel(sensitive ? "HIDE_FROM_EVERYONE" : "NONE");
        return dto;
    }

    @Test
    void turningMaskingOnWithoutAKeyIsRefusedAndLeavesTheColumnUntouched() {
        when(storedValueCipher.keyPresent()).thenReturn(false);

        assertThatThrownBy(() -> service.updateColumn(VERSION_ID, ELEMENT_ID, dto(true), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY");
        assertThat(element.getMaskLevel().masksRecords())
                .as("거부된 요청이 컬럼을 반쯤 켠 채로 남기지 않는다")
                .isFalse();
    }

    @Test
    void turningMaskingOffWithoutAKeyStillWorks_becauseThatIsTheWayOut() {
        element.updateMasking(MaskLevel.HIDE_FROM_EVERYONE, null);
        when(storedValueCipher.keyPresent()).thenReturn(false);

        service.updateColumn(VERSION_ID, ELEMENT_ID, dto(false), false);

        assertThat(element.getMaskLevel().masksRecords()).isFalse();
    }

    @Test
    void turningMaskingOnWithAKeyIsAccepted() {
        when(storedValueCipher.keyPresent()).thenReturn(true);

        service.updateColumn(VERSION_ID, ELEMENT_ID, dto(true), false);

        assertThat(element.getMaskLevel().masksRecords()).isTrue();
    }
}
