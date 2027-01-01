package com.daquv.quvi.entity.converter;

import com.daquv.quvi.entity.MaskFormat;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link MaskFormat} ↔ 저장 형태({@link MaskFormat#token()}). NULL 은 NULL 로 둔다 — 형식을 고르지 않은 컬럼은
 * 읽는 쪽이 {@link MaskFormat#FULL} 로 본다.
 */
@Converter
public class MaskFormatConverter implements AttributeConverter<MaskFormat, String> {

    @Override
    public String convertToDatabaseColumn(MaskFormat attribute) {
        return attribute == null ? null : attribute.token();
    }

    // 읽지 못하는 저장값은 FULL 로 읽는다 — 행 하나 때문에 semantic column 목록 전체가 열리지 않으면 안 된다.
    @Override
    public MaskFormat convertToEntityAttribute(String dbData) {
        return dbData == null || dbData.isBlank() ? null : MaskFormat.of(dbData);
    }
}
