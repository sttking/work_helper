package com.daquv.quvi.dto.report;

/**
 * chip SQL 수정이 보고서(view spec)에 미치는 영향의 등급.
 *
 * <p>판정 축은 "SELECT 절이 바뀌었나"가 아니라 <b>결과 컬럼 집합 × view spec 이 실제로 참조하는
 * 컬럼</b>이다. SELECT 를 통째로 갈아엎어도 컬럼 이름이 같으면 차트 코드는 그대로 돌고(숫자만
 * 바뀐다 — 사용자가 의도한 것), 반대로 조건절만 고쳐도 컬럼이 사라지면 차트가 깨진다.
 *
 * <p>{@link #BREAKING} 하나만 view spec 을 고쳐야 한다 — 화면은 자동으로 고치지 않고 알린다. 나머지 셋은 데이터만 갱신하면 된다.
 */
public enum SqlEditGrade {
    /** 컬럼 집합 동일 — 조건·집계만 바뀜. 데이터만 갱신. */
    IDENTICAL,
    /** 컬럼이 늘기만 함 — 기존 차트는 새 컬럼을 안 쓰므로 무손상. 데이터만 갱신. */
    ADDED_ONLY,
    /** 컬럼이 사라졌으나 view spec 이 그 컬럼을 참조하지 않음. 데이터만 갱신. */
    REMOVED_UNUSED,
    /** 사라진 컬럼을 view spec 이 참조 중 — 그대로 두면 차트가 깨진다. */
    BREAKING
}
