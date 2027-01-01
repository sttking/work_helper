package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 도구 화면이 그릴 결과를 실제 DBMS 에 두고 읽고 지운다. {@link ToolResultStoreTest} 의 시험을 그대로 실제 DBMS 에서
 * 돌린다(복제 없음).
 */
@DialectDb
class ToolResultStoreDialectIT extends ToolResultStoreTest {
}
