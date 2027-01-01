-- DuckDB
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT * EXCLUDE (a) FROM t
SELECT * REPLACE (a + 1 AS a) FROM t
SELECT l[1:3] FROM t
SELECT s.field FROM t AS s
SELECT s['field'] FROM t
SELECT a FROM t GROUP BY ALL
SELECT a FROM t ORDER BY ALL
SELECT a FROM t QUALIFY ROW_NUMBER() OVER (ORDER BY a) = 1
SELECT a::INT FROM t
SELECT list_transform(l, x -> x + 1) FROM t
SELECT * FROM t TABLESAMPLE 10 PERCENT
SELECT * FROM range(10)
SELECT [1, 2, 3] AS l
SELECT {'a': 1, 'b': 2} AS s
SELECT a FROM t WHERE a SIMILAR TO 'x%'
SELECT j->>'$.a' FROM t
SELECT ANY_VALUE(a) FROM t
SELECT id FROM t1 EXCEPT SELECT id FROM t2
SELECT * FROM read_csv_auto('f.csv')
SELECT a FROM t UNION BY NAME SELECT b FROM u
SELECT id FROM t WHERE nm COLLATE NOCASE = 'a' ORDER BY nm COLLATE NOCASE DESC
