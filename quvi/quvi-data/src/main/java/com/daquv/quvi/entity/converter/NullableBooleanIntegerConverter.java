package com.daquv.quvi.entity.converter;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link BooleanIntegerConverter} 와 같은 0/1 이되 NULL 을 NULL 로 둔다 — 비어 있음이
 * "제품 기본값을 따른다" 를 뜻하는 칸이 쓴다.
 *
 * <p>함정: 저쪽으로 바꾸면 미지정이 저장 한 번에 {@code 0}(false)으로 굳는다. 반대로 NOT NULL
 * 컬럼에 이쪽을 달면 빈 값 저장이 제약 위반으로 실패한다.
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
        if (dbData == null) {
            return null;
        }
        return dbData >= 1;
    }
}
