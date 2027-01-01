package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.atrest.AgeMessage;
import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sql.ConnectionTester;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcDialectConfig;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.tool.ToolAuditNote;
import com.daquv.quvi.util.DbSourceDisplay;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * DB Sources 화면의 등록·수정·활성/비활성 — 그 화면처럼 System Admin 만 읽고 바꾼다. DB Source 는 Universe 를 가로질러 묶이므로
 * 대화의 Universe 와 상관없이 배포 전체의 목록이다. Execute as subject·쓰기·statement rule·결과 행 상한은 따로 선 영역({@link DbSourceExecuteAsSettingArea},
 * {@link DbSourceWritesSettingArea}, {@link DbSourceStatementRulesSettingArea}, {@link DbSourceResultRowCapSettingArea})이다.
 * 연결 시험은 화면의 [테스트] 처럼 저장된 행 위에 바꿀 칸을 얹어 붙어 보고, 비밀번호는 저장된 것을 쓴다.
 */
@Component
@RequiredArgsConstructor
public class DbSourcesSettingArea implements SettingArea {

    static final String PASSWORD = "dbUserPw";

    private static final List<String> DB_TYPES = Arrays.stream(DbType.values()).map(Enum::name).toList();
    private static final List<String> CONNECTION_TYPES = Arrays.stream(ConnectionType.values()).map(Enum::name).toList();
    private static final String CONNECTION = "connection";
    private static final String TEST_AFTER = "Op test (area dbSources, test connection) tests the saved connection.";

    private final DbSourceService dbSourceService;
    private final UniverseService universeService;
    private final ConnectionTester connectionTester;
    private final SealedPasswordOpener sealedPasswords;

    @Override
    public String name() {
        return "dbSources";
    }

    @Override
    public String summary() {
        return "DB Sources of the whole deployment, each with the Universes holding it (usedByUniverseIds): register "
                + "one, edit its connection info, deactivate or activate it (System Admin).";
    }

