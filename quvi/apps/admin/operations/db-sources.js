/**
 * DB 소스 카탈로그 화면.
 *
 * 비밀번호는 화면이 들고 있지 않다 — 비밀번호 칸을 꺼 두면 quvi-data 가 기존 값을 유지한다.
 * 그래서 목록·상세 어디에서도 저장된 비밀번호를 다시 그리지 않는다.
 *
 * web_quvi operations/db-sources.js 의 사본. 다른 것은 다섯이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 화면이 설 때마다 {@link DbSources.open} 이 새로 연 페이지처럼
 *    주소를 다시 읽는다.
 *  - 읽기·쓰기: REST 대신 호스트를 거친 도구(core/db-sources-api.js). 쓰기는 하나하나가 사람이 고르는 카드다 — 편집 저장의 여러 걸음
 *    (쓰기 끄기 → 연결 → Execute as subject → 쓰기 켜기 → statement rule → 결과 행 상한)이 걸음마다 카드 한 장이고, 바뀐 것이 없는
 *    걸음은 카드를 세우지 않는다.
 *  - 비밀번호: 도구는 비밀번호 값을 받지 않고 사람이 카드에 친다. 그래서 칸은 「카드에서 입력」 켬/끔이다(만들 때 켜짐).
 *  - 연결 시험: 저장된 DB Source 만 — 도구의 시험은 저장된 비밀번호로 붙는다. 새 DB Source 창에는 [연결 시험] 이 없다.
 *  - 쓰는 Universe: 목록 읽기 한 번에 행마다 실려 온다 — 행마다 따로 묻지 않는다.
 */
import { guard, notify, el, esc, formModal, showTestResult, confirmAction, setQuery } from '../shared/ops-common.js';
import '../shared/loading.js';
import { parseSort, formatSort, sortRows, bindSort, sortColumns } from '../shared/table-sort.js';
import { frameLocation } from '../core/frame-history.js';
import { apiGet, apiPost } from '../core/db-sources-api.js';
import { createApi } from '../core/list-folders-api.js';
import { listFolders } from './list-folders.js';

/**
 * quvi `DbType` 상수 전부를 <b>선언 순서대로</b>. 저장되는 enum 이름이라 철자가 정확히 같아야 한다.
 *
 * ⚠️ 직결 드라이버가 없는 종류(BIGQUERY·SALESFORCE·DATABRICKS, 드라이버를 배포처가
 * 넣어야 하는 SYBASE·SAP_IQ·TIBERO·DB2·REDSHIFT)도 빼지 않는다 — PROXY 로는 정상 조합이고, 편집할 때 select 가 행의 값을 다시
 * 고르는데 목록에 없으면 첫 항목으로 조용히 바뀌어 <b>저장이 그 연결의 방언을 갈아버린다</b>. 직결로
 * 고른 미반입 종류는 저장 시점에 fail-loud 로 거절된다(`DbSourceService.validateReachable`).
 */
const DB_TYPES = ['POSTGRESQL', 'MSSQL', 'ORACLE', 'MYSQL', 'BIGQUERY', 'DB2', 'MARIA', 'REDSHIFT',
    'SNOWFLAKE', 'DATABRICKS', 'SYBASE', 'SAP_IQ', 'TIBERO', 'CLICKHOUSE', 'DUCKDB', 'CUBRID',
    'SQLITE', 'SALESFORCE'];
/** quvi `ConnectionType` — 첫 항목이 새 소스의 기본값이다. */
const CONNECTION_TYPES = [
    { value: 'JDBC', label: I18n.t('resources.db.conn.jdbc') },
    { value: 'PROXY', label: I18n.t('resources.db.conn.proxy') }
];

/**
 * session 신원을 바꿀 수 있는 방언 — 정본은 quvi-data 의 {@code JdbcSubjectSession.support} 이고 저장 시점에 같은 판정으로
 * 거른다. 여기는 켜는 칸을 보일지만 정한다(빠져도 저장이 막을 뿐 잘못 켜지지 않는다).
 */
