-- 기본 데이터. 표가 비어 있을 때만 넣는다(두 번 돌려도 중복되지 않는다). 날짜는 2026-11 ~ 2027-01 기준.
SET client_encoding = 'UTF8';

-- 프로젝트
INSERT INTO projects (code, name, status, owner, client, started_on, due_on, budget_krw, description)
SELECT * FROM (VALUES
    ('P-001', '나만의 비서 에이전트 구축',  'active',  '나', NULL,      DATE '2026-12-20', DATE '2027-01-31', 300000,
     'quvi 포크 위에 git 지식 검색·DB 질의·Canvas 보고서를 갖춘 개인 에이전트를 만든다.'),
    ('P-002', '업무 데이터 보고서 자동화',  'planned', '나', '데이터팀', DATE '2027-01-05', DATE '2027-02-28', 0,
     '주간·월간 업무 보고서를 에이전트가 자동으로 만들게 한다.'),
    ('P-003', '개인 학습',                 'active',  '나', NULL,      DATE '2026-11-01', NULL, 200000,
     '논문·강의·책으로 LLM 에이전트 설계를 공부한다.'),
    ('P-004', '사내 온보딩 문서 정리',      'on_hold', '나', '개발팀',   DATE '2026-11-15', DATE '2026-12-31', 0,
     '신규 입사자용 문서를 git 저장소로 모은다. 연말 일정으로 보류.')
) AS v(code, name, status, owner, client, started_on, due_on, budget_krw, description)
WHERE NOT EXISTS (SELECT 1 FROM projects);

-- 작업
INSERT INTO tasks (project_id, title, status, priority, assignee, due_on, estimate_hours, tags, created_at, started_at, completed_at)
SELECT p.project_id, v.title, v.status, v.priority, '나', v.due_on, v.estimate_hours, v.tags,
       v.created_at, v.started_at, v.completed_at
