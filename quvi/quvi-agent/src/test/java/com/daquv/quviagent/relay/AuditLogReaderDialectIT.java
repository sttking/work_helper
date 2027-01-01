package com.daquv.quviagent.relay;

import com.daquv.quviagent.db.DialectDb;

/** {@link AuditLogReaderTest} 를 PostgreSQL·MySQL·Oracle·MSSQL 에 그대로 돌린다 — 거르기 조합이 DBMS 마다 같은 줄을 돌려주는지. */
@DialectDb
class AuditLogReaderDialectIT extends AuditLogReaderTest {
}
