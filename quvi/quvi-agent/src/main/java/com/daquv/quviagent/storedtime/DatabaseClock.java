package com.daquv.quviagent.storedtime;

/**
 * DB 가 {@code current_timestamp} 로 적는 시각 칸의 형 — 표시를 따르지 않고 옮기지도 않는다. 앱은 같은 칸끼리만 견준다: 앱의 시각과
 * 견주면 DB 접속의 시간대만큼 틀린다.
 */
public class DatabaseClock extends StoredTimeJavaType {

    public DatabaseClock() {
        super(StoredTimeBasis.UTC);
    }
}
