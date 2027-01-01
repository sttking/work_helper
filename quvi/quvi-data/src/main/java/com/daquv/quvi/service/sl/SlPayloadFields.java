package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.util.List;
import java.util.Map;

/**
 * export/import payload 의 한 칸을 읽는 자리 — 손으로 고친 파일의 타입 오류는 cast 에 맡기면 ClassCastException(500)이
 * 되고 어느 항목인지도 남지 않는다. 여기서는 그 자리에서 항목과 키를 밝힌 입력 오류로 멈춘다. 없는 키는 null 로 돌려 옛
 * 파일의 키 부재 규약을 지킨다.
 */
public final class SlPayloadFields {

    private SlPayloadFields() {
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> importedRows(Object raw, String what) {
        if (raw == null) return null;
        if (raw instanceof List<?> list && list.stream().allMatch(row -> row instanceof Map<?, ?>)) {
            return (List<Map<String, Object>>) raw;
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "이 파일의 " + what + " 가 객체 목록이 아닙니다");
    }

    public static String importedString(Map<String, Object> row, String key, String where) {
        Object raw = row.get(key);
        if (raw == null || raw instanceof String) return (String) raw;
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "이 파일의 " + where + " 에서 " + key + " 값이 문자열이 아닙니다: " + raw);
    }
}