const EXECUTE_AS_TYPES = ['POSTGRESQL', 'MSSQL', 'ORACLE', 'MYSQL', 'MARIA', 'SNOWFLAKE', 'REDSHIFT', 'DB2',
    'SYBASE', 'SAP_IQ'];

/** 파일 기반 데이터 소스 — 정본은 quvi-data 의 {@code DbType.usesFilePathCoordinate} 다. 읽기 전용으로 열어 쓰기를 켜지 않는다. */
const FILE_BASED_TYPES = ['DUCKDB', 'SQLITE'];
// 직결이 SDK/API 인 종류 — 쓰기를 한 트랜잭션으로 돌리는 길이 없다.
const SDK_DIRECT_TYPES = ['BIGQUERY', 'SALESFORCE'];

let rows = [];
/** 배포의 DB Source 폴더 — System Admin 모두가 같은 것을 본다. 소스를 정리할 뿐 연결·쓰이는 범위는 그대로다. */
const folders = listFolders({ api: createApi('/api/list-folders/db-source'), collapseKey: 'quvi.dbSource.collapsedFolders', colspan: 8,
    rowSelector: 'tr[data-id]', rowId: tr => tr.dataset.id, nameOf: id => (rows.find(r => String(r.id) === id) || {}).label,
    onChange: () => render(), hintKey: 'ops.folder.hintDeployment' });
/** 늦게 도착한 응답이 그 사이 새로 부른 목록을 덮어쓰지 않게 하는 표. */
let loadToken = 0;
let loadFailed = false;
const DEFAULT_SORT = { col: 'name', dir: 'asc' };
let sort = DEFAULT_SORT;
const SORT_BY = {
    name: r => r.label,
    type: r => r.dbType,
    // 아직 묻는 중이거나 못 읽은 행은 빈 값 — "0" 과 섞이면 안 쓰이는 소스처럼 앞에 선다.
    usedBy: r => (Array.isArray(r.universeIds) ? r.universeIds.length : null),
    status: r => (r.active === true ? 0 : 1)
};

/**
 * Google SDK 로 직접 붙는 BigQuery — 칸의 뜻이 다르다(Database = project, Schema = 기본 dataset, Host = 비워도 되는
 * private endpoint, Password = 서비스 계정 key 경로). Port·사용자 이름은 쓰지 않는다. PROXY 면 gateway 가 받는 칸이라
 * 다른 종류와 같다.
 */
function isBigQueryDirect(v) {
    return v.dbType === 'BIGQUERY' && v.connectionType !== 'PROXY';
}

/** 칸의 뜻이 종류마다 다른 자리. 돌려준 것만 바꾸고 나머지는 칸의 기본 이름표다. */
const BIGQUERY_ADAPT = {
    host: () => ({ hint: I18n.t('resources.db.bigquery.host.hint'), placeholder: I18n.t('resources.db.bigquery.host.placeholder') }),
    databaseName: () => ({ label: I18n.t('resources.db.bigquery.project'), hint: I18n.t('resources.db.bigquery.project.hint') }),
    schemaName: () => ({ label: I18n.t('resources.db.bigquery.dataset'), hint: I18n.t('resources.db.bigquery.dataset.hint') }),
    dbUserPw: () => ({ label: I18n.t('resources.db.bigquery.keyPath'), hint: I18n.t('resources.db.bigquery.keyPath.hint') })
};

/**
 * REST API 로 직접 붙는 Salesforce — Host 는 instance 주소, 사용자 이름은 External Client App 의 client id(consumer key)다.
 * 인증 방식에 따라 비밀번호는 client secret(Client Credentials) 또는 키 폴더의 개인 키 파일 이름(JWT bearer)이고, Database 칸은
 * JWT bearer 의 Salesforce 사용자 이름이다. 인증 방식은 저장되지도 고르지도 않는다 — 사용자 이름 칸이 채워져 있으면 JWT bearer 이고
 * 비어 있으면 Client Credentials 라, 칸을 늘 보여 화면의 값이 곧 저장되는 값이다.
 * Port·Schema 는 쓰지 않는다(quvi-data 가 저장할 때 비운다).
 */
