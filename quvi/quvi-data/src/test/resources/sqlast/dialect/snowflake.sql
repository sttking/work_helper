-- Snowflake
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT * EXCLUDE (a) FROM t
SELECT * EXCLUDE (a, b) FROM t
SELECT * RENAME (a AS b) FROM t
SELECT a FROM t QUALIFY ROW_NUMBER() OVER (PARTITION BY a ORDER BY b) = 1
SELECT a::INT FROM t
SELECT IFF(a > 1, 'y', 'n') FROM t
SELECT v:field FROM t
SELECT v:field.sub FROM t
SELECT v:"odd field" FROM t
SELECT TRY_CAST(a AS INT) FROM t
SELECT * FROM t SAMPLE (10)
SELECT DATEADD('day', 1, d) FROM t
SELECT ARRAY_AGG(a) WITHIN GROUP (ORDER BY b) FROM t
SELECT LISTAGG(a, ',') WITHIN GROUP (ORDER BY b) FROM t
SELECT id FROM t1 MINUS SELECT id FROM t2
SELECT id FROM emp START WITH mgr IS NULL CONNECT BY PRIOR id = mgr
SELECT * FROM t, LATERAL FLATTEN(input => t.arr) f
SELECT $1 FROM t
SELECT OBJECT_CONSTRUCT('a', 1) AS o
SELECT a FROM t WHERE a NOT IN (SELECT b FROM u)
SELECT id FROM t WHERE nm COLLATE 'ko' = 'a' ORDER BY nm COLLATE 'ko' DESC
