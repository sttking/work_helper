package com.daquv.quvi.dto.tool;

import java.util.Map;

/**
 * 확인 카드가 실은 호출 그대로 — 카드를 세운 도구의 응답 {@code card} 다.
 *
 * @param secrets 카드의 비밀 칸에 사람이 넣은 값(칸 이름 → 값). agent 가 세운 카드 인자에는 없고, 누른 브라우저가 따로 싣는다. 없으면 null
 */
public record ConfirmCardApplyRequest(Long versionId, String tool, Map<String, Object> arguments,
                                      Map<String, String> secrets) {}
