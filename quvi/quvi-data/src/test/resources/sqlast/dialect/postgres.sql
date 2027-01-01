-- PostgreSQL — Redshift 가 이 방언으로 근사된다
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.

SELECT a::INT FROM t
SELECT DISTINCT ON (a) a, b FROM t ORDER BY a, b
SELECT id FROM t WHERE nm ILIKE '%a%'
SELECT id FROM t WHERE nm ~ '^a'
SELECT id FROM t WHERE nm ~* '^a'
SELECT j->'a', j->>'a', j#>>'{a,b}' FROM t
SELECT string_agg(nm, ',' ORDER BY nm) FROM t
SELECT xs[1:3] FROM t
SELECT ARRAY[1, 2, 3]
SELECT id FROM t WHERE (a, b) OVERLAPS (c, d)
SELECT a FROM t WHERE a = ANY(ARRAY[1, 2])
SELECT NOW() AT TIME ZONE 'UTC'
SELECT id FROM t ORDER BY a NULLS LAST
SELECT id FROM ONLY t
SELECT id FROM t TABLESAMPLE SYSTEM (10)
SELECT COALESCE(a, b) FILTER (WHERE a IS NOT NULL) FROM t
SELECT id FROM t FOR UPDATE SKIP LOCKED
SELECT to_char(dt, 'YYYY-MM-DD') FROM t
SELECT * FROM jsonb_each(j)
SELECT a IS DISTINCT FROM b FROM t
SELECT public.fn(id) FROM t
SELECT id FROM t WHERE nm COLLATE "ko-x-icu" = 'a' ORDER BY nm COLLATE "ko-x-icu" DESC
