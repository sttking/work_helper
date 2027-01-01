-- Trino/Presto/Athena 후보 코퍼스 — 벤더 문서 기반, 실측 아님. sqlglot 에는 trino 가 있으나 우리 토큰이 없어 postgres/duckdb 로 잰다.
SELECT id FROM t LIMIT 10
SELECT id FROM t OFFSET 5 LIMIT 10
SELECT id FROM t FETCH FIRST 10 ROWS ONLY
SELECT id FROM catalog.schema.t
SELECT "col" FROM t
SELECT CAST(a AS VARCHAR), CAST(b AS DOUBLE), CAST(c AS ROW(x INTEGER, y VARCHAR)) FROM t
SELECT TRY_CAST(a AS INTEGER), TRY(a / b) FROM t
SELECT ARRAY[1, 2, 3], MAP(ARRAY['k'], ARRAY[1]) FROM t
SELECT arr[1], m['k'] FROM t
SELECT transform(arr, x -> x + 1), filter(arr, x -> x > 0) FROM t
SELECT * FROM t CROSS JOIN UNNEST(arr) AS u(x)
SELECT * FROM t CROSS JOIN UNNEST(arr) WITH ORDINALITY AS u(x, n)
SELECT date_trunc('month', dt), date_add('day', 1, dt), date_diff('day', a, b) FROM t
SELECT current_date, current_timestamp, localtimestamp FROM t
SELECT TIMESTAMP '2026-01-01 00:00:00', DATE '2026-01-01', INTERVAL '1' DAY FROM t
SELECT approx_distinct(id), approx_percentile(x, 0.5), array_agg(nm ORDER BY nm) FROM t
SELECT id FROM t WHERE nm LIKE 'a%' ESCAPE '\'
SELECT id FROM t WHERE regexp_like(nm, '^a')
SELECT id FROM t TABLESAMPLE BERNOULLI (10)
SELECT id FROM t GROUP BY GROUPING SETS ((id), ())
SELECT id, ROW_NUMBER() OVER (PARTITION BY a ORDER BY b) FROM t
SELECT id FROM t WHERE a IS DISTINCT FROM b
SELECT * FROM t1 LEFT JOIN t2 ON t1.id = t2.id
SELECT id FROM t1 UNION ALL SELECT id FROM t2 ORDER BY id
SELECT id FROM t WHERE dt AT TIME ZONE 'UTC' > TIMESTAMP '2026-01-01 00:00:00 UTC'
