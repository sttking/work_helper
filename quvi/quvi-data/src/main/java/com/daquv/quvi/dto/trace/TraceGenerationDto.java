package com.daquv.quvi.dto.trace;

/**
 * Generation 한 건의 본문. {@code view=fields} 요청이면 {@code fields}(필드와 직전 호출 대비 변화, JSON 글)를 싣고 prompt 글은
 * 싣지 않는다 — 같은 내용이 두 번 가지 않게. 아니면 {@code prompt}(사람이 읽는 전체 글)를 싣는다. 값은 모두 문자열이다
 * (브라우저 쪽 클라이언트가 문자열 map 으로 받는다). 계약: 안 싣는 쪽은 null.
 *
 * @param format {@code structured} | {@code legacy}
 * @param failure 응답을 받은 뒤 처리에서 실패한 호출의 오류. 그 밖의 호출은 null
 */
public record TraceGenerationDto(String format, String prompt, String fields, String output, String failure) {
}
