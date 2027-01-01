-- SQLite — 부모 없는 전용 방언. 식별자 인용 셋(`…` · "…" · [ … ])을 모두 받는다.
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT `col` FROM `tbl`
SELECT [col] FROM [tbl]
SELECT "col" FROM t
SELECT T1.`Free Meal Count (K-12)` / T1.`Enrollment (K-12)` FROM frpm AS T1
SELECT id FROM t LIMIT 10
SELECT id FROM t LIMIT 5, 10
SELECT id FROM t LIMIT 10 OFFSET 5
SELECT id FROM t WHERE nm GLOB 'a*'
SELECT id FROM t WHERE nm NOT GLOB 'a*'
SELECT id FROM t WHERE nm REGEXP '^a'
SELECT a || b FROM t
SELECT IIF(a > 0, 'p', 'n') FROM t
SELECT STRFTIME('%Y', dt), DATE(dt, '+1 day'), JULIANDAY(dt) FROM t
SELECT CAST(a AS REAL), CAST(b AS INTEGER), CAST(c AS TEXT) FROM t
SELECT SUBSTR(nm, 1, 3), INSTR(nm, 'a') FROM t
SELECT GROUP_CONCAT(nm, ',') FROM t
SELECT CAST(COUNT(id) AS REAL) * 100 / COUNT(*) percent FROM t
SELECT ROW_NUMBER() OVER (ORDER BY id) FROM t
SELECT id FROM t1 EXCEPT SELECT id FROM t2
WITH x AS (SELECT 1 AS a) SELECT a FROM x
SELECT id FROM t WHERE nm COLLATE NOCASE = 'a' ORDER BY nm COLLATE NOCASE DESC
