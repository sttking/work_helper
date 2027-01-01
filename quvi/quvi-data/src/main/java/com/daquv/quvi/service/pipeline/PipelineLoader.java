package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Aggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.service.pipeline.RecordTransformer.ChildRow;
import com.daquv.quvi.service.pipeline.RecordTransformer.Record;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Stream 하나의 변환한 행을 대상에 싣는다. 어느 Sync Mode 든 곁의 새 테이블을 채우고 — 바꾸는 방식이면 대상의 행을 먼저 복사해 그
 * 위에서 바꾸고 — 검사가 지난 뒤에야 바꿔 끼운다(DP-I3). 실패하면 새 테이블만 지워지고 대상은 그대로다. 바꿔 끼우며 비켜 둔 테이블은
 * 세대로 남고, 되돌리기는 가장 늦은 세대를 다시 바꿔 끼운다(DP-I12). 목록에 없는 테이블에는 쓰지 않는다(DP-I2). 사람이 이어받은
 * 테이블은 바꿔 끼우지 않고 그 테이블 자체에 싣는다 — 세대는 없다.
 *
 * <p>여기 나가는 문장은 모두 이 class 가 정의의 이름·type 으로 조립한 것이다 — 정의 안의 글이 문장으로 나가는 자리는 없다.
 */
@Slf4j
public final class PipelineLoader {

    /** 대상에 만든 것의 목록 — 만들기 전에 넣고, 지운 뒤에 뺀다(DP-I4). 이름은 저장된 모양(소문자)이다. */
    public interface Registry {
        boolean isListed(String schema, String table);

        void listTable(String schema, String table);

        /** 이어받은 테이블을 목록에 다시 올린다 — QUVI 가 만든 것이 아니니 만든 일로 남기지 않는다. */
        void listAdopted(String schema, String table);

        void unlistTable(String schema, String table);

        /** 바꿔 끼운 뒤 남기지 않는 옛 테이블을 대상에서 지웠다 — 적재가 쓰고 치우는 테이블에는 부르지 않는다. */
        void generationDropped(String schema, String table);

        void listSchema(String schema);

        void unlistSchema(String schema);

        /** 세대로 비켜 둔 시각 — 세대가 아니거나 목록에 없으면 null. */
        LocalDateTime setAsideAt(String schema, String table);

        /** 목록에 넣고(없으면) 세대로 비켜 둔 시각을 적는다. */
        void markSetAside(String schema, String table, LocalDateTime at);
    }

    static final String FRESH_SUFFIX = "_qpn";
    static final String ASIDE_SUFFIX = "_qpo";
    static final String STAGING_SUFFIX = "_qps";
    static final String GENERATION_SUFFIX = "_qg";
    /** 세대 이름의 끝자리 0–9 — 바꿔 끼우는 동안 하나가 더 있어야 하므로 남기는 세대는 9 를 넘지 않는다. */
    public static final int MAX_GENERATIONS = 9;
    public static final String RUN_ID_COLUMN = "quvi_run_id";
    public static final String VALID_FROM = "valid_from";
    public static final String VALID_TO = "valid_to";
    public static final String POSITION_PREFIX = "quvi_pos";
    /** 암호화해 싣는 칸은 gateway 가 돌려준 글이라 원천의 type 이 아니라 이 길이의 TEXT 다. */
    public static final int ENCRYPTED_LENGTH = 1000;
    private static final int BATCH = 1000;

    private final TargetDialect dialect;
    private final Connection conn;
    private final Registry registry;
    private final Map<String, Long> childRows = new LinkedHashMap<>();

    public PipelineLoader(TargetDialect dialect, Connection conn, Registry registry) {
        this.dialect = dialect;
        this.conn = conn;
        this.registry = registry;
    }

    /** 자식 테이블 하나 — {@code depth} 는 뿌리 레코드에서 배열 몇 겹 안인가(1 부터). */
    public record ChildTable(String table, int depth, List<Column> columns) {
    }

    /**
     * Stream 하나의 적재. {@code columns} 와 자식의 칸은 싣는 칸(load·load encrypted)이고, 행의 값도 그 차례다. {@code generations}
     * 는 남길 세대 수(0–{@link #MAX_GENERATIONS}) — {@code adopted} 면 쓰지 않는다. {@code widen} 은 이어받은 테이블에 없는 정의의
     * 칸을 더할지다(아니면 그 Stream 이 실패한다).
     */
    public record Plan(SyncMode mode, String schema, String table, List<Column> columns, List<String> keyColumns,
                       String cursorColumn, String dateColumn, List<ChildTable> children, int generations,
                       boolean adopted, boolean widen) {

        public Plan(SyncMode mode, String schema, String table, List<Column> columns, List<String> keyColumns,
                    String cursorColumn, String dateColumn, List<ChildTable> children, int generations) {
            this(mode, schema, table, columns, keyColumns, cursorColumn, dateColumn, children, generations, false, false);
        }

        List<String> family() {
            List<String> out = new ArrayList<>();
            out.add(table);
            for (ChildTable c : children) out.add(c.table());
            return out;
        }
    }

    /**
     * @param loadTime     history 의 valid_from·valid_to — 초 아래는 버린다(초까지만 담는 엔진에서 견줌이 어긋나지 않게)
     * @param replayOfRunId 이번 적재가 대신하는 실행 — replay 의 원본 실행, 같은 기간을 앞서 backfill 한 실행. incremental append
     *                      는 그 실행이 실은 행을 지우고 그 실행을 실어 다시 싣는다
     * @param fresh        대상의 행을 옮겨 담지 않고 이번 실행의 행만으로 채운다(reset) — Sync Mode 의 칸 모양은 그대로다
     * @param quarantined  이번 실행이 격리한 레코드의 key — 부르는 쪽이 pages 를 넘기며 채우므로 pages 를 다 읽은 뒤에만 읽는다
     */
    public record Context(LocalDate runDate, long runId, Long replayOfRunId, LocalDateTime loadTime, boolean fresh,
                          QuarantinedKeys quarantined) {

        public Context(LocalDate runDate, long runId, Long replayOfRunId, LocalDateTime loadTime) {
            this(runDate, runId, replayOfRunId, loadTime, false, new QuarantinedKeys());
        }

        long carriedRunId() {
            return replayOfRunId != null ? replayOfRunId : runId;
        }
    }

    /** 격리한 레코드의 key — 받았으나 싣지 않은 key 라, history 가 원천에서 사라진 key 로 보지 않게 한다. */
    public static final class QuarantinedKeys {
        private final List<Record> keys = new ArrayList<>();
        private boolean unread;

        /** @param key 칸 차례의 행에 key 칸만 채운 것, key 를 읽지 못했으면 null */
        public void add(Object[] key) {
            if (key == null) unread = true;
            else keys.add(new Record(key, List.of()));
        }

        boolean unread() {
            return unread;
        }
    }

    /** 새 테이블을 다 채운 뒤, 바꿔 끼우기 전 — 던지면 바꿔 끼우지 않는다(DP-I11·DP-I18). {@code previousRows} 는 대상이 없으면 null. */
    public interface BeforeSwap {
        void check(long newRows, Long previousRows);
    }

    /** @return 이번 실행이 실은 레코드 수(같은 key 는 하나로 센다) */
    public long load(Plan p, Context ctx, Iterator<List<Record>> pages, BeforeSwap check) throws SQLException {
        conn.setAutoCommit(true);
        ensureSchema(p.schema());
        if (p.adopted()) return loadInPlace(p, ctx, pages, check);
        List<String> family = p.family();
        for (String t : family) putAsideBack(p.schema(), t);
        for (String t : family) {
            if (exists(p.schema(), t) && !registry.isListed(p.schema(), t)) {
                throw new PipelineRunFailure("대상 테이블 " + dialect.qualified(p.schema(), t)
                        + " 은(는) QUVI 가 만든 것이 아니라 싣지 않습니다.");
            }
        }
        boolean rootExists = exists(p.schema(), p.table());
        for (String t : family) {
            dropLeftover(p.schema(), t + FRESH_SUFFIX);
            dropLeftover(p.schema(), t + STAGING_SUFFIX);
            dropLeftover(p.schema(), t + ASIDE_SUFFIX);
        }
        try {
            create(p.schema(), p.table() + FRESH_SUFFIX, rootColumns(p));
            for (ChildTable c : p.children()) create(p.schema(), c.table() + FRESH_SUFFIX, childColumns(p, c, true));
            if (rootExists && p.mode() != SyncMode.FULL_REFRESH_OVERWRITE && !ctx.fresh()) {
                copyInto(p.schema(), p.table(), p.table() + FRESH_SUFFIX, rootColumns(p));
                for (ChildTable c : p.children()) {
                    if (exists(p.schema(), c.table())) {
                        copyInto(p.schema(), c.table(), c.table() + FRESH_SUFFIX, childColumns(p, c, true));
                    }
                }
            }
            long rows = switch (p.mode()) {
                case FULL_REFRESH_OVERWRITE, FULL_REFRESH_APPEND, INCREMENTAL_APPEND ->
                        fillAppending(p, ctx, pages, FRESH_SUFFIX, true);
                case INCREMENTAL_DEDUP -> fillDedup(p, pages, FRESH_SUFFIX, true);
                case HISTORY -> fillHistory(p, ctx, pages);
            };
            Long previous = rootExists ? count(p.schema(), p.table()) : null;
            check.check(count(p.schema(), p.table() + FRESH_SUFFIX), previous);
            childRows.clear();
            for (ChildTable c : p.children()) childRows.put(c.table(), count(p.schema(), c.table() + FRESH_SUFFIX));
            swapFamily(p, family);
            return rows;
        } catch (SQLException | RuntimeException e) {
            for (String t : family) {
                dropQuietly(p.schema(), t + FRESH_SUFFIX);
                dropQuietly(p.schema(), t + STAGING_SUFFIX);
            }
            throw e;
        }
    }

