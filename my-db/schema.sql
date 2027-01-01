-- 나만의 비서 에이전트가 질문·보고서에 쓰는 업무 DB (PostgreSQL, database "my", schema public).
-- 적용: my_admin 으로  psql -f schema.sql  → seed.sql.  몇 번을 다시 돌려도 같은 결과가 되게 썼다(IF NOT EXISTS / OR REPLACE).
-- 표·열 주석은 quvi-data 가 Semantic Layer 로 들여올 때 읽어 LLM 에게 설명이 된다 — 영어 이름, 한국어 설명.

SET client_encoding = 'UTF8';

-- ───────────────────────────── 프로젝트 ─────────────────────────────
CREATE TABLE IF NOT EXISTS projects (
    project_id   BIGSERIAL PRIMARY KEY,
    code         VARCHAR(20)  NOT NULL UNIQUE,
    name         VARCHAR(200) NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'active'
                 CHECK (status IN ('planned', 'active', 'on_hold', 'done', 'cancelled')),
    owner        VARCHAR(100),
    client       VARCHAR(100),
    started_on   DATE,
    due_on       DATE,
    budget_krw   NUMERIC(14, 0),
    description  TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE  projects              IS '내가 맡은 프로젝트(업무 단위). 작업·회의·공수·지출이 모두 이 표를 가리킨다.';
COMMENT ON COLUMN projects.code         IS '프로젝트 코드 (예: P-001)';
COMMENT ON COLUMN projects.status       IS 'planned(계획) · active(진행) · on_hold(보류) · done(완료) · cancelled(취소)';
COMMENT ON COLUMN projects.owner        IS '담당자 이름';
COMMENT ON COLUMN projects.client       IS '의뢰한 조직 또는 팀 (개인 프로젝트면 비움)';
COMMENT ON COLUMN projects.started_on   IS '시작일';
COMMENT ON COLUMN projects.due_on       IS '목표 완료일';
COMMENT ON COLUMN projects.budget_krw   IS '예산 (원)';

-- ───────────────────────────── 작업(할 일) ─────────────────────────────
CREATE TABLE IF NOT EXISTS tasks (
    task_id         BIGSERIAL PRIMARY KEY,
    project_id      BIGINT REFERENCES projects (project_id),
    title           VARCHAR(300) NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'todo'
                    CHECK (status IN ('todo', 'doing', 'blocked', 'review', 'done', 'cancelled')),
    priority        SMALLINT     NOT NULL DEFAULT 3 CHECK (priority BETWEEN 1 AND 5),
    assignee        VARCHAR(100),
    due_on          DATE,
    estimate_hours  NUMERIC(6, 2),
    tags            VARCHAR(300),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at      TIMESTAMPTZ,
    completed_at    TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS ix_tasks_project ON tasks (project_id);
CREATE INDEX IF NOT EXISTS ix_tasks_status  ON tasks (status);
COMMENT ON TABLE  tasks                IS '할 일·작업 항목. 프로젝트에 속하며 상태와 우선순위, 마감일을 가진다.';
COMMENT ON COLUMN tasks.status         IS 'todo(대기) · doing(진행) · blocked(막힘) · review(검토) · done(완료) · cancelled(취소)';
COMMENT ON COLUMN tasks.priority       IS '우선순위 1(가장 높음) ~ 5(가장 낮음)';
COMMENT ON COLUMN tasks.due_on         IS '마감일';
COMMENT ON COLUMN tasks.estimate_hours IS '예상 공수 (시간)';
COMMENT ON COLUMN tasks.tags           IS '쉼표로 구분한 태그 (예: backend,urgent)';
COMMENT ON COLUMN tasks.completed_at   IS '완료 시각 (done 일 때만 값이 있다)';

-- ───────────────────────────── 업무 일지(공수) ─────────────────────────────
CREATE TABLE IF NOT EXISTS work_logs (
    work_log_id  BIGSERIAL PRIMARY KEY,
    work_date    DATE   NOT NULL,
    project_id   BIGINT REFERENCES projects (project_id),
    task_id      BIGINT REFERENCES tasks (task_id),
    hours        NUMERIC(5, 2) NOT NULL CHECK (hours > 0),
    category     VARCHAR(30) NOT NULL DEFAULT 'dev'
                 CHECK (category IN ('dev', 'meeting', 'doc', 'review', 'ops', 'study', 'admin', 'other')),
    summary      TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_work_logs_date ON work_logs (work_date);
COMMENT ON TABLE  work_logs           IS '날짜별로 어떤 프로젝트·작업에 몇 시간을 썼는지 적는 업무 일지. 주간·월간 공수 보고서의 원천.';
COMMENT ON COLUMN work_logs.work_date IS '일한 날짜';
COMMENT ON COLUMN work_logs.hours     IS '투입 시간 (소수 가능, 0.5 = 30분)';
COMMENT ON COLUMN work_logs.category  IS 'dev(개발) · meeting(회의) · doc(문서) · review(리뷰) · ops(운영) · study(학습) · admin(행정) · other';
COMMENT ON COLUMN work_logs.summary   IS '그날 한 일 한두 줄';

-- ───────────────────────────── 회의 ─────────────────────────────
CREATE TABLE IF NOT EXISTS meetings (
    meeting_id    BIGSERIAL PRIMARY KEY,
    held_at       TIMESTAMPTZ NOT NULL,
    duration_min  INTEGER CHECK (duration_min > 0),
    title         VARCHAR(300) NOT NULL,
    project_id    BIGINT REFERENCES projects (project_id),
    attendees     VARCHAR(500),
    summary       TEXT,
    decisions     TEXT,
    action_items  TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE  meetings              IS '회의 기록. 요약·결정 사항·후속 조치를 남긴다.';
COMMENT ON COLUMN meetings.held_at      IS '회의 시작 시각';
COMMENT ON COLUMN meetings.duration_min IS '회의 시간 (분)';
COMMENT ON COLUMN meetings.attendees    IS '참석자 이름 목록 (쉼표 구분)';
COMMENT ON COLUMN meetings.decisions    IS '결정된 사항';
COMMENT ON COLUMN meetings.action_items IS '후속 조치 (누가 무엇을 언제까지)';

-- ───────────────────────────── 연락처 ─────────────────────────────
CREATE TABLE IF NOT EXISTS contacts (
    contact_id   BIGSERIAL PRIMARY KEY,
    name         VARCHAR(100) NOT NULL,
    organization VARCHAR(150),
    role         VARCHAR(100),
    email        VARCHAR(200),
    phone        VARCHAR(50),
    relation     VARCHAR(30) NOT NULL DEFAULT 'colleague'
                 CHECK (relation IN ('colleague', 'client', 'vendor', 'mentor', 'friend', 'other')),
    memo         TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE  contacts          IS '함께 일하는 사람들의 연락처.';
COMMENT ON COLUMN contacts.relation IS 'colleague(동료) · client(고객) · vendor(협력사) · mentor · friend · other';

-- ───────────────────────────── 지출 ─────────────────────────────
CREATE TABLE IF NOT EXISTS expenses (
    expense_id   BIGSERIAL PRIMARY KEY,
    spent_on     DATE NOT NULL,
    category     VARCHAR(30) NOT NULL
                 CHECK (category IN ('software', 'cloud', 'hardware', 'book', 'course', 'meal', 'travel', 'office', 'other')),
    amount_krw   NUMERIC(14, 0) NOT NULL CHECK (amount_krw >= 0),
    vendor       VARCHAR(150),
    project_id   BIGINT REFERENCES projects (project_id),
    payment      VARCHAR(20) NOT NULL DEFAULT 'card' CHECK (payment IN ('card', 'cash', 'transfer', 'company')),
    memo         TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_expenses_date ON expenses (spent_on);
COMMENT ON TABLE  expenses            IS '업무 관련 지출. 월별·항목별 지출 보고서의 원천.';
COMMENT ON COLUMN expenses.spent_on   IS '지출일';
COMMENT ON COLUMN expenses.category   IS 'software(구독) · cloud(클라우드) · hardware(장비) · book(도서) · course(강의) · meal(식비) · travel(교통·출장) · office(사무) · other';
COMMENT ON COLUMN expenses.amount_krw IS '금액 (원)';
COMMENT ON COLUMN expenses.payment    IS 'card(개인 카드) · cash · transfer(이체) · company(법인/회사 정산)';

-- ───────────────────────────── 지표(일별 수치) ─────────────────────────────
CREATE TABLE IF NOT EXISTS metrics (
    metric_id    BIGSERIAL PRIMARY KEY,
    metric_date  DATE NOT NULL,
    metric       VARCHAR(50) NOT NULL,
    value        NUMERIC(14, 2) NOT NULL,
    unit         VARCHAR(20),
    project_id   BIGINT REFERENCES projects (project_id),
    note         VARCHAR(300),
    UNIQUE (metric_date, metric, project_id)
);
COMMENT ON TABLE  metrics             IS '날짜별 수치 지표(커밋 수, 집중 시간, 처리 건수 등). 추이 그래프의 원천.';
COMMENT ON COLUMN metrics.metric      IS '지표 이름 (예: commits, focus_hours, tickets_closed)';
COMMENT ON COLUMN metrics.value       IS '그날의 값';
COMMENT ON COLUMN metrics.unit        IS '단위 (count, hours, krw …)';

-- ───────────────────────────── 보고서 대장 ─────────────────────────────
CREATE TABLE IF NOT EXISTS reports (
    report_id     BIGSERIAL PRIMARY KEY,
    name          VARCHAR(200) NOT NULL,
    kind          VARCHAR(30) NOT NULL DEFAULT 'adhoc'
                  CHECK (kind IN ('weekly', 'monthly', 'project', 'expense', 'adhoc')),
    period_start  DATE,
    period_end    DATE,
    project_id    BIGINT REFERENCES projects (project_id),
    file_name     VARCHAR(300),
    summary       TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE  reports              IS '에이전트가 만들어 준 보고서의 대장. 언제 무슨 보고서를 어떤 기간으로 만들었는지 남긴다.';
COMMENT ON COLUMN reports.kind         IS 'weekly(주간) · monthly(월간) · project(프로젝트) · expense(지출) · adhoc(수시)';
COMMENT ON COLUMN reports.file_name    IS 'Canvas 에 만든 HTML 파일 이름';

-- ───────────────────────────── 보고서용 뷰 ─────────────────────────────
CREATE OR REPLACE VIEW v_project_progress AS
SELECT p.project_id, p.code, p.name AS project_name, p.status AS project_status, p.due_on,
       COUNT(t.task_id)                                           AS task_count,
       COUNT(t.task_id) FILTER (WHERE t.status = 'done')          AS done_count,
       COUNT(t.task_id) FILTER (WHERE t.status IN ('todo', 'doing', 'blocked', 'review')) AS open_count,
       COUNT(t.task_id) FILTER (WHERE t.status = 'blocked')       AS blocked_count,
       COUNT(t.task_id) FILTER (WHERE t.status NOT IN ('done', 'cancelled') AND t.due_on < CURRENT_DATE) AS overdue_count,
       ROUND(100.0 * COUNT(t.task_id) FILTER (WHERE t.status = 'done') / NULLIF(COUNT(t.task_id) FILTER (WHERE t.status <> 'cancelled'), 0), 1) AS done_pct,
       COALESCE(w.hours, 0)                                       AS logged_hours
FROM projects p
LEFT JOIN tasks t ON t.project_id = p.project_id
LEFT JOIN LATERAL (SELECT SUM(hours) AS hours FROM work_logs w WHERE w.project_id = p.project_id) w ON TRUE
GROUP BY p.project_id, p.code, p.name, p.status, p.due_on, w.hours;
COMMENT ON VIEW v_project_progress IS '프로젝트별 작업 수·완료 수·완료율·지연 작업 수·누적 공수. 프로젝트 현황 보고서에 바로 쓴다.';

CREATE OR REPLACE VIEW v_weekly_hours AS
SELECT date_trunc('week', w.work_date)::date AS week_start,
       p.code AS project_code, p.name AS project_name, w.category,
       SUM(w.hours) AS hours
FROM work_logs w
LEFT JOIN projects p ON p.project_id = w.project_id
GROUP BY 1, 2, 3, 4;
COMMENT ON VIEW v_weekly_hours IS '주(월요일 시작)별·프로젝트별·분류별 투입 시간.';

CREATE OR REPLACE VIEW v_monthly_expenses AS
SELECT to_char(e.spent_on, 'YYYY-MM') AS month, e.category, e.payment,
       SUM(e.amount_krw) AS amount_krw, COUNT(*) AS item_count
FROM expenses e
GROUP BY 1, 2, 3;
COMMENT ON VIEW v_monthly_expenses IS '월별·항목별·결제수단별 지출 합계와 건수.';

-- ───────────────────────────── updated_at 자동 갱신 ─────────────────────────────
CREATE OR REPLACE FUNCTION set_updated_at() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_projects_updated_at ON projects;
CREATE TRIGGER trg_projects_updated_at BEFORE UPDATE ON projects FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ───────────────────────────── 읽기 전용 계정 권한 ─────────────────────────────
-- 에이전트는 my_reader 로 붙는다 — 지금 있는 것과 앞으로 my_admin 이 만들 것까지 SELECT 만.
GRANT USAGE ON SCHEMA public TO my_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO my_reader;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO my_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE my_admin IN SCHEMA public GRANT SELECT ON TABLES TO my_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE my_admin IN SCHEMA public GRANT SELECT ON SEQUENCES TO my_reader;
