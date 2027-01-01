package com.daquv.quviagent.support;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * 참·거짓을 정수 칸(1·0)에 둔다 — BOOLEAN 은 DBMS 마다 다른 형(MySQL 은 TINYINT, Oracle 은 NUMBER)이 되어 스키마 검증이 갈린다.
 * quvi-data 의 같은 이름 변환기와 같은 규칙이다.
 */
@Converter
public class BooleanIntegerConverter implements AttributeConverter<Boolean, Integer> {

    @Override
    public Integer convertToDatabaseColumn(Boolean attribute) {
        return attribute != null && attribute ? 1 : 0;
    }

    @Override
    public Boolean convertToEntityAttribute(Integer dbData) {
        return dbData != null && dbData >= 1;
    }
}
