-- Databricks Spark SQL
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT * FROM `catalog`.`schema`.`table`
SELECT a FROM t LATERAL VIEW explode(arr) e AS c
SELECT a FROM t LATERAL VIEW OUTER explode(arr) e AS c
SELECT CAST(a AS ARRAY<INT>) FROM t
SELECT CAST(a AS MAP<STRING, INT>) FROM t
SELECT transform(arr, x -> x + 1) FROM t
SELECT s.a.b FROM t AS s
SELECT a FROM t WHERE a <=> b
SELECT a FROM t QUALIFY ROW_NUMBER() OVER (ORDER BY a) = 1
SELECT * EXCEPT (a) FROM t
SELECT a FROM t DISTRIBUTE BY a
SELECT a FROM t CLUSTER BY a
SELECT a FROM t SORT BY a DESC
SELECT * FROM t TABLESAMPLE (10 PERCENT)
SELECT d + INTERVAL 1 DAY FROM t
SELECT SUM(x) FILTER (WHERE x > 1) FROM t
SELECT stack(2, 1, 2, 3, 4) AS (a, b)
SELECT a FROM t WHERE NOT a
SELECT map_keys(m), array_contains(arr, 1) FROM t
SELECT id FROM t1 UNION ALL SELECT id FROM t2
SELECT id FROM t WHERE nm COLLATE UTF8_LCASE = 'a' ORDER BY nm COLLATE UTF8_LCASE DESC
SELECT a DIV 2 FROM t
SELECT id FROM t WHERE nm RLIKE '^a' AND nm NOT RLIKE '^b'
