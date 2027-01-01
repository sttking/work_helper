// web_quvi shared-js/sql-format.js 의 사본 — SQL pretty-printer 공통 wrapper.
// sql-formatter.min.js (window.sqlFormatter) 를 감싸 다음을 보장:
//   - 라이브러리 미로드/예외 시 원본 그대로 반환 (display fail-open)
//   - null/undefined 안전
// 함정: vendor 는 UMD 가 `this` 에 이름을 다는 꼴이라 module 로 import 하면 `this` 가 undefined 여서 터진다 — index.html 의
// classic `<script defer>` 로 싣는다(module 인 app.js 보다 앞).
(function () {
    // quvi `DbType` 이름 → sql-formatter language. 표에 없는 종류는 'sql' 이다.
    // 'sql' 은 `#` 주석(BigQuery·MySQL)이나 `[이름]`(MSSQL)에서 parse 를 포기해 원문이 그대로 선다.
    var LANGUAGES = {
        BIGQUERY: 'bigquery', POSTGRESQL: 'postgresql', MYSQL: 'mysql', MARIA: 'mariadb',
        MSSQL: 'transactsql', ORACLE: 'plsql', TIBERO: 'plsql', DB2: 'db2', REDSHIFT: 'redshift',
        SNOWFLAKE: 'snowflake', DATABRICKS: 'spark', SQLITE: 'sqlite'
    };

    function tryFormat(sql, language) {
        try {
            return sqlFormatter.format(sql, { language: language });
        } catch (_) {
            return null;
        }
    }

    /** @param dbType 그 SQL 이 도는 소스의 종류. 모르면 비운다 — 방언 formatter 가 거부해도 'sql' 로 한 번 더 한다. */
    function format(sql, dbType) {
        if (!sql) return sql || '';
        if (typeof sqlFormatter === 'undefined') return sql;
        // formatter 는 SOQL 을 모른다 — `2024-01-15` 를 뺄셈으로, `LAST_N_DAYS:30` 을 콜론 뒤에서 띄워 다른 문장을 보인다.
        if (String(dbType || '').toUpperCase() === 'SALESFORCE') return sql;
        var language = LANGUAGES[String(dbType || '').toUpperCase()];
        return (language && tryFormat(sql, language)) || tryFormat(sql, 'sql') || sql;
    }

    window.SqlFormat = { format };
})();