function isSalesforceDirect(v) {
    return v.dbType === 'SALESFORCE' && v.connectionType !== 'PROXY';
}

/** 인증 방식을 고르는 칸은 없다 — 사용자 이름 칸이 채워져 있으면 JWT bearer 다. */
function isSalesforceJwt(v) {
    return isSalesforceDirect(v) && !!v.databaseName;
}

const SALESFORCE_ADAPT = {
    host: () => ({ label: I18n.t('resources.db.salesforce.instance'), hint: I18n.t('resources.db.salesforce.instance.hint') }),
    databaseName: () => ({ label: I18n.t('resources.db.salesforce.username'), hint: I18n.t('resources.db.salesforce.username.hint') }),
    dbUserId: () => ({ label: I18n.t('resources.db.salesforce.clientId'), hint: I18n.t('resources.db.salesforce.clientId.hint') }),
    dbUserPw: v => (isSalesforceJwt(v)
        ? { label: I18n.t('resources.db.salesforce.keyFile'), hint: I18n.t('resources.db.salesforce.keyFile.hint') }
        : { label: I18n.t('resources.db.salesforce.clientSecret'), hint: I18n.t('resources.db.salesforce.clientSecret.hint') })
};

function adaptFor(key) {
    return v => {
        if (isBigQueryDirect(v)) return BIGQUERY_ADAPT[key] ? BIGQUERY_ADAPT[key]() : null;
        if (isSalesforceDirect(v)) return SALESFORCE_ADAPT[key] ? SALESFORCE_ADAPT[key](v) : null;
        return null;
    };
}

/** Host 의 뜻은 연결 방식이 먼저 정한다 — PROXY 면 어느 종류든 gateway 주소다. 고른 조합에 맞지 않는 안내는 싣지 않는다. */
function hostAdapt(v) {
    if (isBigQueryDirect(v)) return BIGQUERY_ADAPT.host();
    if (isSalesforceDirect(v)) return SALESFORCE_ADAPT.host();
    if (v.connectionType === 'PROXY') return { hint: I18n.t('resources.db.proxy.host.hint') };
    if (v.dbType === 'SNOWFLAKE') return { hint: I18n.t('resources.db.snowflake.host.hint') };
    return null;
}

/** Schema 칸을 비웠을 때 — PROXY 면 방언의 관례 기본값으로 한정하지 않는다(quvi `DbTransport` 의 DEFAULT_SCHEMA 답). */
function schemaAdapt(v) {
    if (isBigQueryDirect(v)) return BIGQUERY_ADAPT.schemaName();
    if (v.connectionType === 'PROXY') return { hint: I18n.t('resources.db.proxy.schema.hint') };
    return null;
}