    /** 바로 앞 {@link #load} 가 바꿔 끼운 자식 테이블마다 그 행 수 — 정의의 이름으로. 실패한 load 뒤에는 읽지 않는다. */
    public Map<String, Long> childRows() {
        return Collections.unmodifiableMap(childRows);
    }

    // ===== 이어받은 테이블 =====

    // 이어받은 테이블은 바꿔 끼우지 않는다 — 이름·칸 type·index·권한·주석·그 위의 view 가 그 테이블에 붙어 있고, 그것이 사람이 그
    // 테이블을 고른 까닭이다. 바꿔 끼우면 그것들이 비켜 둔 옛 테이블을 따라가거나 사라진다.
    private long loadInPlace(Plan p, Context ctx, Iterator<List<Record>> pages, BeforeSwap check) throws SQLException {
        if (!p.children().isEmpty()) {
            // 자식 테이블은 부모와 한 번에 바꿔 끼워야 함께 바뀐다 — 제자리 적재와 같이 갈 수 없다.
            throw new PipelineRunFailure("기존 테이블에 싣는 Stream " + p.table() + " 은(는) 자식 테이블을 둘 수 없습니다.");
        }
        String table = p.table();
        putAsideBack(p.schema(), table);
        dropLeftover(p.schema(), table + FRESH_SUFFIX);
        dropLeftover(p.schema(), table + STAGING_SUFFIX);
        boolean existed = exists(p.schema(), table);
        if (existed) {
            // 저장이 목록에 올렸다 — 그 뒤 목록에서 빠졌어도 표시가 그 테이블에 싣는 승인이다.
            registry.listAdopted(p.schema(), table);
            addMissingColumns(p);
        } else {
            // 이어받은 테이블이 사라졌으면 Pipeline Object 처럼 만들어 그 자리에 계속 싣는다.
            create(p.schema(), table, rootColumns(p));
        }
        try {
            return dialect.transactionalDml() ? loadInOneTransaction(p, ctx, pages, check, existed)
                    : loadByExchange(p, pages, check, existed);
        } catch (SQLException e) {
            // 칸 type 은 테이블의 것이라 값이 거절되면 고칠 곳은 그 테이블이나 매핑이다 — 운영자가 그 사유를 봐야 하니 데이터베이스의
            // 문장을 그대로 싣는다(정해진 서버 오류 문구로 가리지 않는다).
            throw new PipelineRunFailure("테이블 " + dialect.qualified(p.schema(), table) + " 에 싣지 못했습니다: "
                    + databaseReason(e), e);
        }
    }

    // 묶음 실행의 실패는 driver 에 따라 넣던 문장과 값을 앞에 붙이고, 데이터베이스가 말한 사유는 다음 예외에 둔다.
    private static String databaseReason(SQLException e) {
        SQLException next = e instanceof BatchUpdateException ? e.getNextException() : null;
        return (next != null ? next : e).getMessage();
    }

    // 테이블에만 있는 칸은 두고(새 행은 기본값·null), 정의에만 있는 칸은 widen 이면 더하고 아니면 실패한다. Sync Mode 가 붙이는 칸
    // (실행 날짜·실은 실행·valid_from·valid_to)은 그것 없이는 다시 실어도 같은 테이블이 되지 않아 늘 더한다. 칸 type 은 테이블의 것이다.
    private void addMissingColumns(Plan p) throws SQLException {
        Set<String> present = columnsOf(p.schema(), p.table());
        Set<String> bookkeeping = new HashSet<>();
        for (Column c : extras(p)) bookkeeping.add(c.name().toLowerCase(Locale.ROOT));
        List<Column> missing = new ArrayList<>();
        List<String> mapped = new ArrayList<>();
        for (Column c : rootColumns(p)) {
            String n = c.name().toLowerCase(Locale.ROOT);
            if (present.contains(n)) continue;
            missing.add(c);
            if (!bookkeeping.contains(n)) mapped.add(c.name());
        }
        if (!mapped.isEmpty() && !p.widen()) {
            throw new PipelineRunFailure(missingColumnsReason(dialect.qualified(p.schema(), p.table()), mapped));
        }
        String qualified = dialect.qualified(p.schema(), p.table());
        for (Column c : missing) exec(dialect.addColumn(qualified, dialect.columnDef(dialect.quote(c.name()), dialect.typeOf(c))));
    }

    static String missingColumnsReason(String qualifiedTable, List<String> columns) {
        return "정의의 칸 " + String.join(", ", columns) + " 이(가) 테이블 " + qualifiedTable + " 에 없습니다 — 테이블에 그 칸을 "
                + "더하거나 Stream 의 schema change policy 를 widen 으로 두면 실행이 더합니다.";
    }

    /** {@code columns} 중 테이블에 없는 칸의 이름 — 정의의 차례대로. */
    public List<String> missingColumns(String schema, String table, List<Column> columns) throws SQLException {
        Set<String> present = columnsOf(schema, table);
        List<String> out = new ArrayList<>();
        for (Column c : columns) {
            if (!present.contains(c.name().toLowerCase(Locale.ROOT))) out.add(c.name());
        }
        return out;
    }

    // 그 테이블 위의 한 트랜잭션 — 행 수 검사까지 지나야 commit 하고, 실패하면 되돌려 테이블이 실행 전 그대로다. DDL 은 엔진에 따라
    // 트랜잭션을 끝내므로(칸 더하기·준비 테이블) 그 앞에 마친다.
    private long loadInOneTransaction(Plan p, Context ctx, Iterator<List<Record>> pages, BeforeSwap check,
                                      boolean existed) throws SQLException {
        String target = dialect.qualified(p.schema(), p.table());
        boolean history = p.mode() == SyncMode.HISTORY;
        try {
            if (history) stageHistory(p, ctx, pages);
            conn.setAutoCommit(false);
            Long previous = existed ? count(p.schema(), p.table()) : null;
            // reset 은 테이블을 이번 실행의 행만으로 다시 채운다.
            if (p.mode() == SyncMode.FULL_REFRESH_OVERWRITE || ctx.fresh()) exec("DELETE FROM " + target);
            long rows = switch (p.mode()) {
                case FULL_REFRESH_OVERWRITE, FULL_REFRESH_APPEND, INCREMENTAL_APPEND -> fillAppending(p, ctx, pages, "", false);
                case INCREMENTAL_DEDUP -> fillDedup(p, pages, "", false);
                case HISTORY -> applyHistory(p, ctx, "");
            };
            check.check(count(p.schema(), p.table()), previous);
            conn.commit();
            return rows;
        } catch (SQLException | RuntimeException e) {
            try {
                if (!conn.getAutoCommit()) conn.rollback();
            } catch (SQLException ignored) {
                // 원래 실패를 보인다.
            }
            throw e;
        } finally {
            conn.setAutoCommit(true);
            if (history) {
                dropQuietly(p.schema(), p.table() + STAGING_SUFFIX);
                dropQuietly(p.schema(), p.table() + FRESH_SUFFIX);
            }
        }
    }

