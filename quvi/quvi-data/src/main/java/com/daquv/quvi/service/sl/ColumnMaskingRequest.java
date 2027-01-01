package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.mask.MaskPolicyName;
import com.daquv.quvi.service.sql.mask.MaskSamples;

/**
 * semantic column 편집 하나가 요청한 Masking 축 — 검사를 마친 값이다. {@code null} 칸은 미변경이다.
 *
 * <p>켜는 전이만 막는다는 판정({@link #turnsOnRecordMasking}·{@link #turnsOnUserMasking})은 payload import 와
 * 함께 쓴다 — 이미 켜진 컬럼을 고치거나 끄는 저장은 Masking 을 끄는 탈출구라 어느 경로에서도 막지 않는다.
 */
public record ColumnMaskingRequest(MaskLevel level, MaskFormat format, String samples, String policy) {

    /** @throws BusinessException 규칙·샘플·정책명이 틀렸을 때 ({@code INVALID_INPUT}) */
    static ColumnMaskingRequest of(SlColumnDto dto) {
        MaskLevel level = dto.getMaskLevel() == null ? null : MaskLevel.of(dto.getMaskLevel());
        // 운영자가 적은 규칙은 저장 전에 검사한다 — 읽는 쪽(MaskFormat.of)은 틀린 규칙을 조용히 "전부 가림" 으로
        // 접으므로, 여기서 막지 않으면 오타가 저장된 채 전부 가려지고 운영자는 이유를 모른다.
        try {
            MaskFormat format = dto.getMaskFormat() == null || dto.getMaskFormat().isBlank()
                    ? null : MaskFormat.parse(dto.getMaskFormat());
            String samples = dto.getMaskSamples() == null ? null : MaskSamples.normalize(dto.getMaskSamples());
            return new ColumnMaskingRequest(level, format, samples, MaskPolicyName.normalize(dto.getMaskPolicy()));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        }
    }

    /** {@code requested} 가 이 컬럼에 남는 기록까지 가리는 단계를 새로 켜는가 — at-rest 키가 있어야 한다. */
    public static boolean turnsOnRecordMasking(MaskLevel requested, SemanticColumn column) {
        return requested != null && requested.masksRecords() && !column.getMaskLevel().masksRecords();
    }

    /** {@code requested} 가 이 컬럼에 Masking 을 새로 켜는가 — Document Query 가 읽는 컬럼에는 켤 수 없다. */
    public static boolean turnsOnUserMasking(MaskLevel requested, SemanticColumn column) {
        return requested != null && requested.masksForUsers() && !column.getMaskLevel().masksForUsers();
    }

    void applyTo(SemanticColumn column) {
        column.updateMasking(level, format);
        column.updateMaskSamples(samples);
        column.updateMaskPolicy(policy);
    }
}