function fields() {
    return [
        { key: 'dbType', label: I18n.t('resources.db.dbType'), type: 'select', options: DB_TYPES.map(t => ({ value: t })) },
        // 폼에서 빠지면 편집 저장이 이 값을 싣지 않고, quvi-data 는 빈 값을 JDBC 로 채운다 — PROXY 소스를
        // 한 번 저장하는 것만으로 직결로 바뀐다.
        { key: 'connectionType', label: I18n.t('resources.db.connectionType'), type: 'select', options: CONNECTION_TYPES,
          hint: I18n.t('resources.db.connectionType.hint') },
        // 고정 hint 를 두지 않는다 — adapt 가 null 을 돌려준 조합에서 그것이 다시 서, 다른 종류 전용 안내가 된다.
        { key: 'host', label: I18n.t('resources.db.host'), type: 'text', adapt: hostAdapt },
        // 숨겨도 값은 그대로 실린다 — 비워 보내면 Port 가 든 옛 BigQuery 행이 접속 대상이 바뀐 것으로 읽혀(quvi
        // `DbSource.sameTarget`) 저장된 key 경로를 다시 치라고 거절된다.
        { key: 'port', label: I18n.t('resources.db.port'), type: 'number',
          visibleWhen: v => !isBigQueryDirect(v) && !isSalesforceDirect(v) },
        { key: 'databaseName', label: I18n.t('resources.db.database'), type: 'text', adapt: adaptFor('databaseName') },
        { key: 'schemaName', label: I18n.t('resources.db.schema'), type: 'text', adapt: schemaAdapt,
          visibleWhen: v => !isSalesforceDirect(v) },
        // SID 는 Oracle 의 접속 서술자에만 쓰인다(quvi `JdbcDialectConfig.jdbcUrl`).
        { key: 'sid', label: I18n.t('resources.db.sid'), type: 'text', visibleWhen: v => v.dbType === 'ORACLE' },
        { key: 'dbUserId', label: I18n.t('resources.db.username'), type: 'text', visibleWhen: v => !isBigQueryDirect(v),
          adapt: adaptFor('dbUserId') },
        // 값을 치는 칸이 아니라 「저장할 때 카드에서 친다」 켬/끔이다 — 도구가 비밀번호 값을 받지 않는다.
        { key: 'dbUserPw', label: I18n.t('resources.db.password'), type: 'checkbox',
          hint: I18n.t('resources.db.password.onCard') + ' ' + I18n.t('resources.db.password.snowflake'), adapt: passwordAdapt }
    ];
}

// 종류마다 바뀐 칸의 뜻에 「카드에서 친다」 를 잇는다.
function passwordAdapt(v) {
    const over = adaptFor('dbUserPw')(v);
    return over ? Object.assign({}, over, { hint: over.hint + ' ' + I18n.t('resources.db.password.onCard') }) : null;
}

/**
 * 켤 수 있는 조합 — quvi `ExecuteAsSettingService.rejectIfCannotSwitch` 와 같은 조건(PROXY 제외 · 방언).
 * 숨긴 칸도 값은 그대로 읽히므로, 표시 여부만이 아니라 저장할 값도 이것으로 가른다.
 */
function canExecuteAs(v) {
    return v.connectionType !== 'PROXY' && EXECUTE_AS_TYPES.includes(v.dbType);
}

/**
 * Execute as subject — 켜면 이 DB Source 의 모든 실행이 요청자·담당자의 DB 신원으로 나간다.
 * 접속 정보와 다른 엔드포인트에 저장되므로 폼에서 걷어내 따로 보낸다.
 */
function executeAsFields() {
    return [
        { key: 'executeAsEnabled', label: I18n.t('resources.db.executeAs'), type: 'checkbox',
          hint: I18n.t('resources.db.executeAs.hint'),
          visibleWhen: canExecuteAs },
        { key: 'executeAsRoleTemplate', label: I18n.t('resources.db.roleTemplate'), type: 'text',
          hint: I18n.t('resources.db.roleTemplate.hint'),
          visibleWhen: v => canExecuteAs(v) && v.executeAsEnabled === true },
        { key: 'executeAsLowercase', label: I18n.t('resources.db.lowercase'), type: 'checkbox',
          visibleWhen: v => canExecuteAs(v) && v.executeAsEnabled === true }
    ];
}

/**
 * 켤 수 없는 조합(PROXY · 미지원 방언)으로 바꿨으면 꺼서 보낸다. 켜진 채 보내면 접속 정보는 이미
 * 저장된 뒤 Execute as 저장만 거절돼 절반만 저장된다.
 */
function splitExecuteAs(values) {
    const { executeAsEnabled, executeAsRoleTemplate, executeAsLowercase, ...rest } = values;
    const connection = rest;
    return {
        connection,
        executeAs: { enabled: executeAsEnabled === true && canExecuteAs(connection),
                     roleTemplate: executeAsRoleTemplate, lowercase: executeAsLowercase === true }
    };
}

/**
 * 쓰기를 켤 수 있는 DB Source — quvi `WriteSettingService` 가 저장 시점에 같은 조건(PROXY · SDK/API 직결 제외 · 파일 기반 제외)으로 거른다.
 * 여기는 켜는 칸을 보일지와 보낼 값을 정한다.
 */
