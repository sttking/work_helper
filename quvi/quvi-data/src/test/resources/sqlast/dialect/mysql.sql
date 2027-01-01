-- MySQL — MariaDB 가 같은 방언으로 붙는다
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT id FROM t LIMIT 10, 20
SELECT IFNULL(a, 0) FROM t
SELECT DATE_FORMAT(dt, '%Y-%m-%d') FROM t
SELECT GROUP_CONCAT(nm ORDER BY nm SEPARATOR ',') FROM t
SELECT STRAIGHT_JOIN a.id FROM a JOIN b ON a.id = b.id
SELECT id FROM t WHERE nm REGEXP '^a'
SELECT id FROM t WHERE nm RLIKE '^a'
SELECT DATE_ADD(dt, INTERVAL 1 DAY) FROM t
SELECT dt + INTERVAL 1 MONTH FROM t
SELECT SQL_CALC_FOUND_ROWS id FROM t
SELECT id FROM t USE INDEX (idx_t_id)
SELECT IF(a > 1, 'y', 'n') FROM t
SELECT id FROM t WHERE a <=> b
SELECT CONVERT(a USING utf8) FROM t
SELECT id FROM t ORDER BY id LIMIT 5 OFFSET 10
SELECT JSON_EXTRACT(j, '$.a') FROM t
SELECT j->>'$.a' FROM t
SELECT CAST(a AS UNSIGNED) FROM t
SELECT id FROM t1 UNION ALL SELECT id FROM t2 ORDER BY id
SELECT COUNT(*) FROM t GROUP BY a WITH ROLLUP
SELECT `My Fn`(id) FROM t
SELECT id FROM t WHERE nm COLLATE utf8mb4_bin = 'a' ORDER BY nm COLLATE utf8mb4_bin DESC
SELECT SUM(a) DIV 2 FROM t
SELECT a div (b + 1) FROM t
SELECT a MOD 2, MOD(a, 2), a % 2 FROM t
SELECT id FROM t WHERE a = 1 XOR b = 2
SELECT id FROM t WHERE a = 1 && b = 2 AND c = 3