    @Override
    public String screen() {
        return "DB Sources screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.ENABLE, SettingEdit.DISABLE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("dbType", "string").oneOf(DB_TYPES).requiredOnAdd()
                        .note("The data source's SQL dialect."),
                SettingField.of("connectionType", "string").oneOf(CONNECTION_TYPES)
                        .note("JDBC = this server connects itself (the SDK for BigQuery, the REST API for Salesforce); "
                                + "PROXY = SQL goes to the customer's gateway. Not given on add means JDBC; not given on "
                                + "update keeps the stored value."),
                SettingField.of("host", "string")
                        .note("Host name or address only. PROXY: the gateway base URL (e.g. https://gw.example.com). "
                                + "Snowflake: the account identifier. Direct BigQuery: an optional private endpoint. "
                                + "Direct Salesforce: the org's own address (e.g. example.my.salesforce.com). "
                                + "Never a URL or JDBC URL carrying a user or password: the password goes in dbUserPw."),
                SettingField.of("port", "integer"),
                SettingField.of("databaseName", "string")
                        .note("The database. Oracle: the Service Name (emptied when sid is set). Direct BigQuery: the "
                                + "project. DuckDB, SQLite: the database file path on this server's host. Direct Salesforce: the "
                                + "Salesforce username to query as with OAuth JWT bearer; empty means OAuth Client "
                                + "Credentials (the app's run-as user)."),
                SettingField.of("schemaName", "string")
                        .note("Default schema for unqualified table names. Direct BigQuery: the default dataset. "
                                + "PROXY: empty means names are not qualified with a schema; the gateway's session "
                                + "decides the default schema."),
                SettingField.of("sid", "string").note("Oracle only: the SID, used instead of the Service Name."),
                SettingField.of("dbUserId", "string")
                        .note("The DB account. PROXY: sent to the gateway as the user. Direct Salesforce: the External "
                                + "Client App's client id (consumer key). Unused for direct BigQuery, DuckDB and SQLite."),
                SettingField.secret(PASSWORD).orSealed()
                        .note("The DB account's password: the person types it on the card, or pass a value sealed to "
                                + "this server instead (an armored age message from the seal tool; it must be sealed for "
                                + "this dbUserId, and only when this deployment has a seal key). PROXY: the gateway's Authorization header value. Direct "
                                + "BigQuery: the service account key file (.json) name in the DB Source key folder. "
                                + "Snowflake: the password, or a .json key file name in that folder. Direct Salesforce: the "
                                + "External Client App's client secret (consumer secret), or with JWT bearer the private key "
                                + "file name (unencrypted PKCS#8 PEM) in the DB Source key folder. Not given on "
                                + "update keeps the stored value, except that changing where it goes (dbType, "
                                + "connectionType, host, port, databaseName or sid) needs it again. Direct Salesforce: "
                                + "only dbType, connectionType or host; databaseName (the JWT user) changes without it. "
                                + "Direct BigQuery: the key file name goes nowhere, so no field asks for it again."));
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(CONNECTION, "Connects to a stored DB Source (id) with a trivial query and reports whether it "
                + "answered, how long it took and why not. values may carry unsaved connection fields to try over the "
                + "stored ones; the stored password is always used. Nothing is saved.");
    }

    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        if (!CONNECTION.equals(test)) {
            return SettingArea.super.test(scope, test, id, values);
        }
        SettingEdit edit = new SettingEdit(SettingEdit.UPDATE, id, values);
        if (edit.has(PASSWORD)) {
            throw SettingRefusal.invalid("A test takes no " + PASSWORD + ": it uses the stored password. To try a new "
                    + "password, save it with EditResources first, or type it with the Test button on the " + screen()
                    + ".");
        }
        List<String> known = fields().stream().map(SettingField::name).toList();
        for (String field : values.keySet()) {
            if (!known.contains(field)) {
                throw SettingRefusal.invalid("area dbSources has no field `" + field + "`. Fields: " + known);
            }
        }
        DbSource stored = stored(edit);
        DbSource draft = merged(copyOf(stored), edit);
        if (draft.getConnectionType() == null) {
            draft.setConnectionType(stored.getConnectionType());
        }
        DbSourceService.normalizeSalesforceCoordinate(draft);
        if (draft.getDbType() == null) {
            throw SettingRefusal.invalid("dbType cannot be emptied: one of " + DB_TYPES);
        }
        requireReachable(draft);
        // 같은 판정으로 tester 도 실패를 돌려주지만 그 문구는 한국어다 — 저장된 비밀번호를 다른 곳으로 보내지 않는다는 규칙을 먼저 영어로.
        if (!draft.usesFilePathCoordinate() && !stored.sameTarget(draft)) {
            throw SettingRefusal.invalid("These values change where the stored password goes (dbType, connectionType, "
                    + "host, port, databaseName or sid; direct Salesforce: host only), so the stored password is not "
                    + "sent there. The person tests it with the Test button on the " + screen() + ", typing the password.");
        }
        ConnectivityTestResult r = connectionTester.test(draft, stored.getId(), scope.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dbSource", label(stored));
        out.put("connected", r.ok());
        out.put("elapsedMs", r.latencyMs());
        if (r.message() != null) {
            out.put(r.ok() ? "note" : "failure", withoutPassword(r.message(), stored.dbUserPwAsStored()));
        }
        if (r.warning() != null) {
            out.put("warning", r.warning());
        }
        return out;
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DbSourceResponseDto dto : dbSourceService.getConnections(scope.userId())) {
            rows.add(row(dto));
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        return switch (edit.op()) {
            case SettingEdit.ADD -> planAdd(edit);
            case SettingEdit.UPDATE -> planUpdate(edit);
            default -> planStatus(edit);
        };
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        DbSourceResponseDto saved = switch (edit.op()) {
            case SettingEdit.ADD -> {
                DbSource draft = merged(new DbSource(), edit);
                draft.setDbUserPw(password(edit, secrets, draft.getDbUserId()));
                yield dbSourceService.createConnection(draft);
            }
            case SettingEdit.UPDATE -> {
                DbSource stored = stored(edit);
                DbSource request = merged(copyOf(stored), edit);
                // null 은 저장된 값을 둔다 — 화면이 칸을 비워 보내는 것과 같다.
                request.setDbUserPw(password(edit, secrets, request.getDbUserId()));
                yield dbSourceService.updateConnection(scope.userId(), stored.getId(), request);
            }
            case SettingEdit.ENABLE -> dbSourceService.activateConnection(scope.userId(), stored(edit).getId());
            default -> dbSourceService.deactivateConnection(scope.userId(), stored(edit).getId());
        };
        Map<String, Object> out = row(saved);
        if (saved.getWarnings() != null && saved.getWarnings().contains(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED)) {
            out.put("warning", "Saved, but databaseName (the catalog) is empty, so table names go to the gateway "
                    + "without a catalog. Fill it if the gateway expects catalog-qualified names.");
        }
        return out;
    }

    private SettingPlan planAdd(SettingEdit edit) {
        if (edit.text("dbType") == null) {
            throw SettingRefusal.missing("dbType is required to register a DB Source: one of " + DB_TYPES);
        }
        DbSource draft = merged(new DbSource(), edit);
        if (draft.getConnectionType() == null) {
            draft.setConnectionType(ConnectionType.JDBC);
        }
        requireReachable(draft);
        List<Change> changes = new ArrayList<>();
        for (String field : edit.values().keySet()) {
            if (!PASSWORD.equals(field)) {
                changes.add(Change.of(field, null, shown(field, valueOf(draft, field))));
            }
        }
        sealedChange(edit, draft.getDbUserId(), CardValue.NONE).ifPresent(changes::add);
        return SettingPlan.of(DbSourceDisplay.url(DbSourceService.coordinateOf(draft)), changes)
                .effect(Said.all(Said.of("effect.dbSources.add"), Said.of("effect.dbSources.notTested"),
                        unqualifiedSchema(draft))).forAgent(TEST_AFTER);
    }

    private SettingPlan planUpdate(SettingEdit edit) {
        DbSource stored = stored(edit);
        DbSource next = merged(copyOf(stored), edit);
        // 저장도 비운 연결 방식을 저장된 값으로 읽는다 — 같은 대상 판정이 저장과 갈리지 않게 먼저 채운다.
        if (next.getConnectionType() == null) {
            next.setConnectionType(stored.getConnectionType());
        }
        DbSourceService.normalizeSalesforceCoordinate(next);
        if (next.getDbType() == null) {
            throw SettingRefusal.invalid("dbType cannot be emptied: one of " + DB_TYPES);
        }
        requireReachable(next);
        if (!edit.has(PASSWORD) && !next.usesFilePathCoordinate() && !stored.sameTarget(next)) {
            throw SettingRefusal.missing("This changes where the stored password goes (dbType, connectionType, host, "
                    + "port, databaseName or sid; direct Salesforce: host only), so the password is needed again: "
                    + "pass dbUserPw as {\"secret\": true} for the person to type on the card.");
        }
        DbTransport.Support switchable = next.transport().support(DbTransport.Operation.SESSION_SUBJECT_SWITCH);
        if (Boolean.TRUE.equals(stored.getExecuteAsEnabled())
                && (!switchable.available() || !ExecuteAsSettingService.supports(next.getDbType()))) {
            throw SettingRefusal.invalid("Execute as subject is on for this DB Source, and it cannot stay on with "
                    + next.getDbType() + " over " + next.getConnectionType() + ". Turn it off first (area "
                    + "dbSourceExecuteAs).");
        }
        if (Boolean.TRUE.equals(stored.getWritesEnabled()) && (!next.supports(DbTransport.Operation.WRITE_TRANSACTION)
                || next.usesFilePathCoordinate())) {
            throw SettingRefusal.invalid("Writes are on for this DB Source, and they cannot stay on with "
                    + next.getDbType() + " over " + next.getConnectionType() + ". Turn them off first (area "
                    + "dbSourceWrites).");
        }
        List<Change> changes = new ArrayList<>();
        for (String field : edit.values().keySet()) {
            if (PASSWORD.equals(field)) {
                continue;
            }
            CardValue from = shown(field, valueOf(stored, field));
            CardValue to = shown(field, valueOf(next, field));
            if (!Objects.equals(from.raw(), to.raw())) {
                changes.add(Change.of(field, from, to));
            }
        }
        sealedChange(edit, next.getDbUserId(), CardValue.word("value.notShown")).ifPresent(changes::add);
        return SettingPlan.of(label(stored), changes)
                .effect(Said.all(Said.of("effect.dbSources.update", "universes",
                                universeService.universeIdsForDbConnection(stored.getId()).size()),
                        Said.of("effect.dbSources.notTested"), unqualifiedSchema(next))).forAgent(TEST_AFTER);
    }

    private SettingPlan planStatus(SettingEdit edit) {
        DbSource stored = stored(edit);
        boolean enable = SettingEdit.ENABLE.equals(edit.op());
        if (stored.isActive() == enable) {
            throw SettingRefusal.invalid("This DB Source is already " + (enable ? "active" : "inactive") + ".");
        }
        List<Long> universes = universeService.universeIdsForDbConnection(stored.getId());
        CardValue active = CardValue.word("value.active");
        CardValue inactive = CardValue.word("value.inactive");
        Said effect = enable ? Said.of("effect.dbSources.enable", "universes", universes.size())
                : Said.all(Said.of("effect.dbSources.disable", "universes", universes.size()),
                        universes.isEmpty() ? null : Said.of("effect.dbSources.usedBy", "ids", String.join(", ", universes.stream()
                                .map(String::valueOf).toList())));
        return SettingPlan.of(label(stored), List.of(Change.of("status", enable ? inactive : active,
                enable ? active : inactive))).effect(effect);
    }

    // 화면이 Schema 칸 아래 보이는 까닭과 같다 — transport 가 방언의 관례 기본 schema 를 쓰지 않는 위임 DB Source 에서만.
    private static Said unqualifiedSchema(DbSource draft) {
        if (!draft.isProxy() || draft.supports(DbTransport.Operation.DEFAULT_SCHEMA)
                || (draft.getSchemaName() != null && !draft.getSchemaName().isBlank())) {
            return null;
        }
        return Said.of("effect.dbSources.unqualifiedSchema");
    }

    // 봉인된 값은 카드를 세우기 전에 열어 슬롯까지 맞춘다 — 거절할 것은 사람이 누르기 전에 거절한다. 푼 비밀번호는 쓰지 않고 버린다.
    private Optional<Change> sealedChange(SettingEdit edit, String login, CardValue before) {
        String sealed = sealedValue(edit);
        if (sealed == null) {
            return Optional.empty();
        }
        openSealed(sealed, login);
        return Optional.of(Change.of(PASSWORD, before, CardValue.word("value.sealed", "bytes",
                AgeMessage.size(sealed))));
    }

    private static String sealedValue(SettingEdit edit) {
        return edit.value(PASSWORD) instanceof String s && AgeMessage.looksArmored(s) ? s : null;
    }

    private SealedPasswordOpener.Opened openSealed(String sealed, String login) {
        try {
            return sealedPasswords.open(sealed, login);
        } catch (SealedPasswordOpener.Rejected r) {
            throw SettingRefusal.invalid(r.getMessage());
        }
    }

    // 봉인된 값이면 풀어서 평소의 비밀번호로 저장한다 — 봉인 값 자체를 저장하지 않는다(SEC-I1 이 그 뒤를 맡는다).
    private String password(SettingEdit edit, Map<String, String> secrets, String login) {
        String sealed = sealedValue(edit);
        if (sealed == null) {
            return secrets.get(PASSWORD);
        }
        SealedPasswordOpener.Opened opened = openSealed(sealed, login);
        ToolAuditNote.add(PASSWORD + " came from a sealed value (slot " + opened.slot() + ")");
        return opened.password();
    }

    private DbSource stored(SettingEdit edit) {
        Long id = parseId(edit.id());
        return dbSourceService.findById(id).orElseThrow(() -> SettingRefusal.notFound("DB Source", edit.id()));
    }

    private static Long parseId(String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a DB Source id ReadResources returned for area dbSources.");
        }
        try {
            return Long.valueOf(id.trim());
        } catch (NumberFormatException e) {
            throw SettingRefusal.notFound("DB Source", id);
        }
    }

    // 화면의 저장과 같은 모양 — 저장된 행의 칸 위에 준 칸만 얹는다. 비밀번호는 싣지 않는다(apply 가 카드의 값으로 채운다).
    private static DbSource copyOf(DbSource stored) {
        return DbSource.builder()
                .dbType(stored.getDbType()).connectionType(stored.getConnectionType())
                .host(stored.getHost()).port(stored.getPort()).databaseName(stored.getDatabaseName())
                .schemaName(stored.getSchemaName()).sid(stored.getSid()).dbUserId(stored.getDbUserId())
                .build();
    }

    private static DbSource merged(DbSource base, SettingEdit edit) {
        if (edit.has("dbType")) {
            base.setDbType(enumValue(DbType.class, "dbType", edit.text("dbType"), DB_TYPES));
        }
        if (edit.has("connectionType")) {
            base.setConnectionType(enumValue(ConnectionType.class, "connectionType", edit.text("connectionType"),
                    CONNECTION_TYPES));
        }
        if (edit.has("host")) {
            base.setHost(edit.text("host"));
        }
        if (edit.has("port")) {
            base.setPort(port(edit.value("port")));
        }
        if (edit.has("databaseName")) {
            base.setDatabaseName(edit.text("databaseName"));
        }
        if (edit.has("schemaName")) {
            base.setSchemaName(edit.text("schemaName"));
        }
        if (edit.has("sid")) {
            base.setSid(edit.text("sid"));
        }
        if (edit.has("dbUserId")) {
            base.setDbUserId(edit.text("dbUserId"));
        }
        return base;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String field, String value, List<String> allowed) {
        if (value == null) {
            return null;
        }
        if (!allowed.contains(value)) {
            throw SettingRefusal.invalid(field + " `" + value + "` is not one of " + allowed);
        }
        return Enum.valueOf(type, value);
    }

    private static Integer port(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("port must be an integer, not `" + value + "`");
        }
    }

    // 저장이 같은 판정으로 거절한다 — 그 문구는 한국어라 여기서 영어로 먼저 말한다.
    private static void requireReachable(DbSource draft) {
        if (draft.isReachable()) {
            return;
        }
        String jar = JdbcDialectConfig.runtimeDriverJar(draft.getDbType());
        throw SettingRefusal.invalid(draft.getDbType() + " cannot be reached directly (JDBC) in this deployment: "
                + (jar != null ? "its driver " + jar + " is not in the driver folder (QUVI_JDBC_DRIVER_DIR; put it "
                        + "there and restart this server), " : "no direct driver ships with it, ")
                + "or use connectionType PROXY.");
    }

    private static Object valueOf(DbSource c, String field) {
        return switch (field) {
            case "dbType" -> c.getDbType();
            case "connectionType" -> c.getConnectionType();
            case "host" -> c.getHost();
            case "port" -> c.getPort();
            case "databaseName" -> c.getDatabaseName();
            case "schemaName" -> c.getSchemaName();
            case "sid" -> c.getSid();
            case "dbUserId" -> c.getDbUserId();
            default -> null;
        };
    }

    // dbType·connectionType 만 정해진 값이고 나머지는 사람이 적은 값이다.
    private static CardValue shown(String field, Object v) {
        return v == null || String.valueOf(v).isBlank() ? CardValue.NONE
                : v instanceof Enum<?> ? CardValue.code(field, v) : CardValue.of(v);
    }

    // 드라이버·게이트웨이의 실패 문구가 보낸 값을 되읊어도 대화에 남지 않게.
    private static String withoutPassword(String message, String password) {
        return password == null || password.isBlank() ? message : message.replace(password, "***");
    }

    private String label(DbSource stored) {
        return dbSourceService.labelsByConnectionId().getOrDefault(stored.getId(),
                DbSourceDisplay.url(DbSourceService.coordinateOf(stored)));
    }

    private Map<String, Object> row(DbSourceResponseDto dto) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(dto.getId()));
        row.put("label", dto.getLabel());
        row.put("dbType", dto.getDbType());
        row.put("connectionType", dto.getConnectionType());
        row.put("host", dto.getHost());
        row.put("port", dto.getPort());
        row.put("databaseName", dto.getDatabaseName());
        row.put("schemaName", dto.getSchemaName());
        row.put("sid", dto.getSid());
        row.put("dbUserId", dto.getDbUserId());
        // 응답 DTO 는 이미 가린 값을 싣는다 — 그래도 값 대신 있는지만 옮긴다.
        row.put("dbUserPwSet", dto.getDbUserPw() != null);
        row.put("active", Objects.requireNonNullElse(dto.getActive(), Boolean.TRUE));
        row.put("usedByUniverseIds", universeService.universeIdsForDbConnection(dto.getId()));
        return row;
    }
}
