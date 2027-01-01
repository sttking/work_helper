package com.daquv.quvi.sqlast.exp;

/**
 * 이름만 아는 함수. 인자 개수·의미를 모르므로 그대로 실어 나른다.
 *
 * <p>⛔ <b>{@code this} 의 함수 이름 원문을 지우지 말 것</b> — "어차피 재생성에만 쓰는 필드"로
 * 보이지만, 승격 밖 함수를 서로 구별하는 유일한 자리다(오늘 라벨 규칙이 안 읽을 뿐
 * 이름은 여기 있다). 지우면 그 개선 경로가 닫힌다.
 */
public final class Anonymous extends Func {
}