function canWrite(v) {
    return v.connectionType !== 'PROXY' && !SDK_DIRECT_TYPES.includes(v.dbType) && !FILE_BASED_TYPES.includes(v.dbType);
}

function writesFields() {
    return [
        { key: 'writesEnabled', label: I18n.t('resources.db.writes'), type: 'checkbox',
          hint: I18n.t('resources.db.writes.hint'), visibleWhen: canWrite }
    ];
}

// 화면이 아는 규칙 키 — 저장된 집합의 다른 키는 그대로 두고 이 키만 켜고 끈다.
const RULE_SELECT_STAR = 'select-star';

function statementRuleFields() {
    return [
        { key: 'ruleSelectStar', label: I18n.t('resources.db.ruleSelectStar'), type: 'checkbox',
          hint: I18n.t('resources.db.ruleSelectStar.hint') }
    ];
}

// 비우면 무제한이다 — 0 은 받지 않는다(서버가 1 이상만 받는다).
function resultRowCapFields() {
    return [
        { key: 'resultRowCap', label: I18n.t('resources.db.resultRowCap'), type: 'number', min: 1,
          placeholder: I18n.t('resources.db.resultRowCap.placeholder'), hint: I18n.t('resources.db.resultRowCap.hint') }
    ];
}

function filtered() {
    const q = (el('dbSearch').value || '').trim().toLowerCase();
    const status = el('dbStatus').value;
    return rows.filter(r => {
        if (status === 'ACTIVE' && r.active !== true) return false;
        if (!q) return true;
        return [r.label, r.host, r.databaseName, r.schemaName]
            .some(v => (v || '').toLowerCase().includes(q));
    });
}

function render() {
    const list = sortRows(filtered(), sort, SORT_BY);
    el('dbTotal').textContent = loadFailed ? '—' : String(list.length);
    const body = el('dbBody');
    const empty = el('dbEmpty');
    const q = (el('dbSearch').value || '').trim();
    empty.hidden = list.length > 0;
    if (list.length === 0) {
        empty.textContent = I18n.t(loadFailed ? 'resources.db.loadFailed' : 'resources.db.empty');
        if (loadFailed || q) {
            body.innerHTML = '';
            return;
        }
    }
    body.innerHTML = folders.html(list, { idOf: r => String(r.id), filtered: !!q,
        rowsHtml: part => part.map(rowHtml).join('') });
    folders.wire(body);
    body.querySelectorAll('[data-act]').forEach(btn => {
        btn.addEventListener('click', () => {
            const id = Number(btn.closest('tr').getAttribute('data-id'));
            if (btn.getAttribute('data-act') === 'edit') edit(id);
            else toggle(id);
        });
    });
}

function rowHtml(r) {
    const active = r.active === true;
    const label = r.label || '';
    const schema = r.schemaName || '';
    const account = r.dbUserId || '';
    const typePill = `<span class="pill pill--indigo">${esc(r.dbType || '')}</span>${
        String(r.connectionType || '').toUpperCase() === 'PROXY' ? ' <span class="pill pill--neutral">PROXY</span>' : ''}`;
    const statusBadge = `<span class="status-badge status-badge--${active ? 'success' : 'neutral'}">${esc(active ? I18n.t('resources.db.active') : I18n.t('resources.db.inactive'))}</span>`;
    // 폰 폭에서는 종류·스키마·계정·상태 칸을 접고 이름 아래 줄로 올린다 — 칸이 다 서면 편집·비활성화 버튼이 화면 밖에 선다.
    // Host·Port·DB 는 이름(접속 좌표 한 줄)에 이미 들어 있어 따로 칸을 두지 않는다.
    const meta = `<div>${typePill} ${statusBadge}</div>`
        + `<div>${esc([schema, account].filter(Boolean).join(' · '))}</div>`
        + `<div>${esc(I18n.t('resources.db.col.usedBy'))} ${usageCell(r)}</div>`;
    return `<tr data-id="${esc(r.id)}">
        <td class="cell-wrap cell-wrap--min db-sources__name">${esc(label)}<div class="db-sources__row-meta">${meta}</div></td>
        <td class="db-sources__col-wide">${typePill}</td>
        <td class="db-sources__col-wide db-sources__col-shrink db-sources__col-schema" title="${esc(schema)}">${esc(schema)}</td>
        <td class="db-sources__col-wide db-sources__col-shrink db-sources__col-account" title="${esc(account)}">${esc(account)}</td>
        <td class="db-sources__col-wide">${usageCell(r)}</td>
        <td class="db-sources__col-wide">${statusBadge}</td>
        <td class="admin-table__actions">
            <button type="button" class="button button--xs button--dark" data-act="edit">${esc(I18n.t('ops.edit'))}</button>
            <button type="button" class="button button--xs button--dark" data-act="toggle">${esc(active ? I18n.t('resources.db.deactivate') : I18n.t('resources.db.restore'))}</button>
        </td>
    </tr>`;
}

