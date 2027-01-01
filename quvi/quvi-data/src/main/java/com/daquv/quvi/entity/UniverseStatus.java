package com.daquv.quvi.entity;

/**
 * Universe 의 비정상 상태 — <b>{@code null} 이 정상이다.</b> 정상을 값으로 두지 않는 이유는 그 값이
 * 아무것도 결정하지 않기 때문이다: 앱은 어차피 {@code null} 을 정상과 같게 읽으므로 NOT NULL 과
 * 백필이 주는 실익이 없고, 그 비용(에어갭 DBA 에게 나가는 UPDATE)은 실재한다.
 *
 * <p><b>함정</b>: 여기 값을 늘릴 때 "정상" 계열을 추가하지 말 것. 판정이 전부
 * {@code status == null} 인지로 서 있어서, 두 번째 정상값이 생기는 순간 그 판정들이 조용히
 * 거짓이 된다.
 */
public enum UniverseStatus {

    /**
     * 해체 중. 이 값이 서면 배정·편집·조립이 <b>전원에게</b> 거부된다(System Admin 포함) — 지우는 도중에
     * 들어온 쓰기는 다음 단계가 이미 지난 자리에 행을 남기고, 그 행은 재실행이 끝난 뒤에도 살아남는다.
     */
    DELETING
}
