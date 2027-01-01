package com.daquv.quvi.dto.setting;

import java.util.List;
import java.util.Map;

/**
 * 빈 설정 칸이 실제로 서는 값 — 화면이 미지정 칸 옆에 회색으로 보여 주는 것.
 *
 * <p>계약: {@code values} 의 키는 {@code Setting} 의 스칼라 필드 이름 그대로다. 여기 없는 키는
 * 화면이 "빈 값의 뜻을 모른다" 로 다룬다. {@code noLimitWhenBlank} 의 키는 기본값이 없는 게 아니라
 * 빈 값이 곧 "검사 안 함" 인 자리라, 숫자 대신 그 뜻을 보여야 한다.
 */
public record SettingDefaults(Map<String, Object> values, List<String> noLimitWhenBlank) {
}