    // 트랜잭션 없는 엔진(full refresh overwrite 만) — 테이블의 구조(칸 type·engine·정렬 key)를 그대로 본뜬 새 테이블을 채워 한 문장으로
    // 맞바꾸고 옛 내용은 지운다. 이름은 그대로라 그 이름에 걸린 권한·view 가 남는다.
    private long loadByExchange(Plan p, Iterator<List<Record>> pages, BeforeSwap check, boolean existed)
            throws SQLException {
        if (p.mode() != SyncMode.FULL_REFRESH_OVERWRITE) {
            throw new PipelineRunFailure("이 대상은 쓰기를 한 트랜잭션에 묶지 못해 full refresh overwrite 만 실을 수 있습니다.");
        }
        String fresh = p.table() + FRESH_SUFFIX;
        String like = dialect.createTableLike(p.schema(), p.table(), fresh)
                .orElseThrow(() -> new PipelineRunFailure("이 대상에서는 기존 테이블에 싣지 못합니다."));
        String exchange = dialect.atomicSwap(p.schema(), fresh, p.table(), null)
                .orElseThrow(() -> new PipelineRunFailure("이 대상에서는 기존 테이블에 싣지 못합니다."));
        long rows;
        registry.listTable(p.schema(), fresh);
        try {
            exec(like);
            rows = insert(p, FRESH_SUFFIX, true, new Object[0], pages, true);
            check.check(count(p.schema(), fresh), existed ? count(p.schema(), p.table()) : null);
            exec(exchange);
        } catch (SQLException | RuntimeException e) {
            dropQuietly(p.schema(), fresh);
            throw e;
        }
        // 맞바꾼 뒤 새 테이블 이름 쪽에 옛 내용이 있다.
        dropQuietly(p.schema(), fresh);
        return rows;
    }

    // ===== 채우기 =====

    private long fillAppending(Plan p, Context ctx, Iterator<List<Record>> pages, String suffix, boolean ownsTransaction)
            throws SQLException {
        Object[] extras = switch (p.mode()) {
            case FULL_REFRESH_APPEND -> new Object[]{ctx.runDate()};
            case INCREMENTAL_APPEND -> new Object[]{ctx.carriedRunId()};
            default -> new Object[0];
        };
        if (p.mode() == SyncMode.FULL_REFRESH_APPEND) {
            deleteWhere(p, suffix, p.dateColumn(), NeutralType.DATE, ctx.runDate());
        } else if (p.mode() == SyncMode.INCREMENTAL_APPEND && ctx.replayOfRunId() != null) {
            deleteWhere(p, suffix, RUN_ID_COLUMN, NeutralType.BIGINT, ctx.replayOfRunId());
        }
        return insert(p, suffix, true, extras, pages, ownsTransaction);
    }

    private void deleteWhere(Plan p, String suffix, String column, NeutralType type, Object value) throws SQLException {
        for (String t : p.family()) {
            try (PreparedStatement del = conn.prepareStatement("DELETE FROM "
                    + dialect.qualified(p.schema(), t + suffix) + " WHERE " + dialect.quote(column) + " = ?")) {
                bind(del, 1, type, value);
                del.executeUpdate();
            }
        }
    }