/**
 * 쓰이는 범위 칸. 세 상태를 구별한다 — `undefined` 아직 묻는 중 · `null` 못 읽음 · 배열 읽음.
 * 못 읽은 것을 "0개" 로 그리면 아무 데도 안 쓰이는 소스로 보여, 끊으면 안 될 것을 끊게 된다.
 */
function usageCell(row) {
    if (row.universeIds === undefined) return '…';
    if (row.universeIds === null) return `<span data-tooltip="${esc(I18n.t('resources.db.usageUnreadable'))}">—</span>`;
    return esc(row.universeIds.length);
}

async function load() {
    const token = ++loadToken;
    const [list] = await Promise.all([
        guard(() => apiGet('/db-sources?includeInactive=true'), I18n.t('resources.db.loadFailed')), folders.load()]);
    if (token !== loadToken) return;
    // 못 읽은 목록을 "맞는 DB Source 가 없다" 로 그리지 않는다.
    loadFailed = list === undefined;
    rows = list || [];
    render();
    // 이 소스를 무는 범위는 목록의 행마다 실려 온다(universeIds) — 못 읽은 행은 null 이고, 행마다 알리지 않는다.
    if (!loadFailed && rows.some(r => r.universeIds === null)) notify(I18n.t('resources.db.usageUnreadableSome'), 'error');
}

function testAction(id) {
    return {
        id: 'test',
        label: I18n.t('resources.testConnection'),
        run: async (values, resultNode) => {
            const result = await guard(
                () => apiPost('/db-sources/test' + (id ? '?id=' + id : ''), values),
                I18n.t('resources.testFailed'));
            if (result) showTestResult(resultNode, result);
        }
    };
}

/**
 * 저장은 됐지만 운영자가 알아야 하는 것 — quvi-data 가 저장 응답의 `warnings` 에 코드로 싣는다.
 * 모르는 코드도 버리지 않고 코드 그대로 띄운다: 삼키면 서버가 경고한 것을 아무도 보지 못한다.
 */
function notifySaveWarnings(saved) {
    for (const code of (saved && saved.warnings) || []) {
        const key = 'resources.db.warning.' + code;
        notify(I18n.has(key) ? I18n.t(key) : code, 'warning');
    }
}

async function create() {
    let saved;
    const values = await formModal({
        title: I18n.t('resources.db.create.title'), fields: fields(), values: { dbUserPw: true },
        submitLabel: I18n.t('ops.save'),
        save: async v => { saved = await apiPost('/db-sources', v); },
        failureLabel: I18n.t('resources.db.create.failed')
    });
    if (!values) return;
    notify(I18n.t('resources.db.create.done'), 'success');
    notifySaveWarnings(saved);
    await load();
}

/** 편집 창이 열려 있는 동안 주소가 `?id=` 로 그 연결을 가리킨다 — "이 연결 좀 봐" 를 주소로 건넨다. */
async function edit(id) {
    const row = rows.find(r => r.id === id);
    if (!row) return;
    setQuery({ id });
    try {
        await editRow(id, row);
    } finally {
        setQuery({ id: null });
    }
}