FROM (VALUES
    ('P-001', 'quvi 저장소 포크·로컬 빌드',              'done',   1, DATE '2026-12-22', 8.0,  'setup,java',      TIMESTAMPTZ '2026-12-20 09:00+09', TIMESTAMPTZ '2026-12-20 10:00+09', TIMESTAMPTZ '2026-12-22 18:00+09'),
    ('P-001', 'knowledge-mcp 서버 작성',                 'done',   1, DATE '2026-12-26', 12.0, 'python,mcp',      TIMESTAMPTZ '2026-12-23 09:00+09', TIMESTAMPTZ '2026-12-23 09:30+09', TIMESTAMPTZ '2026-12-26 17:00+09'),
    ('P-001', 'llm-bridge(가짜 Anthropic API) 작성',     'done',   2, DATE '2026-12-29', 6.0,  'python',          TIMESTAMPTZ '2026-12-27 09:00+09', TIMESTAMPTZ '2026-12-27 10:00+09', TIMESTAMPTZ '2026-12-29 16:00+09'),
    ('P-001', 'quvi-data 연동(JWT·컨텍스트 루트)',      'done',   1, DATE '2027-01-01', 6.0,  'java,auth',       TIMESTAMPTZ '2026-12-30 09:00+09', TIMESTAMPTZ '2026-12-30 09:00+09', TIMESTAMPTZ '2027-01-01 19:30+09'),
    ('P-001', 'Data Endpoint → Canvas 보고서 경로 검증', 'done',   1, DATE '2027-01-01', 4.0,  'report',          TIMESTAMPTZ '2026-12-31 09:00+09', TIMESTAMPTZ '2027-01-01 14:00+09', TIMESTAMPTZ '2027-01-01 19:45+09'),
    ('P-001', '내 업무 DB 스키마 설계·연결',            'doing',  1, DATE '2027-01-02', 4.0,  'db',              TIMESTAMPTZ '2027-01-01 20:00+09', TIMESTAMPTZ '2027-01-01 20:00+09', NULL),
    ('P-001', 'Docker Compose 개인 배포 파일',          'todo',   2, DATE '2027-01-10', 6.0,  'docker,deploy',   TIMESTAMPTZ '2027-01-01 20:00+09', NULL, NULL),
    ('P-001', '진짜 LLM API 키 등록·브리지 교체',       'todo',   2, DATE '2027-01-15', 1.0,  'llm',             TIMESTAMPTZ '2027-01-01 20:00+09', NULL, NULL),
    ('P-001', '트리거로 아침 브리핑 자동화',            'todo',   3, DATE '2027-01-20', 3.0,  'trigger',         TIMESTAMPTZ '2027-01-01 20:00+09', NULL, NULL),
    ('P-002', '주간 보고서 템플릿 정의',                'todo',   2, DATE '2027-01-12', 4.0,  'report,template', TIMESTAMPTZ '2027-01-01 20:00+09', NULL, NULL),
    ('P-002', '월간 지출 보고서 자동 생성',             'todo',   3, DATE '2027-02-05', 5.0,  'report,expense',  TIMESTAMPTZ '2027-01-01 20:00+09', NULL, NULL),
    ('P-003', 'MCP 스펙 읽기',                          'done',   3, DATE '2026-11-20', 4.0,  'study',           TIMESTAMPTZ '2026-11-10 09:00+09', TIMESTAMPTZ '2026-11-12 20:00+09', TIMESTAMPTZ '2026-11-19 22:00+09'),
    ('P-003', 'NL2SQL 논문 2편 정리',                    'doing',  3, DATE '2027-01-10', 6.0,  'study,paper',     TIMESTAMPTZ '2026-12-15 09:00+09', TIMESTAMPTZ '2026-12-18 21:00+09', NULL),
    ('P-003', 'Spring Boot 3 보안 변경점 정리',          'blocked',4, DATE '2026-12-28', 3.0,  'study,java',      TIMESTAMPTZ '2026-12-10 09:00+09', TIMESTAMPTZ '2026-12-12 21:00+09', NULL),
    ('P-004', '온보딩 문서 목차 초안',                  'review', 3, DATE '2026-12-15', 3.0,  'doc',             TIMESTAMPTZ '2026-11-15 09:00+09', TIMESTAMPTZ '2026-11-16 09:00+09', NULL),
    ('P-004', '개발 환경 설치 가이드 작성',             'todo',   4, DATE '2027-01-31', 5.0,  'doc',             TIMESTAMPTZ '2026-11-15 09:00+09', NULL, NULL)
) AS v(code, title, status, priority, due_on, estimate_hours, tags, created_at, started_at, completed_at)
JOIN projects p ON p.code = v.code
WHERE NOT EXISTS (SELECT 1 FROM tasks);

