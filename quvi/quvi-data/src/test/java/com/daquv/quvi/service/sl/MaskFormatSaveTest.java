package com.daquv.quvi.service.sl;

import java.util.Optional;

import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.MaskFormat;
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
 * Purpose: invariant — 운영자가 적은 Masking Format 은 저장 전에 검사되어, 틀리면 이유와 함께 거부되고 컬럼은 그대로다.
 * 읽는 쪽은 틀린 규칙을 조용히 전부 가림으로 접으므로, 저장에서 막지 않으면 오타가 "전부 가림" 으로 저장되고 운영자는
 * 이유를 모른다. 맞는 규칙과 미리보기 예시는 저장되고, Masking 을 끄면 둘 다 지워진다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MaskFormatSaveTest {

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
                .versionId(7L).tableId(3L)
                .name("acno").column("acno").visibility(ColumnVisibility.INCLUDED)
                .build();
        when(columnRepository.findById(any())).thenReturn(Optional.of(element));
        when(tableRepository.findById(any())).thenReturn(Optional.of(
                SemanticTable.builder().versionId(7L).name("acct").tableName("acct").build()));
        when(columnRepository.save(any(SemanticColumn.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static SlColumnDto dto(String level, String format, String samples) {
        SlColumnDto dto = new SlColumnDto();
        dto.setName("acno");
        dto.setVisibility(ColumnVisibility.INCLUDED);
        dto.setMaskLevel(level);
        dto.setMaskFormat(format);
        dto.setMaskSamples(samples);
        return dto;
    }

    @Test
    void aBrokenRuleIsRefusedWithTheReason_andTheColumnStaysAsItWas() {
        assertThatThrownBy(() -> service.updateColumn(7L, 11L, dto("HIDE_FROM_USERS",
                "{\"type\":\"REGEX\",\"steps\":[{\"find\":\"(\",\"replace\":\"*\"}]}", null), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Step 1");
        assertThat(element.getMaskLevel().masksForUsers()).isFalse();
        assertThat(element.getMaskFormat()).isNull();
    }

    @Test
    void aValidRuleAndSamplesAreStored_andTurningMaskingOffClearsBoth() {
        String rule = "{\"type\":\"POSITION\",\"mode\":\"END\",\"count\":5,\"separators\":\"STRIP\"}";
        service.updateColumn(7L, 11L, dto("HIDE_FROM_USERS", rule,
                "[{\"note\":\"14자리\",\"value\":\"123-456-789012\",\"expected\":\"1234567*****\"}]"), false);

        assertThat(element.getMaskFormat().apply("123-456-789012")).isEqualTo("1234567*****");
        assertThat(MaskFormat.of(element.getMaskFormat().token())).isEqualTo(element.getMaskFormat());
        assertThat(element.getMaskSamples()).contains("123-456-789012");

        service.updateColumn(7L, 11L, dto("NONE", null, null), false);

        assertThat(element.getMaskFormat()).isNull();
        assertThat(element.getMaskSamples()).isNull();
    }
}