async function editRow(id, row) {
    const setting = await guard(() => apiGet('/db-sources/' + id + '/execute-as'),
        I18n.t('resources.db.executeAs.loadFailed'));
    if (setting === undefined) return;
    const writes = await guard(() => apiGet('/db-sources/' + id + '/writes'), I18n.t('resources.db.writes.loadFailed'));
    if (writes === undefined) return;
    let writesOn = writes?.enabled === true;
    const rulesRead = await guard(() => apiGet('/db-sources/' + id + '/statement-rules'),
        I18n.t('resources.db.statementRules.loadFailed'));
    if (rulesRead === undefined) return;
    const rulesBefore = Array.isArray(rulesRead?.rules) ? rulesRead.rules : [];
    const capRead = await guard(() => apiGet('/db-sources/' + id + '/result-row-cap'),
        I18n.t('resources.db.resultRowCap.loadFailed'));
    if (capRead === undefined) return;
    const capBefore = capRead?.cap ?? null;
    // 연결은 저장되고 Execute as subject·쓰기 허용만 실패할 수 있다 — 어느 쪽이 실패했는지 따로 말한다.
    let failedKey = 'resources.db.save.failed';
    let saved;
    let connectionSaved = false;
    // 머리말의 한 줄 요약은 카탈로그가 계산해 둔 label 이다 — 읽기 전용이라 칸이 아니고, 저장에 실리지 않는다.
    const values = await formModal({
        title: row.label ? I18n.t('resources.db.edit.title') + ' · ' + row.label : I18n.t('resources.db.edit.title'),
        fields: fields().concat(executeAsFields(), writesFields(), statementRuleFields(), resultRowCapFields()),
        values: Object.assign({}, row, { dbUserPw: false }, {
            executeAsEnabled: setting?.enabled === true,
            executeAsRoleTemplate: setting?.roleTemplate || '{{userId}}',
            executeAsLowercase: setting?.lowercase === true,
            writesEnabled: writesOn,
            ruleSelectStar: rulesBefore.includes(RULE_SELECT_STAR),
            resultRowCap: capBefore
        }),
        submitLabel: I18n.t('ops.save'), extraActions: [testAction(id)],
        save: async v => {
            const { writesEnabled, ruleSelectStar, resultRowCap, ...rest } = v;
            const { connection, executeAs } = splitExecuteAs(rest);
            const writesNext = writesEnabled === true && canWrite(connection);
            // 끄는 것은 연결보다 먼저 보낸다 — 켜진 채면 켤 수 없는 모습(PROXY · 파일 기반)으로 바꾸는 연결 저장을 quvi-data 가 거절한다.
            if (writesOn && !writesNext) {
                failedKey = 'resources.db.writes.offFailed';
                await apiPost('/db-sources/' + id + '/writes', { enabled: false });
                writesOn = false;
            }
            failedKey = 'resources.db.save.failed';
            saved = await apiPost('/db-sources/' + id, connection);
            connectionSaved = true;
            failedKey = 'resources.db.executeAs.saveFailed';
            await apiPost('/db-sources/' + id + '/execute-as', executeAs);
            if (writesNext !== writesOn) {
                failedKey = 'resources.db.writes.saveFailed';
                await apiPost('/db-sources/' + id + '/writes', { enabled: writesNext });
                writesOn = writesNext;
            }
            const rulesNext = rulesBefore.filter(k => k !== RULE_SELECT_STAR)
                .concat(ruleSelectStar === true ? [RULE_SELECT_STAR] : []);
            if (rulesNext.length !== rulesBefore.length || rulesNext.some(k => !rulesBefore.includes(k))) {
                failedKey = 'resources.db.statementRules.saveFailed';
                await apiPost('/db-sources/' + id + '/statement-rules', { rules: rulesNext });
            }
            const capNext = resultRowCap ?? null;
            if (capNext !== capBefore) {
                failedKey = 'resources.db.resultRowCap.saveFailed';
                await apiPost('/db-sources/' + id + '/result-row-cap', { cap: capNext });
            }
        },
        failureLabel: reason => I18n.t(failedKey) + ': ' + reason
    });
    if (!values) {
        // DB Source 는 저장된 채 Execute as subject·쓰기 허용 저장만 실패하고 닫았다 — 목록이 옛 값을 그리지 않게 다시 읽는다.
        if (connectionSaved) {
            notifySaveWarnings(saved);
            await load();
        }
        return;
    }
    notify(I18n.t('resources.db.save.done'), 'success');
    notifySaveWarnings(saved);
    await load();
}