-- 업무 일지 (2026-12-20 ~ 2027-01-01)
INSERT INTO work_logs (work_date, project_id, task_id, hours, category, summary)
SELECT v.work_date, p.project_id, t.task_id, v.hours, v.category, v.summary
FROM (VALUES
    (DATE '2026-12-20', 'P-001', 'quvi 저장소 포크·로컬 빌드',              4.0, 'dev',     '저장소 통째로 받아 로컬 빌드 시도, JDK/Maven 설치'),
    (DATE '2026-12-21', 'P-001', 'quvi 저장소 포크·로컬 빌드',              3.0, 'dev',     'Windows 대소문자 충돌 파일 이름 변경, 프론트 빌드 우회'),
    (DATE '2026-12-22', 'P-001', 'quvi 저장소 포크·로컬 빌드',              2.5, 'ops',     '메모리 줄여 세 서비스 기동 확인'),
    (DATE '2026-12-22', 'P-003', 'NL2SQL 논문 2편 정리',                    1.5, 'study',   '논문 1편 읽기'),
    (DATE '2026-12-23', 'P-001', 'knowledge-mcp 서버 작성',                 5.0, 'dev',     'MCP 서버 뼈대, list_repos/search'),
    (DATE '2026-12-24', 'P-001', 'knowledge-mcp 서버 작성',                 4.0, 'dev',     'read_file/git_log/sync, repos.json'),
    (DATE '2026-12-26', 'P-001', 'knowledge-mcp 서버 작성',                 3.0, 'review',  '루프백 등록 허용 코드 검토'),
    (DATE '2026-12-27', 'P-001', 'llm-bridge(가짜 Anthropic API) 작성',     4.0, 'dev',     '요청 큐·reply CLI'),
    (DATE '2026-12-28', 'P-003', 'Spring Boot 3 보안 변경점 정리',          1.0, 'study',   '자료 부족으로 보류'),
    (DATE '2026-12-29', 'P-001', 'llm-bridge(가짜 Anthropic API) 작성',     2.0, 'dev',     '연결 테스트·토큰 표본 자동 응답'),
    (DATE '2026-12-30', 'P-001', 'quvi-data 연동(JWT·컨텍스트 루트)',      4.0, 'dev',     'JWT 신뢰 설정, /v3 → / 루트'),
    (DATE '2026-12-31', 'P-001', 'quvi-data 연동(JWT·컨텍스트 루트)',      2.0, 'ops',     '첫 Universe·테이블 들여오기 스크립트'),
    (DATE '2027-01-01', 'P-001', 'Data Endpoint → Canvas 보고서 경로 검증', 4.0, 'dev',     'WriteFile endpoints 버그 수정, 보고서 생성 확인'),
    (DATE '2027-01-01', 'P-001', '내 업무 DB 스키마 설계·연결',            2.0, 'dev',     'Tailscale DB 연결, 스키마 설계'),
    (DATE '2027-01-01', 'P-001', NULL,                                       1.0, 'doc',     'SETUP.md·README 정리')
) AS v(work_date, code, task_title, hours, category, summary)
JOIN projects p ON p.code = v.code
LEFT JOIN tasks t ON t.title = v.task_title AND t.project_id = p.project_id
WHERE NOT EXISTS (SELECT 1 FROM work_logs);

-- 회의
INSERT INTO meetings (held_at, duration_min, title, project_id, attendees, summary, decisions, action_items)
SELECT v.held_at, v.duration_min, v.title, p.project_id, v.attendees, v.summary, v.decisions, v.action_items
FROM (VALUES
    (TIMESTAMPTZ '2026-12-19 15:00+09', 60, '개인 에이전트 범위 정하기', 'P-001', '나',
     'quvi 를 바탕으로 개인 비서 에이전트를 만들기로 함. 권한·시맨틱 레이어는 뺀다.',
     'git 지식 검색 + DB 질의 + Canvas 보고서 세 가지를 핵심으로 한다. LLM 은 브리지로 시작한다.',
     '나: 12/22 까지 로컬 빌드'),
    (TIMESTAMPTZ '2026-12-27 10:00+09', 30, '온보딩 문서 진행 점검', 'P-004', '나, 김동료',
     '연말 일정으로 문서 작업이 멈춤.', '1월 둘째 주까지 보류.', '김동료: 기존 문서 링크 모아 전달'),
    (TIMESTAMPTZ '2027-01-01 20:30+09', 20, '업무 DB 설계', 'P-001', '나',
     '프로젝트·작업·일지·회의·연락처·지출·지표·보고서 대장 8개 표로 시작.',
     '읽기 전용 계정으로 에이전트가 붙는다. 뷰 3개로 보고서 질의를 단순화한다.', '나: 1/2 테이블 들여오기 확인')
) AS v(held_at, duration_min, title, code, attendees, summary, decisions, action_items)
JOIN projects p ON p.code = v.code
WHERE NOT EXISTS (SELECT 1 FROM meetings);

-- 연락처 (예시 — 실제 사람으로 바꿔 쓴다)
INSERT INTO contacts (name, organization, role, email, phone, relation, memo)
SELECT * FROM (VALUES
    ('김동료', '개발팀',   '백엔드 개발자', NULL, NULL, 'colleague', '온보딩 문서 같이 정리'),
    ('이팀장', '데이터팀', '팀장',          NULL, NULL, 'client',    '주간 보고서 자동화 의뢰'),
    ('박멘토', NULL,       '시니어 엔지니어', NULL, NULL, 'mentor',  '에이전트 설계 조언')
) AS v(name, organization, role, email, phone, relation, memo)
WHERE NOT EXISTS (SELECT 1 FROM contacts);

