package com.daquv.quviagent.session;

import org.springframework.context.annotation.Import;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 기다리는 것을 적고 읽고 전하는 질의가 실제 DBMS 에서도 같은 줄을 낸다. {@link SessionWaitsTest} 의 시험을 그대로 실제
 * DBMS 에서 돌린다(복제 없음).
 *
 * Rule: SWT-I4
 */
@DialectDb
@Import(SessionWaitsTest.Beans.class) // 부모 안의 @TestConfiguration 은 하위 클래스가 스스로 찾지 않는다
class SessionWaitsDialectIT extends SessionWaitsTest {
}
