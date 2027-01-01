package com.daquv.quvi.entity;

/**
 * SourceBinding 이 가리키는 소스의 종류 — 참조는 {@code (kind, id)} 폴리모픽이고 통합 Source
 * 테이블은 없다.
 *
 * <p>지금 값이 하나뿐인 것은 domain 이 <b>여러 RDB 의 묶음</b>이기 때문이다. 축은 남긴다 —
 * 폴리모픽 참조의 모양이 값의 개수에 달려 있지 않고, 값을 지우면 저장된 행의 판독이 깨진다.
 */
public enum UniverseSourceKind {
    DB
}
