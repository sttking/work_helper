package com.daquv.quvi.dto.auth;

/**
 * 앞단이 한 사람의 계정 상태를 묻는 답. {@code STOPPED} 는 만료됐거나 회수된 계정, {@code BLOCKED} 는 지운 계정이 막아 둔
 * 로그인 id 다 — 없는 사람({@code NONE})과 다르게 다뤄야 하는 이유는 그 구분이 이 값의 존재 이유다. 앞단은 {@code NONE} 일
 * 때만 행이 없는 사람을 헤더 역할로 세운다.
 */
public enum AccountState {
    NONE, ACTIVE, STOPPED, BLOCKED
}
