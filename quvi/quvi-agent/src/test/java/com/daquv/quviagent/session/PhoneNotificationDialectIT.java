package com.daquv.quviagent.session;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 휴대폰을 등록하고, 여러 인스턴스 가운데 하나만 알리게 하는 저장이 실제 DBMS 에서도 같다. {@link PhoneNotificationTest} 의 시험을
 * 그대로 실제 DBMS 에서 돌린다(복제 없음).
 *
 * Rule: MOB-C7
 */
@DialectDb
class PhoneNotificationDialectIT extends PhoneNotificationTest {

    // MySQL 의 TIMESTAMP 칸은 초로 반올림한다 — 방금 온 것이 지금보다 뒤에 설 수 있고, 같은 초에 온 둘은 가를 수 없다.
    @Override
    void settle() throws InterruptedException {
        Thread.sleep(1_100);
    }
}
