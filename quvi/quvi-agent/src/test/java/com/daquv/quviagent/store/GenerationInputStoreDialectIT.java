package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — LLM 호출 입력의 차이 기록을 실제 DBMS 에 쓰고 전체로 되읽는다. {@link GenerationInputStoreTest} 의 시험을 그대로 실제
 * DBMS 에서 돌린다(복제 없음).
 */
@DialectDb
class GenerationInputStoreDialectIT extends GenerationInputStoreTest {
}