    /** @param ownsTransaction false 면 부르는 쪽의 트랜잭션 안이다 — commit·rollback·autocommit 을 건드리지 않는다 */
    private long fillDedup(Plan p, Iterator<List<Record>> pages, String suffix, boolean ownsTransaction)
            throws SQLException {
        Map<List<Object>, Record> byKey = latestByKey(p, pages);
        List<Column> keys = keyColumns(p);
        StringBuilder where = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) where.append(" AND ");
            where.append(dialect.quote(keys.get(i).name())).append(" = ?");
        }
        List<PreparedStatement> deletes = new ArrayList<>();
        if (ownsTransaction) conn.setAutoCommit(false);
        try {
            for (String t : p.family()) {
                deletes.add(conn.prepareStatement("DELETE FROM " + dialect.qualified(p.schema(), t + suffix)
                        + " WHERE " + where));
            }
            int pending = 0;
            for (List<Object> key : byKey.keySet()) {
                for (PreparedStatement del : deletes) {
                    for (int i = 0; i < keys.size(); i++) bind(del, i + 1, keys.get(i).type(), key.get(i));
                    del.addBatch();
                }
                if (++pending >= BATCH) {
                    for (PreparedStatement del : deletes) del.executeBatch();
                    pending = 0;
                }
            }
            if (pending > 0) {
                for (PreparedStatement del : deletes) del.executeBatch();
            }
            if (ownsTransaction) conn.commit();
        } finally {
            for (PreparedStatement del : deletes) del.close();
            if (ownsTransaction) conn.setAutoCommit(true);
        }
        insert(p, suffix, true, new Object[0], List.<List<Record>>of(new ArrayList<>(byKey.values())).iterator(),
                ownsTransaction);
        return byKey.size();
    }

    private long fillHistory(Plan p, Context ctx, Iterator<List<Record>> pages) throws SQLException {
        stageHistory(p, ctx, pages);
        long inserted;
        conn.setAutoCommit(false);
        try {
            inserted = applyHistory(p, ctx, FRESH_SUFFIX);
            conn.commit();
        } catch (SQLException | RuntimeException e) {
            try {
                conn.rollback();
            } catch (SQLException ignored) {
                // 원래 실패를 보인다 — 새 테이블은 호출자가 지운다.
            }
            throw e;
        } finally {
            conn.setAutoCommit(true);
        }
        for (String t : p.family()) dropQuietly(p.schema(), t + STAGING_SUFFIX);
        return inserted;
    }

    // 이번 실행의 key 마다 하나를 곁의 준비 테이블에 둔다 — 열린 행과 견주는 쪽이다.
    private void stageHistory(Plan p, Context ctx, Iterator<List<Record>> pages) throws SQLException {
        Map<List<Object>, Record> byKey = latestByKey(p, pages);
        if (p.adopted()) {
            // 이어받은 테이블의 칸 type 은 정의와 다를 수 있다 — 정의의 type 으로 두면 테이블이 반올림해 담은 값과 늘 달라, 바뀌지 않은
            // 레코드도 실행마다 닫고 연다.
            createLikeTarget(p, STAGING_SUFFIX, p.columns());
            if (closesKeysNotFetched(p, ctx)) stageQuarantinedKeys(p, ctx);
        } else {
            create(p.schema(), p.table() + STAGING_SUFFIX, physical(p.columns()));
        }
        for (ChildTable c : p.children()) create(p.schema(), c.table() + STAGING_SUFFIX, childColumns(p, c, false));
        insert(p, STAGING_SUFFIX, false, new Object[0], List.<List<Record>>of(new ArrayList<>(byKey.values())).iterator(),
                true);
    }

    // 통째로 받는 Stream 만 이번에 오지 않은 key 를 닫는다. 격리한 레코드의 key 를 읽지 못했으면 오지 않은 key 를 가릴 수 없어 닫지
    // 않는다. 잘못 닫은 행은 되돌아오지 않고, 닫지 않은 행은 다음 실행이 닫는다. pages 를 다 읽은 뒤에만 부른다.
    private static boolean closesKeysNotFetched(Plan p, Context ctx) {
        return p.cursorColumn() == null && !ctx.quarantined().unread();
    }

    // 이어받은 테이블을 본뜬 준비 테이블은 엔진에 따라 NOT NULL 도 따라와 key 만 있는 행을 받지 못한다 — key 칸만 본뜬 테이블에 따로
    // 둔다. 제자리 적재는 새 테이블을 쓰지 않아 그 이름이 비어 있다.
    private void stageQuarantinedKeys(Plan p, Context ctx) throws SQLException {
        List<Column> keys = new ArrayList<>();
        for (String k : p.keyColumns()) keys.add(p.columns().get(indexOf(p.columns(), k)));
        List<Record> rows = new ArrayList<>();
        for (Record r : ctx.quarantined().keys) {
            Object[] key = new Object[keys.size()];
            for (int i = 0; i < key.length; i++) key[i] = r.values()[indexOf(p.columns(), keys.get(i).name())];
            rows.add(new Record(key, List.of()));
        }
        createLikeTarget(p, FRESH_SUFFIX, keys);
        insert(new Plan(p.mode(), p.schema(), p.table(), keys, p.keyColumns(), null, null, List.of(), 0), FRESH_SUFFIX,
                false, new Object[0], List.of(rows).iterator(), true);
    }

    private void createLikeTarget(Plan p, String suffix, List<Column> columns) throws SQLException {
        registry.listTable(p.schema(), p.table() + suffix);
        exec(dialect.createTableOfColumns(dialect.qualified(p.schema(), p.table()),
                dialect.qualified(p.schema(), p.table() + suffix), names(columns)));
    }

    // 준비 테이블과 견줘 {@code suffix} 의 테이블(새 테이블이나 이어받은 테이블 자체)의 행을 닫고 연다 — 부르는 쪽의 트랜잭션 안이다.
    private long applyHistory(Plan p, Context ctx, String suffix) throws SQLException {
        Timestamp at = Timestamp.valueOf(ctx.loadTime().truncatedTo(ChronoUnit.SECONDS));
        String ts = dialect.typeOf(Column.of(VALID_FROM, NeutralType.TIMESTAMP, null, null, null, null, null));
        String fresh = dialect.qualified(p.schema(), p.table() + suffix);
        String staging = dialect.qualified(p.schema(), p.table() + STAGING_SUFFIX);
        List<String> keys = p.keyColumns();
        List<String> values = new ArrayList<>();
        for (Column c : p.columns()) {
            if (!keys.contains(c.name())) values.add(c.name());
        }
        String validTo = dialect.quote(VALID_TO);
        if (!values.isEmpty()) {
            StringBuilder differ = new StringBuilder();
            for (int i = 0; i < values.size(); i++) {
                String a = "quvi_s." + dialect.quote(values.get(i));
                String b = fresh + "." + dialect.quote(values.get(i));
                if (i > 0) differ.append(" OR ");
                // 한쪽만 null 이면 비교가 UNKNOWN 이라 NOT 으로 뒤집을 수 없다 — 다름을 직접 적는다.
                differ.append("(").append(a).append(" <> ").append(b).append(" OR (").append(a).append(" IS NULL AND ")
                        .append(b).append(" IS NOT NULL) OR (").append(a).append(" IS NOT NULL AND ").append(b)
                        .append(" IS NULL))");
            }
            // 열린 행과 값이 다른 key 의 열린 행을 닫는다.
            update("UPDATE " + fresh + " SET " + validTo + " = ? WHERE " + validTo + " IS NULL AND EXISTS (SELECT 1 FROM "
                    + staging + " quvi_s WHERE " + keyMatch(keys, "quvi_s", fresh) + " AND (" + differ + "))", at);
        }
        // 열린 행이 없는 key(새 key, 방금 닫은 key)에 새 열린 행.
        List<String> cols = names(physical(p.columns()));
        long inserted = update("INSERT INTO " + fresh + " (" + String.join(", ", cols) + ", " + dialect.quote(VALID_FROM)
                + ") SELECT " + prefixed("quvi_s", cols) + ", CAST(? AS " + ts + ") FROM " + staging + " quvi_s"
                + " WHERE NOT EXISTS (SELECT 1 FROM " + fresh + " quvi_f WHERE " + keyMatch(keys, "quvi_f", "quvi_s")
                + " AND quvi_f." + validTo + " IS NULL)", at);
        if (closesKeysNotFetched(p, ctx)) {
            String notQuarantined = "";
            if (p.adopted()) {
                notQuarantined = " AND NOT EXISTS (SELECT 1 FROM " + dialect.qualified(p.schema(), p.table() + FRESH_SUFFIX)
                        + " quvi_q WHERE " + keyMatch(keys, "quvi_q", fresh) + ")";
            } else {
                // 위의 두 문장이 준비 테이블을 다 읽은 뒤에 넣는다 — 먼저 넣으면 key 만 있는 행이 그 key 의 새 값으로 실린다.
                insert(p, STAGING_SUFFIX, false, new Object[0], List.of(ctx.quarantined().keys).iterator(), false);
            }
            update("UPDATE " + fresh + " SET " + validTo + " = ? WHERE " + validTo + " IS NULL AND NOT EXISTS (SELECT 1"
                    + " FROM " + staging + " quvi_s WHERE " + keyMatch(keys, "quvi_s", fresh) + ")" + notQuarantined, at);
        }
        for (ChildTable c : p.children()) {
            String childFresh = dialect.qualified(p.schema(), c.table() + suffix);
            String childStaging = dialect.qualified(p.schema(), c.table() + STAGING_SUFFIX);
            update("UPDATE " + childFresh + " SET " + validTo + " = ? WHERE " + validTo + " IS NULL AND EXISTS (SELECT 1"
                    + " FROM " + fresh + " quvi_p WHERE " + keyMatch(keys, "quvi_p", childFresh) + " AND quvi_p." + validTo
                    + " = ?)", at, at);
            List<String> childCols = names(childColumns(p, c, false));
            update("INSERT INTO " + childFresh + " (" + String.join(", ", childCols) + ", " + dialect.quote(VALID_FROM)
                    + ") SELECT " + prefixed("quvi_s", childCols) + ", CAST(? AS " + ts + ") FROM " + childStaging
                    + " quvi_s WHERE EXISTS (SELECT 1 FROM " + fresh + " quvi_p WHERE " + keyMatch(keys, "quvi_p", "quvi_s")
                    + " AND quvi_p." + dialect.quote(VALID_FROM) + " = ? AND quvi_p." + validTo + " IS NULL)", at, at);
        }
        return inserted;
    }

    private String keyMatch(List<String> keys, String left, String right) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) sb.append(" AND ");
            sb.append(left).append(".").append(dialect.quote(keys.get(i))).append(" = ").append(right).append(".")
                    .append(dialect.quote(keys.get(i)));
        }
        return sb.toString();
    }

    private String prefixed(String alias, List<String> quotedNames) {
        List<String> out = new ArrayList<>();
        for (String n : quotedNames) out.add(alias + "." + n);
        return String.join(", ", out);
    }

    private long update(String sql, Timestamp... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setTimestamp(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    // 같은 key 의 레코드는 cursor 값이 가장 큰 하나, 같으면 나중에 받은 것이 남는다.
    private Map<List<Object>, Record> latestByKey(Plan p, Iterator<List<Record>> pages) {
        List<Integer> keyIndex = new ArrayList<>();
        for (String k : p.keyColumns()) keyIndex.add(indexOf(p.columns(), k));
        int cursorIndex = p.cursorColumn() == null ? -1 : indexOf(p.columns(), p.cursorColumn());
        Map<List<Object>, Record> byKey = new LinkedHashMap<>();
        while (pages.hasNext()) {
            for (Record r : pages.next()) {
                List<Object> key = new ArrayList<>();
                for (int i : keyIndex) key.add(r.values()[i]);
                Record kept = byKey.get(key);
                if (kept != null && cursorIndex >= 0 && greater(kept.values()[cursorIndex], r.values()[cursorIndex])) {
                    continue;
                }
                byKey.remove(key);
                byKey.put(key, r);
            }
        }
        return byKey;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean greater(Object a, Object b) {
        if (a == null || b == null) return false;
        return a instanceof Comparable c && c.compareTo(b) > 0;
    }

    /**
     * 레코드들을 Stream 의 테이블과 자식 테이블에 넣는다 — {@code suffix} 는 새 테이블이나 곁의 준비 테이블, 빈 글이면 이어받은 테이블
     * 자체. {@code extras} 는 Sync Mode 가 모든 행에 붙이는 값(실행 날짜·실은 실행)이다. {@code ownsTransaction} 이 false 면 부르는
     * 쪽의 트랜잭션 안이다 — commit·rollback·autocommit 을 건드리지 않는다.
     */
    private long insert(Plan p, String suffix, boolean withExtras, Object[] extras, Iterator<List<Record>> pages,
                        boolean ownsTransaction) throws SQLException {
        List<Column> rootCols = withExtras ? rootColumns(p) : physical(p.columns());
        List<List<Column>> childCols = new ArrayList<>();
        for (ChildTable c : p.children()) childCols.add(childColumns(p, c, withExtras));
        List<Integer> keyIndex = new ArrayList<>();
        for (String k : p.keyColumns()) keyIndex.add(indexOf(p.columns(), k));
        long rows = 0;
        if (ownsTransaction) conn.setAutoCommit(false);
        List<PreparedStatement> childIns = new ArrayList<>();
        try (PreparedStatement rootIns = conn.prepareStatement(insertSql(p.schema(), p.table() + suffix, rootCols))) {
            for (int i = 0; i < p.children().size(); i++) {
                childIns.add(conn.prepareStatement(insertSql(p.schema(), p.children().get(i).table() + suffix,
                        childCols.get(i))));
            }
            int pending = 0;
            while (pages.hasNext()) {
                for (Record r : pages.next()) {
                    bindRow(rootIns, rootCols, concat(r.values(), withExtras ? extras : new Object[0]));
                    rootIns.addBatch();
                    rows++;
                    for (ChildRow cr : r.children()) {
                        Object[] keyValues = new Object[keyIndex.size()];
                        for (int i = 0; i < keyIndex.size(); i++) keyValues[i] = r.values()[keyIndex.get(i)];
                        Object[] positions = new Object[cr.positions().length];
                        for (int i = 0; i < positions.length; i++) positions[i] = cr.positions()[i];
                        PreparedStatement ps = childIns.get(cr.child());
                        bindRow(ps, childCols.get(cr.child()), concat(keyValues, positions, cr.values(),
                                withExtras ? extras : new Object[0]));
                        ps.addBatch();
                    }
                    if (++pending >= BATCH) {
                        rootIns.executeBatch();
                        for (PreparedStatement ps : childIns) ps.executeBatch();
                        if (ownsTransaction) conn.commit();
                        pending = 0;
                    }
                }
            }
            rootIns.executeBatch();
            for (PreparedStatement ps : childIns) ps.executeBatch();
            if (ownsTransaction) conn.commit();
        } catch (SQLException | RuntimeException e) {
            try {
                if (ownsTransaction) conn.rollback();
            } catch (SQLException ignored) {
                // 새 테이블은 호출자가 지운다.
            }
            throw e;
        } finally {
            for (PreparedStatement ps : childIns) ps.close();
            if (ownsTransaction) conn.setAutoCommit(true);
        }
        return rows;
    }

    private static Object[] concat(Object[]... parts) {
        int n = 0;
        for (Object[] a : parts) n += a.length;
        Object[] out = new Object[n];
        int at = 0;
        for (Object[] a : parts) {
            System.arraycopy(a, 0, out, at, a.length);
            at += a.length;
        }
        return out;
    }

    // ===== 칸 =====

    private List<Column> rootColumns(Plan p) {
        List<Column> out = new ArrayList<>(physical(p.columns()));
        out.addAll(extras(p));
        return out;
    }

    // 자식 행은 뿌리 레코드의 key 와 배열마다의 자리를 싣는다 — 뿌리 행이 바뀌거나 닫히면 그 key 의 자식 행이 함께 따른다.
    private List<Column> childColumns(Plan p, ChildTable c, boolean withExtras) {
        List<Column> out = new ArrayList<>(keyColumns(p));
        for (int d = 1; d <= c.depth(); d++) {
            out.add(Column.of(POSITION_PREFIX + d, NeutralType.INTEGER, null, null, null, null, null));
        }
        out.addAll(physical(c.columns()));
        if (withExtras) out.addAll(extras(p));
        return out;
    }

    private List<Column> keyColumns(Plan p) {
        List<Column> out = new ArrayList<>();
        for (String k : p.keyColumns()) out.add(physical(p.columns()).get(indexOf(p.columns(), k)));
        return out;
    }

    private static List<Column> extras(Plan p) {
        return switch (p.mode()) {
            case FULL_REFRESH_APPEND -> List.of(Column.of(p.dateColumn(), NeutralType.DATE, null, null, null, null, null));
            case INCREMENTAL_APPEND -> List.of(Column.of(RUN_ID_COLUMN, NeutralType.BIGINT, null, null, null, null, null));
            case HISTORY -> List.of(Column.of(VALID_FROM, NeutralType.TIMESTAMP, null, null, null, null, null),
                    Column.of(VALID_TO, NeutralType.TIMESTAMP, null, null, null, null, null));
            default -> List.of();
        };
    }

    /** 대상에 만드는 칸의 모양 — 암호화해 싣는 칸은 gateway 의 글을 담는 TEXT 다. */
    static List<Column> physical(List<Column> columns) {
        List<Column> out = new ArrayList<>();
        for (Column c : columns) {
            out.add(c.handlingOrLoad() == ColumnHandling.ENCRYPTED
                    ? Column.of(c.name(), NeutralType.TEXT, ENCRYPTED_LENGTH, null, null, null, null)
                    : Column.of(c.name(), c.type(), c.length(), c.precision(), c.scale(), null, null));
        }
        return out;
    }

    private List<String> names(List<Column> columns) {
        List<String> out = new ArrayList<>();
        for (Column c : columns) out.add(dialect.quote(c.name()));
        return out;
    }

    private void create(String schema, String table, List<Column> columns) throws SQLException {
        registry.listTable(schema, table);
        List<String> defs = new ArrayList<>();
        for (Column c : columns) defs.add(dialect.columnDef(dialect.quote(c.name()), dialect.typeOf(c)));
        exec(dialect.createTable(dialect.qualified(schema, table), defs));
    }

    // 대상에 있던 칸만 옮긴다 — 정의가 칸을 더했으면 그 칸은 옛 행에서 null 이고, 뺐으면 버려진다.
    private void copyInto(String schema, String from, String to, List<Column> toColumns) throws SQLException {
        Set<String> present = columnsOf(schema, from);
        List<String> common = new ArrayList<>();
        for (Column c : toColumns) {
            if (present.contains(c.name().toLowerCase(Locale.ROOT))) common.add(dialect.quote(c.name()));
        }
        if (common.isEmpty()) return;
        String cols = String.join(", ", common);
        exec("INSERT INTO " + dialect.qualified(schema, to) + " (" + cols + ") SELECT " + cols + " FROM "
                + dialect.qualified(schema, from));
    }

    private Set<String> columnsOf(String schema, String table) throws SQLException {
        Set<String> out = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM " + dialect.qualified(schema, table) + " WHERE 1 = 0")) {
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) out.add(md.getColumnName(i).toLowerCase(Locale.ROOT));
        }
        return out;
    }

    long count(String schema, String table) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + dialect.qualified(schema, table))) {
            rs.next();
            return rs.getLong(1);
        }
    }

    // ===== 바꿔 끼우기와 세대 =====

    // 하나가 바꿔 끼운 뒤 옛 테이블은 모두 바꿔 끼울 때까지 곁에 둔다 — 자식에서 실패하면 이미 바꾼 것을 되돌려, 부모만 새 데이터가
    // 되는 일이 없다(DP-I15).
    private record Swapped(String table, String aside, boolean existed, boolean wasListed) {
    }

    private void swapFamily(Plan p, List<String> family) throws SQLException {
        int keep = Math.max(0, Math.min(MAX_GENERATIONS, p.generations()));
        int slot = keep > 0 ? freeSlot(p.schema(), family) : -1;
        LocalDateTime now = LocalDateTime.now();
        List<Swapped> done = new ArrayList<>();
        try {
            for (String t : family) {
                boolean exists = exists(p.schema(), t);
                boolean wasListed = registry.isListed(p.schema(), t);
                String aside = slot >= 0 ? generation(t, slot) : t + ASIDE_SUFFIX;
                swap(p.schema(), t, aside, exists);
                done.add(new Swapped(t, aside, exists, wasListed));
                if (exists && slot >= 0) registry.markSetAside(p.schema(), aside, now);
            }
        } catch (SQLException | RuntimeException e) {
            for (int i = done.size() - 1; i >= 0; i--) unswap(p.schema(), done.get(i), e);
            throw e;
        }
        boolean setAside = false;
        for (Swapped s : done) {
            if (!s.existed()) continue;
            if (slot >= 0) setAside = true;
            else if (dropQuietly(p.schema(), s.aside())) registry.generationDropped(p.schema(), s.aside());
        }
        // 여기부터는 바꿔 끼운 뒤의 뒷정리다 — 대상은 이미 새 테이블이라, 오래된 세대를 지우지 못해도 Stream 은 실은 것으로 끝난다.
        if (setAside || keep == 0) prune(p.schema(), family, keep);
    }

    /** 새 테이블을 대상 자리에 넣는다. 대상이 있었으면 옛 테이블은 {@code aside} 에 목록에 올라 남는다 — 지우는 것은 부르는 쪽이다. */
    private void swap(String schema, String target, String aside, boolean exists) throws SQLException {
        String fresh = target + FRESH_SUFFIX;
        if (!exists) {
            boolean wasListed = registry.isListed(schema, target);
            registry.listTable(schema, target);
            try {
                exec(dialect.rename(schema, fresh, target));
            } catch (SQLException e) {
                if (!wasListed) registry.unlistTable(schema, target);
                dropQuietly(schema, fresh);
                throw e;
            }
            registry.unlistTable(schema, fresh);
            return;
        }
        Optional<String> atomic = dialect.atomicSwap(schema, fresh, target, aside);
        registry.listTable(schema, aside);
        if (atomic.isPresent() && dialect == TargetDialect.CLICKHOUSE) {
            try {
                exec(atomic.get());
            } catch (SQLException e) {
                registry.unlistTable(schema, aside);
                dropQuietly(schema, fresh);
                throw e;
            }
            // 맞바꾼 뒤 새 테이블 이름 쪽에 옛 데이터가 있다.
            try {
                exec(dialect.rename(schema, fresh, aside));
            } catch (SQLException e) {
                exec(atomic.get());
                registry.unlistTable(schema, aside);
                dropQuietly(schema, fresh);
                throw e;
            }
        } else if (atomic.isPresent()) {
            try {
                exec(atomic.get());
            } catch (SQLException e) {
                registry.unlistTable(schema, aside);
                dropQuietly(schema, fresh);
                throw e;
            }
        } else {
            exec(dialect.rename(schema, target, aside));
            try {
                exec(dialect.rename(schema, fresh, target));
            } catch (SQLException e) {
                // 옛 테이블을 제자리로 — 실패한 실행은 대상을 실행 전 그대로 둔다.
                exec(dialect.rename(schema, aside, target));
                registry.unlistTable(schema, aside);
                dropQuietly(schema, fresh);
                throw e;
            }
        }
        registry.unlistTable(schema, fresh);
    }

    // 바꿔 끼운 것 하나를 되돌린다. 되돌리기도 실패하면 대상이 빈 채 옛 테이블이 시각 없는 곁의 이름에 목록으로 남아, 다음 실행이
    // 먼저 제자리로 돌린다(putAsideBack) — 그래서 비켜 둔 시각부터 지운다.
    private void unswap(String schema, Swapped s, Exception cause) {
        String t = s.table();
        String parked = t + FRESH_SUFFIX;
        try {
            if (!s.existed()) {
                exec(dialect.dropTable(dialect.qualified(schema, t)));
                if (!s.wasListed()) registry.unlistTable(schema, t);
                return;
            }
            registry.markSetAside(schema, s.aside(), null);
            if (dialect == TargetDialect.CLICKHOUSE) {
                exec("EXCHANGE TABLES " + dialect.qualified(schema, s.aside()) + " AND " + dialect.qualified(schema, t));
                exec(dialect.dropTable(dialect.qualified(schema, s.aside())));
                registry.unlistTable(schema, s.aside());
                return;
            }
            registry.listTable(schema, parked);
            Optional<String> atomic = dialect.atomicSwap(schema, s.aside(), t, parked);
            if (atomic.isPresent()) {
                exec(atomic.get());
            } else {
                exec(dialect.rename(schema, t, parked));
                exec(dialect.rename(schema, s.aside(), t));
            }
            registry.unlistTable(schema, s.aside());
            exec(dialect.dropTable(dialect.qualified(schema, parked)));
            registry.unlistTable(schema, parked);
        } catch (SQLException | RuntimeException e) {
            cause.addSuppressed(e);
        }
    }

    /** 가장 늦은 세대를 대상 자리로 바꿔 끼운다. 비켜 나는 테이블이 그 세대 자리에 가장 늦은 세대로 남아, 다시 되돌리면 원래대로다. */
    public void revert(String schema, List<String> family) throws SQLException {
        conn.setAutoCommit(true);
        int slot = newestSlot(schema, family.get(0));
        if (slot < 0) {
            throw new PipelineRunFailure("되돌릴 세대가 없습니다.");
        }
        LocalDateTime now = LocalDateTime.now();
        List<Reverted> done = new ArrayList<>();
        try {
            for (String t : family) {
                String gen = generation(t, slot);
                if (!exists(schema, gen)) continue;
                LocalDateTime genAt = registry.setAsideAt(schema, gen);
                if (!exists(schema, t)) {
                    boolean wasListed = registry.isListed(schema, t);
                    registry.listTable(schema, t);
                    exec(dialect.rename(schema, gen, t));
                    done.add(new Reverted(t, gen, genAt, true, wasListed));
                    registry.unlistTable(schema, gen);
                    continue;
                }
                exchange(schema, t, gen);
                done.add(new Reverted(t, gen, genAt, false, true));
                registry.markSetAside(schema, gen, now);
            }
        } catch (SQLException | RuntimeException e) {
            for (int i = done.size() - 1; i >= 0; i--) unrevert(schema, done.get(i), e);
            throw e;
        }
    }

    // 되돌리기도 바꿔 끼우기처럼 한 묶음이다 — 자식에서 실패하면 이미 되돌린 것을 다시 바꿔, 부모와 자식이 다른 세대에 남는 일이 없다.
    private record Reverted(String table, String gen, LocalDateTime genAt, boolean renamed, boolean wasListed) {
    }

    private void unrevert(String schema, Reverted r, Exception cause) {
        try {
            if (r.renamed()) {
                registry.markSetAside(schema, r.gen(), r.genAt());
                exec(dialect.rename(schema, r.table(), r.gen()));
                if (!r.wasListed()) registry.unlistTable(schema, r.table());
                return;
            }
            exchange(schema, r.table(), r.gen());
            registry.markSetAside(schema, r.gen(), r.genAt());
        } catch (SQLException | RuntimeException e) {
            cause.addSuppressed(e);
        }
    }

    private void exchange(String schema, String a, String b) throws SQLException {
        if (dialect == TargetDialect.CLICKHOUSE) {
            exec("EXCHANGE TABLES " + dialect.qualified(schema, a) + " AND " + dialect.qualified(schema, b));
            return;
        }
        String tmp = a + ASIDE_SUFFIX;
        dropLeftover(schema, tmp);
        if (dialect == TargetDialect.MYSQL) {
            exec("RENAME TABLE " + dialect.qualified(schema, a) + " TO " + dialect.qualified(schema, tmp) + ", "
                    + dialect.qualified(schema, b) + " TO " + dialect.qualified(schema, a) + ", "
                    + dialect.qualified(schema, tmp) + " TO " + dialect.qualified(schema, b));
            return;
        }
        registry.listTable(schema, tmp);
        exec(dialect.rename(schema, a, tmp));
        try {
            exec(dialect.rename(schema, b, a));
        } catch (SQLException e) {
            exec(dialect.rename(schema, tmp, a));
            registry.unlistTable(schema, tmp);
            throw e;
        }
        try {
            exec(dialect.rename(schema, tmp, b));
        } catch (SQLException e) {
            exec(dialect.rename(schema, a, b));
            exec(dialect.rename(schema, tmp, a));
            registry.unlistTable(schema, tmp);
            throw e;
        }
        registry.unlistTable(schema, tmp);
    }

    static String generation(String table, int slot) {
        return table + GENERATION_SUFFIX + slot;
    }

    /** 적재가 Stream 의 테이블 이름 뒤에 붙여 짓는 이름(새 테이블·준비·곁·세대)의 꼴인가 — 대소문자는 가리지 않는다. */
    public static boolean loadName(String table) {
        if (table == null) return false;
        String t = table.toLowerCase(Locale.ROOT);
        if (t.endsWith(FRESH_SUFFIX) || t.endsWith(STAGING_SUFFIX) || t.endsWith(ASIDE_SUFFIX)) return true;
        int g = t.length() - GENERATION_SUFFIX.length() - 1;
        return g >= 0 && t.startsWith(GENERATION_SUFFIX, g) && Character.isDigit(t.charAt(t.length() - 1));
    }

    // 뿌리와 자식 모두에서 비어 있는 자리 — 남의 테이블이 그 이름을 쓰면 그 자리는 건너뛴다.
    private int freeSlot(String schema, List<String> family) throws SQLException {
        for (int s = 0; s <= MAX_GENERATIONS; s++) {
            boolean free = true;
            for (String t : family) {
                String g = generation(t, s);
                if (registry.isListed(schema, g) || exists(schema, g)) {
                    free = false;
                    break;
                }
            }
            if (free) return s;
        }
        throw new PipelineRunFailure("세대를 비켜 둘 이름(" + generation(family.get(0), 0) + "–" + MAX_GENERATIONS
                + ")이 모두 차 있습니다.");
    }

    private List<Integer> slotsNewestFirst(String schema, String root) {
        Map<Integer, LocalDateTime> at = new LinkedHashMap<>();
        for (int s = 0; s <= MAX_GENERATIONS; s++) {
            LocalDateTime t = registry.setAsideAt(schema, generation(root, s));
            if (t != null) at.put(s, t);
        }
        List<Integer> slots = new ArrayList<>(at.keySet());
        slots.sort(Comparator.comparing(at::get, Comparator.reverseOrder()));
        return slots;
    }

    private int newestSlot(String schema, String root) {
        List<Integer> slots = slotsNewestFirst(schema, root);
        return slots.isEmpty() ? -1 : slots.get(0);
    }

    /** 이 Stream 이 지금 남긴 세대 — 가장 늦은 것부터. */
    public List<LocalDateTime> generations(String schema, String root) {
        List<LocalDateTime> out = new ArrayList<>();
        for (int s : slotsNewestFirst(schema, root)) out.add(registry.setAsideAt(schema, generation(root, s)));
        return out;
    }

    // 실패는 던지지 않는다 — 지우지 못한 세대는 목록에 남아 다음 실행이 다시 지운다. 자식부터 지워, 도중에 실패해도 세대를 세는 뿌리의
    // 세대가 목록에 남는다(뿌리가 먼저 빠지면 남은 자식 세대는 다시 지울 일이 없이 그 자리를 막는다).
    private void prune(String schema, List<String> family, int keep) {
        String root = family.get(0);
        try {
            List<Integer> slots = slotsNewestFirst(schema, root);
            for (int i = keep; i < slots.size(); i++) {
                try {
                    for (int f = family.size() - 1; f >= 0; f--) {
                        String g = generation(family.get(f), slots.get(i));
                        if (registry.isListed(schema, g)) {
                            if (exists(schema, g)) {
                                exec(dialect.dropTable(dialect.qualified(schema, g)));
                                // 목록에서 빼다 실패해도 지운 일은 남는다 — 다음 실행은 없는 테이블을 목록에서만 뺀다.
                                registry.generationDropped(schema, g);
                            }
                            registry.unlistTable(schema, g);
                        }
                    }
                } catch (SQLException | RuntimeException e) {
                    log.warn("[pipeline] 세대 {} 를 지우지 못함 — 대상은 이미 바꿔 끼웠고, 다음 실행이 다시 지운다",
                            dialect.qualified(schema, generation(root, slots.get(i))), e);
                }
            }
        } catch (RuntimeException e) {
            log.warn("[pipeline] {} 의 세대를 읽지 못해 지우지 않음 — 다음 실행이 다시 지운다", dialect.qualified(schema, root), e);
        }
    }

    // ===== 읽기·지우기 =====

    // 표를 훑는 읽기라 이 연결로 내지 않는다 — 부르는 쪽이 Query Guard 판정을 받아 공유 실행으로 보낸다.
    static String cursorStatement(TargetDialect dialect, String schema, String table, String column) {
        return "SELECT MAX(" + dialect.quote(column) + ") FROM " + dialect.qualified(schema, table);
    }

    /** 실행마다 그 실행이 실은 행의 가장 작은 cursor 값과 가장 큰 값을 한 줄로 읽는 문장. */
    static String cursorSpansStatement(TargetDialect dialect, String schema, String table, String column) {
        String runId = dialect.quote(RUN_ID_COLUMN);
        String cursor = dialect.quote(column);
        return "SELECT " + runId + ", MIN(" + cursor + "), MAX(" + cursor + ") FROM " + dialect.qualified(schema, table)
                + " WHERE " + runId + " IS NOT NULL GROUP BY " + runId;
    }

    /**
     * 값 조각이 읽는 문장 — 읽는 칸들의 고유한 조합(집계가 있으면 그 칸들로 묶은 집계)을 차례로. 읽는 칸이 비었거나 {@code filled} 의 칸이 비면
     * 그 행은 읽지 않는다. 글 칸의 공백뿐인 글도 빈 것이다(Oracle 밖의 엔진은 빈 글을 NULL 과 따로 담는다).
     *
     * @param textColumns 글 칸의 이름들 — 그 칸만 빈 글을 따로 가린다
     */
    static String valuesStatement(TargetDialect dialect, String schema, String table, ValuesFrom from,
                                  Set<String> textColumns) {
        List<String> groups = from.groupColumns();
        List<String> select = new ArrayList<>();
        for (String g : groups) select.add(dialect.quote(g));
        for (Aggregate a : from.aggregatesOrEmpty()) {
            select.add(a.function().name() + "(" + dialect.quote(a.column()) + ")");
        }
        List<String> where = new ArrayList<>();
        List<String> required = new ArrayList<>(groups);
        required.addAll(from.filledOrEmpty());
        for (String c : new LinkedHashSet<>(required)) {
            String q = dialect.quote(c);
            where.add(q + " IS NOT NULL");
            if (textColumns.contains(c)) where.add(dialect.holdsText(q));
        }
        String groupBy = groups.stream().map(dialect::quote).collect(Collectors.joining(", "));
        String sql = "SELECT " + (from.aggregatesOrEmpty().isEmpty() ? "DISTINCT " : "") + String.join(", ", select)
                + " FROM " + dialect.qualified(schema, table) + " WHERE " + String.join(" AND ", where);
        if (!from.aggregatesOrEmpty().isEmpty()) sql += " GROUP BY " + groupBy;
        return sql + " ORDER BY " + groupBy;
    }

    /** 다른 Stream 의 테이블을 그대로 읽는 문장 — 칸 차례대로, 그 테이블의 행 차례는 정하지 않는다(받은 레코드의 차례가 아니다). */
    static String rowsStatement(TargetDialect dialect, String schema, String table, List<String> columns) {
        return "SELECT " + columns.stream().map(dialect::quote).collect(Collectors.joining(", ")) + " FROM "
                + dialect.qualified(schema, table);
    }

    /** 목록에 있는 것을 대상에서 지운다 — 없으면 목록에서만 뺀다. 스키마는 비었을 때만 지워진다(엔진이 거절한다). */
    public void dropTable(String schema, String table) throws SQLException {
        conn.setAutoCommit(true);
        if (exists(schema, table)) {
            exec(dialect.dropTable(dialect.qualified(schema, table)));
        }
        registry.unlistTable(schema, table);
    }

    public void dropSchema(String schema) throws SQLException {
        conn.setAutoCommit(true);
        Optional<String> drop = dialect.dropSchema(schema);
        if (drop.isPresent() && schemaExists(schema)) {
            // MySQL·ClickHouse 의 DROP DATABASE 는 안의 것을 함께 지운다 — 빈 스키마만 지운다는 약속(DP-I4)을 엔진에 맡기지 않는다.
            if (holdsTables(schema)) {
                throw new PipelineRunFailure("스키마 " + dialect.quote(schema) + " 이(가) 비어 있지 않아 지우지 않습니다.");
            }
            exec(drop.get());
        }
        registry.unlistSchema(schema);
    }

    private String insertSql(String schema, String table, List<Column> columns) {
        String marks = String.join(", ", Collections.nCopies(columns.size(), "?"));
        return "INSERT INTO " + dialect.qualified(schema, table) + " (" + String.join(", ", names(columns))
                + ") VALUES (" + marks + ")";
    }

    private void bindRow(PreparedStatement ps, List<Column> columns, Object[] row) throws SQLException {
        for (int i = 0; i < columns.size(); i++) {
            bind(ps, i + 1, columns.get(i).type(), row[i]);
        }
    }

    private void bind(PreparedStatement ps, int at, NeutralType type, Object v) throws SQLException {
        if (v == null) {
            ps.setNull(at, sqlType(type));
            return;
        }
        switch (type) {
            case TEXT -> ps.setString(at, String.valueOf(v));
            case INTEGER -> ps.setInt(at, ((Number) v).intValue());
            case BIGINT -> ps.setLong(at, ((Number) v).longValue());
            case DECIMAL -> ps.setBigDecimal(at, v instanceof BigDecimal d ? d : new BigDecimal(String.valueOf(v)));
            case DOUBLE -> ps.setDouble(at, ((Number) v).doubleValue());
            case BOOLEAN -> {
                if (dialect.booleanAsNumber()) ps.setInt(at, (Boolean) v ? 1 : 0);
                else ps.setBoolean(at, (Boolean) v);
            }
            case DATE -> ps.setDate(at, Date.valueOf((LocalDate) v));
            case TIMESTAMP -> ps.setTimestamp(at, Timestamp.valueOf((LocalDateTime) v));
        }
    }

    private int sqlType(NeutralType type) {
        return switch (type) {
            case TEXT -> Types.VARCHAR;
            case INTEGER -> Types.INTEGER;
            case BIGINT -> Types.BIGINT;
            case DECIMAL -> Types.DECIMAL;
            case DOUBLE -> Types.DOUBLE;
            case BOOLEAN -> dialect.booleanAsNumber() ? Types.INTEGER : Types.BOOLEAN;
            case DATE -> Types.DATE;
            case TIMESTAMP -> Types.TIMESTAMP;
        };
    }

    private static int indexOf(List<Column> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equalsIgnoreCase(name)) return i;
        }
        throw new PipelineRunFailure("칸 '" + name + "' 이(가) 싣는 칸에 없습니다.");
    }

    private void ensureSchema(String schema) throws SQLException {
        if (schema == null || schema.isBlank() || schemaExists(schema)) return;
        Optional<String> create = dialect.createSchema(schema);
        if (create.isEmpty()) {
            throw new PipelineRunFailure("대상 스키마 " + dialect.quote(schema) + " 이(가) 없습니다 — 이 엔진에서는 QUVI 가 스키마를 만들지 않습니다.");
        }
        registry.listSchema(schema);
        try {
            exec(create.get());
        } catch (SQLException e) {
            registry.unlistSchema(schema);
            throw new PipelineRunFailure("대상 스키마 " + dialect.quote(schema) + " 을(를) 만들 수 없습니다: " + e.getMessage(), e);
        }
    }

    // 시작 cursor 는 대상이 있는지로 고른다 — 끊긴 바꿔 끼우기가 비켜 둔 대상을 적재보다 먼저 돌려놓지 않으면 없는 테이블로 보고
    // cursor 를 지워 처음부터 받는데, 적재가 돌려놓은 옛 행 위에 그 레코드를 다시 싣는다.
    void putAsideBackBeforeCursor(String schema, String table) throws SQLException {
        conn.setAutoCommit(true);
        putAsideBack(schema, table);
    }

    // 두 이름 바꾸기 사이에서 끊긴 바꿔 끼우기·되돌리기는 대상 없이 옛 테이블을 곁의 이름이나 아직 시각을 적지 않은 세대 이름에
    // 남긴다 — 남은 것으로 여겨 지우면 옛 테이블을 잃으니 먼저 제자리로 돌린다. 대상이 목록에 없으면 사람이 지운 것이라 돌리지 않는다.
    private void putAsideBack(String schema, String table) throws SQLException {
        if (!registry.isListed(schema, table) || exists(schema, table)) return;
        List<String> candidates = new ArrayList<>();
        candidates.add(table + ASIDE_SUFFIX);
        for (int s = 0; s <= MAX_GENERATIONS; s++) {
            String g = generation(table, s);
            if (registry.setAsideAt(schema, g) == null) candidates.add(g);
        }
        for (String aside : candidates) {
            if (registry.isListed(schema, aside) && exists(schema, aside)) {
                exec(dialect.rename(schema, aside, table));
                registry.unlistTable(schema, aside);
                return;
            }
        }
    }

    // 끊긴 실행이 남긴 곁의 테이블은 목록에 있을 때만 우리 것이다.
    private void dropLeftover(String schema, String table) throws SQLException {
        if (registry.isListed(schema, table) && exists(schema, table)) {
            exec(dialect.dropTable(dialect.qualified(schema, table)));
            // 곁의 이름에 남은 것은 앞 실행이 비켜 두고 지우지 못한 옛 테이블이다 — 새 테이블·준비는 쓰고 치우는 것이다.
            if (table.endsWith(ASIDE_SUFFIX)) registry.generationDropped(schema, table);
        }
        if (exists(schema, table)) {
            throw new PipelineRunFailure("이름 " + dialect.qualified(schema, table)
                    + " 은(는) 이 Stream 이 적재에 쓰는 이름인데 이 Stream 이 만들지 않은 테이블이 있습니다.");
        }
        registry.unlistTable(schema, table);
    }

    // 대상에서 지웠으면 true.
    private boolean dropQuietly(String schema, String table) {
        boolean dropped = false;
        try {
            if (exists(schema, table)) {
                exec(dialect.dropTable(dialect.qualified(schema, table)));
                dropped = true;
            }
            registry.unlistTable(schema, table);
        } catch (SQLException | RuntimeException ignored) {
            // 목록에 남으므로 다음 실행이 지운다(dropLeftover).
        }
        return dropped;
    }

    /** 엔진이 없는 테이블이라고 답했거나, 모르는 오류인데 메타데이터에도 이름이 없을 때만 false — 그 밖의 읽기 오류는 던진다. */
    // 오류를 없음으로 보면 실제 대상을 목록에서 빼고, 표시를 사라짐으로 바꾸고, cursor 를 지워 처음부터 싣는다(DP-I4).
    // 메타데이터의 대소문자·catalog/schema 해석이 드라이버마다 갈려, 문장 하나로 먼저 잰다.
    public boolean exists(String schema, String table) throws SQLException {
        boolean auto = conn.getAutoCommit();
        try (Statement st = conn.createStatement()) {
            st.executeQuery("SELECT 1 FROM " + dialect.qualified(schema, table) + " WHERE 1 = 0").close();
            return true;
        } catch (SQLException e) {
            if (!auto) conn.rollback();
            if (dialect.missingObject(e)) return false;
            // 엔진마다 다른 "없다" 의 code 를 다 알지 못한다 — 메타데이터가 이름을 찾으면 있는데 읽지 못한 것이라 던진다.
            boolean listed;
            try {
                listed = inMetadata(schema, table);
            } catch (SQLException m) {
                e.addSuppressed(m);
                throw e;
            }
            if (listed) throw e;
            return false;
        }
    }

    private boolean inMetadata(String schema, String table) throws SQLException {
        if (dialect == TargetDialect.CUBRID) return inCubridCatalog(schema, table);
        String name = dialect.name(table);
        String owner = schema == null || schema.isBlank() ? null : dialect.name(schema);
        // 이름의 '_' 는 메타데이터 pattern 의 한 글자라, 돌아온 이름을 그대로 견준다.
        try (ResultSet bySchema = conn.getMetaData().getTables(null, owner, name, null)) {
            while (bySchema.next()) {
                if (name.equalsIgnoreCase(bySchema.getString("TABLE_NAME"))) return true;
            }
        }
        if (owner == null) return false;
        try (ResultSet byCatalog = conn.getMetaData().getTables(owner, null, name, null)) {
            while (byCatalog.next()) {
                if (name.equalsIgnoreCase(byCatalog.getString("TABLE_NAME"))
                        && owner.equalsIgnoreCase(byCatalog.getString("TABLE_CAT"))) {
                    return true;
                }
            }
        }
        return false;
    }

    boolean schemaExists(String schema) throws SQLException {
        if (dialect == TargetDialect.CUBRID) return cubridUserExists(schema);
        String wanted = dialect.name(schema);
        if (contains(conn.getMetaData().getSchemas(), wanted)) return true;
        return contains(conn.getMetaData().getCatalogs(), wanted);
    }

    // CUBRID 드라이버의 getSchemas()·getCatalogs() 는 늘 빈 목록이고 getTables() 는 schema 를 무시하고 보이는 테이블을 다 낸다 —
    // 스키마는 사용자이므로 카탈로그를 직접 읽는다. 사용자 이름은 대문자로, 테이블 이름은 소문자로 카탈로그에 든다.
    private boolean cubridUserExists(String schema) throws SQLException {
        if (schema.equalsIgnoreCase(conn.getMetaData().getUserName())) return true;
        return found("SELECT 1 FROM db_user WHERE name = ?", schema.toUpperCase(Locale.ROOT));
    }

    // 스키마를 비우면 접속 계정의 테이블이다 — 소유자 없이 찾으면 다른 사용자의 같은 이름 테이블을 이 이름의 것으로 본다.
    private boolean inCubridCatalog(String schema, String table) throws SQLException {
        String owner = schema == null || schema.isBlank() ? conn.getMetaData().getUserName() : schema;
        return found("SELECT 1 FROM db_class WHERE class_name = ? AND owner_name = ?",
                table.toLowerCase(Locale.ROOT), owner.toUpperCase(Locale.ROOT));
    }

    private boolean found(String sql, String... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setString(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean holdsTables(String schema) throws SQLException {
        String name = dialect.name(schema);
        try (ResultSet bySchema = conn.getMetaData().getTables(null, name, "%", null)) {
            if (bySchema.next()) return true;
        }
        try (ResultSet byCatalog = conn.getMetaData().getTables(name, null, "%", null)) {
            while (byCatalog.next()) {
                if (name.equalsIgnoreCase(byCatalog.getString("TABLE_CAT"))) return true;
            }
        }
        return false;
    }

    private static boolean contains(ResultSet rs, String name) throws SQLException {
        try (rs) {
            while (rs.next()) {
                if (name.equalsIgnoreCase(rs.getString(1))) return true;
            }
            return false;
        }
    }

    private void exec(String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }
}
