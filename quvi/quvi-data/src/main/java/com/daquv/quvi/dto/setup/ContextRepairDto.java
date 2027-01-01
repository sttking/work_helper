package com.daquv.quvi.dto.setup;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.util.List;

/**
 * context 복구 뒤의 설치 상태 — 상태 필드는 {@link SetupStateDto} 그대로 펼쳐 싣는다(화면은 다른 단계 응답과 같이
 * 읽는다).
 *
 * @param skippedBranches PR 이 열려 있어 표준 context 를 쓰지 않은 Branch 이름. 그 Branch 는 PR 을 병합하거나
 *                        취소하기 전까지 빠진 채로 남는다.
 */
public record ContextRepairDto(@JsonUnwrapped SetupStateDto state, List<String> skippedBranches) {
}