async function toggle(id) {
    const row = rows.find(r => r.id === id);
    if (!row) return;
    const active = row.active === true;
    if (active) {
        // 모르는 것을 "쓰는 데 없음" 으로 말하지 않는다 — 그 말을 믿고 끊으면 되돌릴 때
        // 무엇이 끊겼는지 알 길이 없다.
        const used = row.universeIds;
        const warn = !used
            ? I18n.t('resources.db.deactivate.confirmUnknown')
            : used.length > 0
                ? I18n.t('resources.db.deactivate.confirmUsed', used.length)
                : I18n.t('resources.db.deactivate.confirm');
        if (!await confirmAction(warn, { danger: true, confirmLabel: I18n.t('resources.db.deactivate') })) return;
    }
    const path = '/db-sources/' + id + (active ? '/deactivate' : '/activate');
    if (await guard(() => apiPost(path, {}), I18n.t('resources.db.status.failed')) === undefined) return;
    await load();
}

/** 주소가 가리키는 연결의 편집 창을 연다. 없는 연결이면 알리고 주소를 지운다. */
function restoreOpen() {
    const raw = new URLSearchParams(frameLocation.search).get('id');
    if (raw === null || loadFailed) return;
    const id = Number(raw);
    if (!rows.some(r => r.id === id)) {
        notify(I18n.t('resources.db.notFound'), 'error');
        setQuery({ id: null });
        return;
    }
    edit(id);
}

let sorter = null;
// 화면이 설 때마다 하나 — 늦게 끝난 앞 열기가 뒤 열기의 주소 창을 열지 않게.
let openToken = 0;

export const DbSources = {
    /** 한 번만 부른다 — web_quvi 의 DOMContentLoaded 가 하던 것 가운데 듣기를 건다. */
    mount() {
        el('dbRefresh').addEventListener('click', load);
        folders.bindCreate(el('dbNewFolder'));
        el('dbCreate').addEventListener('click', create);
        el('dbSearch').addEventListener('input', () => {
            setQuery({ q: el('dbSearch').value.trim() });
            render();
        });
        el('dbStatus').addEventListener('change', () => {
            setQuery({ status: el('dbStatus').value === '' ? 'all' : null });
            render();
        });
        sorter = bindSort(el('dbTable'), { sort, defaultSort: DEFAULT_SORT, onChange: next => {
            sort = next;
            setQuery({ sort: formatSort(next, DEFAULT_SORT) });
            render();
        } });
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소를 읽고 처음 읽는다. */
    async open() {
        const mine = ++openToken;
        el('dbBody').innerHTML = '';
        el('dbEmpty').hidden = false;
        Loading.into(el('dbEmpty'));
        // 검색어·상태는 주소가 정본이다 — 기본(활성만)은 주소에 싣지 않고, 전체는 `status=all` 이다.
        const params = new URLSearchParams(frameLocation.search);
        el('dbSearch').value = params.get('q') || '';
        el('dbStatus').value = params.get('status') === 'all' ? '' : 'ACTIVE';
        sort = parseSort(params.get('sort'), { columns: sortColumns(el('dbTable')), defaultSort: DEFAULT_SORT });
        sorter.set(sort);
        await load();
        if (mine !== openToken) return;
        restoreOpen();
    }
};
