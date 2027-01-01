package com.daquv.quvi.dto.tool;

import java.util.Map;

/**
 * MCP 가 링크로 연 비밀 카드의 누름.
 *
 * @param card    링크가 실은 카드 토큰 그대로
 * @param secrets 사람이 카드의 비밀 칸에 넣은 값(칸 이름 → 값). [취소]와 비밀 칸이 없는 카드는 null
 */
public record SecretCardRequest(String card, Map<String, String> secrets) {}
