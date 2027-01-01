package com.daquv.quviagent.relay;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 확인 대기가 실제 DBMS 에서 한 번만 결정되고 만료는 DB 시각이 정한다. {@link DbConfirmationBrokerTest} 의 시험을 그대로 실제 DBMS 에서 돌린다(복제
 * 없음).
 *
 * Rule: MDV-C5
 */
@DialectDb
class DbConfirmationBrokerDialectIT extends DbConfirmationBrokerTest {
}
