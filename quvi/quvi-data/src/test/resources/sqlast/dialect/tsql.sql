-- Microsoft SQL Server
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT TOP 10 id FROM t
SELECT TOP (10) id FROM t
SELECT TOP 10 PERCENT id FROM t ORDER BY id
SELECT TOP 10 WITH TIES id FROM t ORDER BY id
SELECT [order id] FROM [dbo].[my table]
SELECT * FROM t CROSS APPLY (SELECT 1 AS x) d
SELECT * FROM t OUTER APPLY (SELECT 1 AS x) d
SELECT id FROM t WITH (NOLOCK)
SELECT ISNULL(a, 0) FROM t
SELECT GETDATE(), SYSDATETIME()
SELECT CONVERT(VARCHAR(10), dt, 120) FROM t
SELECT DATEADD(DAY, 1, dt), DATEDIFF(MONTH, a, b) FROM t
SELECT IIF(a > 1, 'y', 'n') FROM t
SELECT STRING_AGG(nm, ',') WITHIN GROUP (ORDER BY nm) FROM t
SELECT id FROM t ORDER BY id OFFSET 10 ROWS FETCH NEXT 20 ROWS ONLY
SELECT a + 'x' FROM t
SELECT N'유니코드' AS s
SELECT * FROM #tmp
SELECT @v AS v
SELECT * FROM t PIVOT (SUM(x) FOR y IN ([a], [b])) AS p
SELECT LEN(nm), CHARINDEX('a', nm) FROM t
SELECT CAST(a AS NVARCHAR(MAX)) FROM t
SELECT id FROM t GROUP BY id HAVING COUNT(*) > 1 ORDER BY id DESC
SELECT * FROM t1 FULL OUTER JOIN t2 ON t1.id = t2.id
SELECT DISTINCT TOP 5 id FROM t
SELECT dbo.udf_fn(id) FROM t
SELECT id FROM t WHERE nm COLLATE Korean_Wansung_CI_AS = 'a' ORDER BY nm COLLATE Korean_Wansung_CI_AS DESC
