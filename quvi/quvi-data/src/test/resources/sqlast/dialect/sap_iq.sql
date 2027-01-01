-- SAP IQ (Sybase IQ 16.x) — SQL Anywhere 계열. quoted_identifier 기본 on: "…" 는 식별자다
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.
-- 아래는 벤더 문서 기반이다(실측 전). 고객 운영 SQL 코퍼스가 오면 그 줄이 여기 더해진다.

SELECT TOP 10 id FROM t
SELECT TOP 10 START AT 11 id FROM t ORDER BY id
SELECT DISTINCT TOP 5 dept FROM emp ORDER BY dept
SELECT TOP 10 * FROM emp ORDER BY sal DESC
SELECT "id", "Emp Name" FROM "emp"
SELECT [id], [order date] FROM [emp]
SELECT e."id" FROM dba."emp" e WHERE e."st" = 'A'
SELECT id FROM dba.emp WHERE nm LIKE 'A%'
SELECT CURRENT DATE, CURRENT TIMESTAMP, CURRENT TIME FROM dummy
SELECT CURRENT USER FROM dummy
SELECT TODAY(), NOW(), GETDATE() FROM dummy
SELECT DATEADD(dd, 1, dt), DATEDIFF(mm, a, b), DATEPART(yy, dt) FROM t
SELECT DATEFORMAT(dt, 'yyyy-mm-dd'), YEAR(dt), MONTH(dt) FROM t
SELECT CONVERT(VARCHAR(10), dt, 112) FROM t
SELECT CAST(amt AS NUMERIC(18, 2)), CAST(id AS VARCHAR(20)) FROM t
SELECT ISNULL(a, 0), IFNULL(b, 0, 1), COALESCE(c, 0) FROM t
SELECT nm || '-' || cd, nm + cd FROM t
SELECT SUBSTRING(nm, 1, 3), LEFT(nm, 2), CHAR_LENGTH(nm), LEN(nm) FROM t
SELECT LIST(nm, ',') FROM emp GROUP BY dept
SELECT dept, SUM(sal) FROM emp GROUP BY dept HAVING SUM(sal) > 1000 ORDER BY 2 DESC
SELECT dept, RANK() OVER (PARTITION BY dept ORDER BY sal DESC) FROM emp
SELECT id, SUM(amt) OVER (ORDER BY dt ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) FROM t
SELECT CASE WHEN st = 'A' THEN 1 ELSE 0 END AS flag FROM t
SELECT a.id, b.nm FROM a LEFT OUTER JOIN b ON a.id = b.id
SELECT a.id FROM a INNER JOIN b ON a.id = b.id WHERE b.dt BETWEEN '2026-01-01' AND '2026-12-31'
WITH s AS (SELECT dept, SUM(sal) AS tot FROM emp GROUP BY dept) SELECT * FROM s WHERE tot > 0
SELECT id FROM t1 UNION ALL SELECT id FROM t2 ORDER BY id
SELECT id FROM t1 EXCEPT SELECT id FROM t2
SELECT id FROM t WHERE id IN (SELECT id FROM u WHERE st = 'A')
SELECT id FROM t WHERE EXISTS (SELECT 1 FROM u WHERE u.id = t.id)
SELECT dept, sal FROM emp GROUP BY ROLLUP (dept, sal)
