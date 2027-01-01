package com.daquv.quvi.dto.common;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.util.Map;

/**
 * 화면에 내보내는 항목 하나에 그 안에 나오는 사람의 이름을 붙인다 — 항목의 칸은 그대로 펴지고 {@code names}(userId → 이름)만
 * 더해진다. 이름이 없는 계정은 {@code names} 에 없고 화면은 userId 를 그대로 그린다.
 */
public record WithNames<T>(@JsonUnwrapped T value, Map<String, String> names) {
}
