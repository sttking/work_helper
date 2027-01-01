package com.daquv.quviagent.support;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link BooleanIntegerConverter} 와 같은 1·0 이되 NULL 을 NULL 로 둔다 — 비어 있음이 "아직 모른다" 인 칸이 쓴다. 저쪽으로 바꾸면 모르는
 * 값이 저장 한 번에 거짓으로 굳는다.
 */
@Converter
public class NullableBooleanIntegerConverter implements AttributeConverter<Boolean, Integer> {

    @Override
    public Integer convertToDatabaseColumn(Boolean attribute) {
        if (attribute == null) {
            return null;
        }
        return attribute ? 1 : 0;
    }

    @Override
    public Boolean convertToEntityAttribute(Integer dbData) {
        return dbData == null ? null : dbData >= 1;
    }
}
