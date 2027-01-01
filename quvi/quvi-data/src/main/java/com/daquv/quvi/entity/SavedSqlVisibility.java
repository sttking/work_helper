package com.daquv.quvi.entity;

/**
 * 저장된 SQL 이 누구에게 보이는가.
 *
 * <p>{@link #PERSONAL} 은 소유자 한 사람, {@link #UNIVERSE} 는 그 Universe 에 선 사람 전부. 둘은 한
 * 테이블에 함께 살고 조회에서 갈린다 — 승격을 행 이동으로 만들면 그 저장물을 물고 있는 보고서
 * binding 이 참조를 잃는다.
 *
 * <p>이 축은 {@link SavedSqlSource} 와 직교한다. 보고서가 만든 행은 애초에 사용자 표면에 뜨지
 * 않으므로 공유 대상이 아니다.
 */
public enum SavedSqlVisibility {
    PERSONAL,
    UNIVERSE
}
