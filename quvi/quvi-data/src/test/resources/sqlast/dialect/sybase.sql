-- Sybase ASE (SAP Adaptive Server Enterprise) — quoted_identifier off 가정: "…" 는 문자열이다
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.
-- 아래는 ADR 0115 실측(2026-08-25)의 실패 목록에서 왔다. 고객 운영 SQL 코퍼스가 오면 그 줄이 여기 더해진다.

SELECT TOP 10 id FROM t
SELECT a.id, b.nm FROM a, b WHERE a.id *= b.id
SELECT a.id, b.nm FROM a, b WHERE a.id =* b.id
SELECT a.id FROM a, b WHERE a.id *= b.id AND b.st = 'A'
SELECT id FROM emp HOLDLOCK
SELECT id FROM emp e HOLDLOCK
SELECT id FROM emp NOHOLDLOCK
SELECT id FROM emp READPAST
SELECT id FROM emp SHARED
SELECT id FROM emp PARALLEL 2
SELECT id FROM emp (INDEX idx_emp_id)
SELECT id FROM emp (idx_emp_id)
SELECT id FROM emp e (INDEX idx_emp_id PREFETCH 16 LRU) HOLDLOCK WHERE id > 1
SELECT a FROM (SELECT 1 AS x) d (a)
SELECT id FROM emp AT ISOLATION READ UNCOMMITTED
SELECT id FROM emp AT ISOLATION REPEATABLE READ
SELECT id FROM emp AT ISOLATION SERIALIZABLE
SELECT id FROM emp AT ISOLATION 0
SELECT id FROM emp FOR READ ONLY
SELECT id FROM emp FOR UPDATE OF nm, sal
SELECT id FROM emp FOR BROWSE
SELECT id FROM emp HOLDLOCK WHERE id > 1 FOR READ ONLY AT ISOLATION 1 FOR BROWSE
SELECT id FROM emp ORDER BY id PLAN '(i_scan idx_emp_id emp)'
SELECT id FROM emp PLAN "(t_scan emp)"
SELECT dept, sal FROM emp ORDER BY dept COMPUTE SUM(sal) BY dept
SELECT dept, sal FROM emp ORDER BY dept COMPUTE SUM(sal), AVG(sal)
SELECT dept, sal FROM emp ORDER BY dept COMPUTE SUM(sal) BY dept COMPUTE SUM(sal)
SELECT nm = emp_name, sal FROM emp
SELECT "literal" FROM t
SELECT emp_name AS "Name" FROM emp
SELECT GETDATE(), ISNULL(a, 0) FROM t
SELECT CONVERT(VARCHAR(10), dt, 112) FROM t
SELECT DATEADD(dd, 1, dt), DATEDIFF(mm, a, b) FROM t
SELECT @@spid, a + 'x' FROM #tmp
SELECT CHARINDEX('a', nm), STR_REPLACE(nm, 'a', 'b') FROM t
SELECT * FROM t1 LEFT OUTER JOIN t2 ON t1.id = t2.id
SELECT id FROM t1 UNION ALL SELECT id FROM t2 ORDER BY id
SELECT id FROM t GROUP BY id HAVING COUNT(*) > 1 ORDER BY id DESC
