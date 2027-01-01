-- ClickHouse — 부모를 두지 않는다. postgres·mysql·duckdb 를 실측했으나 어느 쪽도 고유 문법의
-- 절반을 못 읽었고, 읽는 쪽이 조용히 틀렸다(duckdb 는 ARRAY JOIN 을 크로스 조인으로).
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT "col" FROM t
SELECT * FROM events FINAL
SELECT * FROM numbers(10)
SELECT AVG(amount) FROM orders GROUP BY user_id HAVING COUNT(*) > 5
SELECT CASE WHEN amount > 100 THEN 'high' ELSE 'low' END AS band, COUNT(*) FROM orders GROUP BY band
SELECT CAST(a AS Nullable(String)), toInt32(b) FROM t
SELECT CAST(amount AS Int64) FROM orders
SELECT COALESCE(name, 'unknown') FROM users
SELECT COUNT(*) FROM events
SELECT COUNT(*) FROM events FINAL WHERE dt > '2026-01-01'
SELECT COUNT(*) FROM events GROUP BY user_id WITH TOTALS
SELECT COUNT(*) FROM events SAMPLE 0.1
SELECT COUNT(*) FROM events SAMPLE 1000
SELECT COUNT(*) FROM events SETTINGS max_threads = 4
SELECT COUNT(DISTINCT user_id) FROM events
SELECT MIN(dt), MAX(dt) FROM events
SELECT SUM(amount) AS total FROM orders WHERE dt >= '2026-01-01' AND dt < '2026-09-01'
SELECT `col` FROM `tbl`
SELECT a.id FROM events AS a GLOBAL JOIN users AS u ON a.user_id = u.id
SELECT a.user_id FROM events AS a INNER JOIN orders AS b ON a.user_id = b.user_id GROUP BY a.user_id
SELECT a::UInt64 FROM t
SELECT argMax(name, dt) FROM users
SELECT arrayJoin(tags) FROM events
SELECT arrayMap(x -> x + 1, arr) FROM t
SELECT attrs['key'] FROM events
SELECT count(), uniq(id), quantile(0.5)(x), countIf(a > 1) FROM t
SELECT countIf(user_id > 0) FROM events
SELECT country, COUNT(*) FROM users GROUP BY country ORDER BY 2 DESC
SELECT dt + INTERVAL 1 DAY FROM events
SELECT groupArray(user_id) FROM events
SELECT id FROM cluster('c', db.t)
SELECT id FROM orders UNION ALL SELECT id FROM archived_orders
SELECT id FROM orders WHERE user_id IN (SELECT id FROM users WHERE country = 'KR')
SELECT id FROM t ARRAY JOIN arr AS x
SELECT id FROM t FINAL
SELECT id FROM t GROUP BY id WITH ROLLUP
SELECT id FROM t GROUP BY id WITH TOTALS
SELECT id FROM t LIMIT 10
SELECT id FROM t LIMIT 5, 10
SELECT id FROM t ORDER BY id LIMIT 2 BY grp
SELECT id FROM t PREWHERE a > 1 WHERE b < 2
SELECT id FROM t SAMPLE 0.1
SELECT id FROM t SETTINGS max_threads = 4
SELECT id FROM t WHERE dt >= now() - INTERVAL 1 DAY
SELECT id FROM t WHERE match(nm, '^a')
SELECT id FROM t WHERE nm ILIKE '%a%'
SELECT id FROM t1 ANY LEFT JOIN t2 USING (id)
SELECT id FROM t1 ASOF JOIN t2 ON t1.id = t2.id AND t1.dt >= t2.dt
SELECT id FROM t1 GLOBAL JOIN t2 ON t1.id = t2.id
SELECT id FROM users WHERE country = 'KR' FORMAT JSON
SELECT id FROM users WHERE name LIKE '%kim%'
SELECT id, amount FROM orders ORDER BY amount DESC LIMIT 20 OFFSET 40
SELECT id::String FROM orders
SELECT if(amount > 100, 'high', 'low') FROM orders
SELECT multiIf(amount > 100, 'high', amount > 10, 'mid', 'low') FROM orders
SELECT o.id FROM orders AS o LEFT JOIN users AS u ON o.user_id = u.id WHERE u.id IS NULL
SELECT o.id, u.name FROM orders AS o JOIN users AS u ON o.user_id = u.id
SELECT quantile(0.5)(amount) FROM orders
SELECT quantiles(0.5, 0.9)(amount) FROM orders
SELECT sumIf(amount, amount > 100) FROM orders
SELECT tags[1] FROM events
SELECT toDate(dt), toStartOfMonth(dt), now(), today() FROM t
SELECT toDate(dt), toYYYYMM(dt) FROM events
SELECT toStartOfMonth(dt) AS m, COUNT(*) FROM events GROUP BY m
SELECT toString(id) || '-' || toString(user_id) FROM orders
SELECT tuple(1, 'a'), [1, 2, 3], map('k', 1) FROM t
SELECT tuple(a, b).1 FROM t
SELECT uniqExact(user_id) FROM events
SELECT user_id FROM cluster('c', 'db', 'events')
SELECT user_id FROM events LIMIT 10 SETTINGS max_block_size = 100
SELECT user_id FROM events ORDER BY dt LIMIT 2, 3 BY user_id
SELECT user_id FROM events PREWHERE dt > '2026-01-01' WHERE amount > 10
SELECT user_id FROM events WHERE user_id GLOBAL IN (SELECT id FROM users)
SELECT user_id, COUNT(*) AS cnt FROM events GROUP BY user_id ORDER BY cnt DESC LIMIT 10
SELECT user_id, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY dt DESC) AS rn FROM orders
SELECT user_id, SUM(amount) OVER (PARTITION BY user_id ORDER BY dt) AS running FROM orders
SELECT user_id, dt FROM events ORDER BY dt DESC LIMIT 1 BY user_id
SELECT user_id, tag FROM events ARRAY JOIN tags AS tag
SELECT user_id, tag FROM events LEFT ARRAY JOIN tags AS tag
WITH recent AS (SELECT * FROM orders WHERE dt > '2026-08-01') SELECT COUNT(*) FROM recent
