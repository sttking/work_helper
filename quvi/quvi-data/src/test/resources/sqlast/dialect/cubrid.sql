-- CUBRID — 부모 없는 전용 방언. MySQL 문법과 Oracle 표면이 한 서버에 같이 있다.
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT id FROM t LIMIT 10
SELECT id FROM t LIMIT 5, 10
SELECT id FROM t WHERE ROWNUM <= 10
SELECT `col` FROM `tbl`
SELECT [col] FROM [tbl]
SELECT "col" FROM t
SELECT SYSDATE, SYSDATETIME, CURRENT_DATE FROM db_root
SELECT NVL(a, 0), IFNULL(a, 0), DECODE(a, 1, 'x', 'y') FROM t
SELECT TO_CHAR(dt, 'YYYY-MM-DD'), DATE_FORMAT(dt, '%Y-%m-%d') FROM t
SELECT a || b, CONCAT(a, b) FROM t
SELECT id FROM t START WITH pid IS NULL CONNECT BY PRIOR id = pid
SELECT LEVEL, id FROM t CONNECT BY PRIOR id = pid
SELECT id FROM t WHERE nm REGEXP '^a'
SELECT id FROM t WHERE nm RLIKE '^a'
SELECT GROUP_CONCAT(nm ORDER BY nm SEPARATOR ',') FROM t
SELECT id FROM t USE INDEX (idx_t_id)
SELECT /*+ RECOMPILE */ id FROM t
SELECT id FROM t FOR UPDATE
SELECT ROW_NUMBER() OVER (ORDER BY id) FROM t
SELECT CAST(a AS VARCHAR(10)), CAST(b AS NUMERIC(10, 2)) FROM t
SELECT id FROM t1 UNION ALL SELECT id FROM t2 ORDER BY 1
SELECT DATE_ADD(dt, INTERVAL 1 DAY), ADDDATE(dt, 1) FROM t
SELECT id FROM t WHERE a <=> b
SELECT id FROM t1 MINUS SELECT id FROM t2
SELECT * FROM t WHERE id IN (1, 2, 3) AND nm LIKE 'a%'
SELECT CONNECT_BY_ROOT nm FROM t CONNECT BY PRIOR id = pid
SELECT id FROM t CONNECT BY NOCYCLE PRIOR id = pid ORDER SIBLINGS BY id
