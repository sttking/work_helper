package com.daquv.quvi.service.responseformat;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.ResponseFormatUpdateRequestDto;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 응답 형식의 description·schema 는 4000바이트 칼럼에 저장되므로, 그 폭을 넘는 본문은
 *          DB 까지 가지 않고 update·applyDiff·가져오기 모두에서 한도를 밝힌 INVALID_INPUT 으로 거절된다.
 *          상한 단위는 문자 수가 아니라 UTF-8 바이트다 — Oracle 계열의 VARCHAR(4000) 은 바이트라, 문자 수로 재면
 *          ASCII 케이스는 전부 통과하고 한글 본문만 검사를 지나 DB 에서 터진다.
 */
class ResponseFormatManagementServiceWidthTest {

    private static final Long VERSION = 7L;
    private static final String TOO_LONG = "x".repeat(ResponseFormatMain.TEXT_MAX_LENGTH + 1);

    private ResponseFormatMainRepository mainRepo;
    private ResponseFormatManagementService service;

    @BeforeEach
    void setUp() {
        mainRepo = mock(ResponseFormatMainRepository.class);
        ContextVersionResolver resolver = mock(ContextVersionResolver.class);
        when(resolver.resolve(any())).thenReturn(VERSION);
        SeedOwnership ownership = mock(SeedOwnership.class);
        service = new ResponseFormatManagementService(mainRepo, resolver, mock(VersionWriteGuard.class),
                mock(ContextScopeService.class), ownership);
    }

    @Test
    void update_rejectsDescriptionOverColumnWidth_beforeTouchingTheRow() {
        ResponseFormatMain main = ResponseFormatMain.builder()
                .id(1L).versionId(VERSION).formatName("wide_rf").description("old").schema("{}").build();
        when(mainRepo.findById(1L)).thenReturn(Optional.of(main));
        ResponseFormatUpdateRequestDto request = new ResponseFormatUpdateRequestDto();
        request.setDescription(TOO_LONG);

        assertThatThrownBy(() -> service.updateResponseFormat(1L, request, VERSION))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("description").contains("4000");
                });
        assertThat(main.getDescription()).isEqualTo("old");
    }

    @Test
    void rejectsMultiByteTextOverByteCap_evenUnderCharCount() {
        // 한글 1334자 = 4002바이트 — 문자 수로는 4000 안이다
        String hangul = "가".repeat(ResponseFormatMain.TEXT_MAX_LENGTH / 3 + 1);

        assertThatThrownBy(() -> ResponseFormatManagementService.rejectIfTooLong("wide_rf", null, hangul))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("schema").contains("4002바이트").contains("4000바이트");
                });
    }

    @Test
    void acceptsMultiByteTextWithinByteCap() {
        // 한글 1333자 = 3999바이트
        String hangul = "가".repeat(ResponseFormatMain.TEXT_MAX_LENGTH / 3);

        assertThatCode(() -> ResponseFormatManagementService.rejectIfTooLong("wide_rf", hangul, hangul))
                .doesNotThrowAnyException();
    }

    @Test
    void applyDiff_rejectsSchemaOverColumnWidth() {
        when(mainRepo.findByVersionIdAndFormatName(VERSION, "wide_rf")).thenReturn(Optional.empty());
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.RESPONSE_FORMAT)
                .name("wide_rf")
                .status(DiffStatus.ADDED)
                .changes(List.of(FieldChange.builder().field("schema").newValue(TOO_LONG).build()))
                .build();

        assertThatThrownBy(() -> service.applyDiff(entry, VERSION))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
    }
}