-- 지출 (2026-11 ~ 2027-01)
INSERT INTO expenses (spent_on, category, amount_krw, vendor, project_id, payment, memo)
SELECT v.spent_on, v.category, v.amount_krw, v.vendor, p.project_id, v.payment, v.memo
FROM (VALUES
    (DATE '2026-11-03', 'book',     38000,  '온라인 서점',   'P-003', 'card',    'LLM 에이전트 설계 책'),
    (DATE '2026-11-05', 'software', 22000,  'IDE 구독',      NULL,    'card',    '월 구독'),
    (DATE '2026-11-18', 'course',   59000,  '온라인 강의',   'P-003', 'card',    'Spring Security 강의'),
    (DATE '2026-11-25', 'meal',     18000,  '카페',          'P-004', 'cash',    '김동료와 문서 회의'),
    (DATE '2026-12-05', 'software', 22000,  'IDE 구독',      NULL,    'card',    '월 구독'),
    (DATE '2026-12-10', 'cloud',    15000,  '클라우드 VM',   'P-001', 'card',    '테스트 서버 1개월'),
    (DATE '2026-12-14', 'hardware', 89000,  '전자상가',      'P-001', 'card',    'RAM 16GB 증설'),
    (DATE '2026-12-20', 'book',     45000,  '온라인 서점',   'P-003', 'card',    'PostgreSQL 실무 책'),
    (DATE '2026-12-27', 'meal',     12000,  '카페',          'P-004', 'cash',    '진행 점검 회의'),
    (DATE '2027-01-01', 'software', 22000,  'IDE 구독',      NULL,    'card',    '월 구독'),
    (DATE '2027-01-01', 'cloud',    15000,  '클라우드 VM',   'P-001', 'card',    '테스트 서버 1개월')
) AS v(spent_on, category, amount_krw, vendor, code, payment, memo)
LEFT JOIN projects p ON p.code = v.code
WHERE NOT EXISTS (SELECT 1 FROM expenses);

-- 지표: 2026-12-01 ~ 2027-01-01 의 커밋 수와 집중 시간 (주말은 낮게)
INSERT INTO metrics (metric_date, metric, value, unit, project_id, note)
SELECT d::date, m.metric,
       CASE m.metric
            WHEN 'commits'     THEN CASE WHEN EXTRACT(ISODOW FROM d) >= 6 THEN (random() * 2)::int ELSE 3 + (random() * 6)::int END
            WHEN 'focus_hours' THEN CASE WHEN EXTRACT(ISODOW FROM d) >= 6 THEN round((random() * 2)::numeric, 1) ELSE round((3 + random() * 3)::numeric, 1) END
       END,
       CASE m.metric WHEN 'commits' THEN 'count' ELSE 'hours' END,
       (SELECT project_id FROM projects WHERE code = 'P-001'),
       NULL
FROM generate_series(DATE '2026-12-01', DATE '2027-01-01', INTERVAL '1 day') d
CROSS JOIN (VALUES ('commits'), ('focus_hours')) AS m(metric)
WHERE NOT EXISTS (SELECT 1 FROM metrics);

-- 보고서 대장: 오늘 만든 보고서 두 건
INSERT INTO reports (name, kind, period_start, period_end, project_id, file_name, summary)
SELECT v.name, v.kind, v.period_start, v.period_end, p.project_id, v.file_name, v.summary
FROM (VALUES
    ('폴더별 파일 수 (work_helper)',  'adhoc',   NULL, NULL, 'P-001', 'work_helper-files-by-folder.html', 'git 저장소 지식으로 만든 첫 Canvas 보고서'),
    ('지역별·월별 주문 금액 (sample)', 'adhoc',  DATE '2026-10-01', DATE '2026-12-31', 'P-001', 'sales-by-region-and-month.html', 'Data Endpoint 두 개를 끼운 첫 데이터 보고서')
) AS v(name, kind, period_start, period_end, code, file_name, summary)
JOIN projects p ON p.code = v.code
WHERE NOT EXISTS (SELECT 1 FROM reports);
