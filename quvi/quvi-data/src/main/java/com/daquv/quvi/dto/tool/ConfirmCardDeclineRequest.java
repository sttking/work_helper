package com.daquv.quvi.dto.tool;

import java.util.Map;

/**
 * 확인 카드의 [취소] — 카드가 실은 호출과 사람이 적은 까닭.
 *
 * @param reason 비우면 null
 */
public record ConfirmCardDeclineRequest(String tool, Map<String, Object> arguments, String reason) {}
