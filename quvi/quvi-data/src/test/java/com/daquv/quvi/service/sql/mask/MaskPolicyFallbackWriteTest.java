package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Fallback Policy Name 은 그 Version 의 Universe 가 묶은 DB Source 자리에만 쓰이고, 빈 값은 지움이며, 200 byte 를
 * 넘는 이름은 입력 오류로 거절된다. 다른 Universe 의 자리에 쓰기가 통과하면 그 Universe 의 응답에 남이 정한 이름이 달린다.
 *
 * Rule: DM-I8
 */
class MaskPolicyFallbackWriteTest {

    private static final Long VERSION_ID = 7L;
    private static final Long UNIVERSE_ID = 3L;
    private static final Long BOUND_ID = 11L;
    private static final Long OTHER_UNIVERSE_SOURCE_ID = 99L;

    private UniverseSource binding;
    private MaskPolicyFallbackService service;

    @BeforeEach
    void setUp() {
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(any())).thenReturn(Optional.empty());
        when(versions.findById(VERSION_ID)).thenReturn(Optional.of(LayerVersion.builder().universeId(UNIVERSE_ID).build()));

        binding = UniverseSource.builder()
                .universeId(UNIVERSE_ID).sourceKind(UniverseSourceKind.DB).sourceId(5L).build();
        ReflectionTestUtils.setField(binding, "universeSourceId", BOUND_ID);
        UniverseSourceRepository bindings = mock(UniverseSourceRepository.class);
        when(bindings.findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(UNIVERSE_ID, UniverseSourceKind.DB))
                .thenReturn(List.of(binding));
        when(bindings.findById(any())).thenReturn(Optional.empty());
        when(bindings.findById(BOUND_ID)).thenReturn(Optional.of(binding));

        service = new MaskPolicyFallbackService(versions, bindings);
    }

    @Test
    void aDbSourceOfAnotherUniverseIsRefused() {
        assertThatThrownBy(() -> service.writeForVersion(VERSION_ID, OTHER_UNIVERSE_SOURCE_ID, "POLICY_A"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
        assertThatThrownBy(() -> service.writeForVersion(VERSION_ID, null, "POLICY_A"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.writeForVersion(404L, BOUND_ID, "POLICY_A"))
                .isInstanceOf(BusinessException.class);
        assertThat(binding.getMaskPolicyFallbackName()).isNull();
    }

    @Test
    void aBlankValueClearsTheName() {
        assertThat(service.writeForVersion(VERSION_ID, BOUND_ID, "  POLICY_A ")).isEqualTo("POLICY_A");
        assertThat(service.read(BOUND_ID)).isEqualTo("POLICY_A");

        assertThat(service.writeForVersion(VERSION_ID, BOUND_ID, "   ")).isNull();
        assertThat(service.read(BOUND_ID)).isNull();
        assertThat(binding.getMaskPolicyFallbackName()).isNull();

        service.writeForVersion(VERSION_ID, BOUND_ID, "POLICY_B");
        assertThat(service.writeForVersion(VERSION_ID, BOUND_ID, null)).isNull();
        assertThat(service.read(BOUND_ID)).isNull();
    }

    @Test
    void aNameOverTheByteLimitIsAnInputError() {
        service.writeForVersion(VERSION_ID, BOUND_ID, "POLICY_A");

        assertThatThrownBy(() -> service.writeForVersion(VERSION_ID, BOUND_ID, "정".repeat(67)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
        assertThat(service.read(BOUND_ID)).isEqualTo("POLICY_A");
    }
}
