package com.daquv.quvi.entity;

/**
 * 보고서가 누구에게 보이는가.
 *
 * <p>{@link #PERSONAL} 은 소유자 한 사람, {@link #UNIVERSE} 는 그 Universe 에 선 사람 전부, {@link #USERS} 는
 * 소유자가 지정한 계정들(그 Universe 안). 저장 SQL 의
 * {@link SavedSqlVisibility} 와 이름은 같지만 <b>여는 폭이 다르다</b> — 공유된 보고서는 남에게
 * <b>읽기로만</b> 열린다. 고치려는 사람은 자기 것으로 복사해 가고, 그 복사본은 자기 bookmark 를 새로
 * 갖는다. 그래서 두 enum 을 하나로 합치지 않는다: 같은 이름을 쓰면 "공유" 가 어느 쪽 뜻인지가
 * 부르는 자리마다 달라진다.
 *
 * <p>남이 보는 것은 소유자가 마지막으로 갱신해 둔 스냅샷이다 — 즉 <b>소유자 권한으로 조회된 숫자</b>다.
 * Universe 전체 공유를 운영자(Universe Admin·System Admin)로 좁힌 이유가 여기 있다. 지정 공유는 소유자가 연다 — 받는 사람을
 * 소유자가 하나하나 골랐으므로, Universe 전원의 목록에 걸리는 공용과 달리 그 노출은 소유자의 결정이다.
 */
public enum ReportVisibility {
    PERSONAL,
    UNIVERSE,
    USERS
}
