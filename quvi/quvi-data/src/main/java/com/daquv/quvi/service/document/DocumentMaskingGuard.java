package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import lombok.RequiredArgsConstructor;

/**
 * Document Query 가 읽는 컬럼과 Masking·키 이름(Encryption Key Name·Decryption Key Name)이 한 컬럼에서 만나지 못하게
 * 한다. 문서 텍스트는 가리지 않으므로, Masking 과 만나면 Masking 이 걸렸다고 믿는 값이 문서로 그대로 나간다. 키 이름과
 * 만나면 풀린 값이 문서 텍스트로 나가 그것으로 쓴 이름·설명이 quvi-data 에 남는다.
 *
 * <p>문장이 읽는 컬럼을 알아볼 수 있을 때만 막는다 — 해석하지 못하는 문장은 겹침을 알 수 없고, 그 경우는 등록 경고
 * ({@link DocumentQueryWarnings})가 알린다. 같은 이름의 컬럼이 읽는 표들 가운데 있으면 겹친 것으로 본다(과하게 막는 쪽).
 */
@Component
@RequiredArgsConstructor
public class DocumentMaskingGuard {

    private static final String STAR_HINT = " * 는 그 표의 컬럼을 전부 읽습니다 — 읽을 컬럼을 나열하십시오.";
    private static final String KEYED_WHY = " — 암호화 컬럼은 문서 텍스트가 되지 않습니다: 풀린 값이 문서로 나가 그것으로 쓴"
            + " 이름·설명이 quvi 에 남습니다.";

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final DocumentQueryRepository queryRepository;
    private final UniverseService universeService;
    private final TextStoreService textStoreService;

    /**
     * 문장이 읽는 표(소문자, 한정자 없음)와 읽는 원본 컬럼(소문자) — 결과로 내는 컬럼, 조건까지 셀 때는 문장이 참조하는
     * 컬럼 전부. {@code starTables} 는 {@code *} 로 컬럼 전부를 내는 표라 {@code columns} 에 없는 컬럼도 읽는다.
     */
    record Reads(Set<String> tables, Set<String> columns, Set<String> starTables) {

        boolean reads(String table, String column) {
            return columns.contains(column) || starTables.contains(table);
        }
    }

    /** 문장이 읽는 컬럼에 Masking 이 걸려 있으면 등록을 거부한다. 해석하지 못하면 통과한다. */
    public void rejectIfReadsMaskedColumn(Long versionId, Long universeSourceId, DbSource connection, String sql) {
        Reads reads = readsOf(sql, connection.resolveDialect(), false);
        if (reads == null) {
            return;
        }
        GuardedReads masked = guardedColumnsRead(versionId, universeSourceId, reads, DocumentMaskingGuard::masksAnyone);
        if (!masked.columns().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Masking 이 걸린 컬럼을 읽는 문장은 Document Query 로 등록하지 않습니다: "
                            + String.join(", ", masked.columns())
                            + " — 문서 텍스트는 가리지 않아 Masking 이 걸린 값이 그대로 나갑니다. 문장에서 빼거나 그 컬럼의"
                            + " Masking 을 끄십시오." + (masked.viaStar() ? STAR_HINT : ""));
        }
    }

    /** 문장이 읽는 컬럼에 키 이름이 걸려 있으면 등록을 거부한다. 해석하지 못하면 통과한다. */
    public void rejectIfReadsKeyedColumn(Long versionId, Long universeSourceId, DbSource connection, String sql) {
        Reads reads = readsOf(sql, connection.resolveDialect(), true);
        if (reads == null) {
            return;
        }
        GuardedReads keyed = guardedColumnsRead(versionId, universeSourceId, reads, SemanticColumn::hasKeyName);
        if (!keyed.columns().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Encryption Key Name 이나 Decryption Key Name 이 걸린 컬럼을 읽는 문장은 Document Query 로 등록하지"
                            + " 않습니다: " + String.join(", ", keyed.columns()) + KEYED_WHY
                            + " 문장에서 그 컬럼을 빼십시오." + (keyed.viaStar() ? STAR_HINT : ""));
        }
    }

    /**
     * 이 version 의 어느 Document Query 든 Masking 이 걸린 컬럼을 읽으면 거부한다. 해석하지 못하는 문장은 건너뛴다.
     *
     * <p>호출자는 version 을 바꾼 뒤, 커밋 전에 부른다 — 던지면 그 트랜잭션이 되돌아가야 한다.
     */
    public void rejectIfAnyDocumentQueryReadsMaskedColumn(Long versionId) {
        // 저장 시점의 두 검사는 각자 편집 중인 version 만 본다 — 문장을 단 Branch 와 Masking 을 켠 Branch 가 따로
        // merge 되면(서로 다른 항목이라 충돌도 아니다) 둘은 여기서 처음 만난다.
        Found found = documentQueriesReading(versionId, DocumentMaskingGuard::masksAnyone, false);
        if (!found.readers().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "반영하면 Document Query 가 Masking 이 걸린 컬럼을 읽게 됩니다: " + String.join(", ", found.readers())
                            + " — 문서 텍스트는 가리지 않아 Masking 이 걸린 값이 그대로 나갑니다. Branch 에서 그 Document"
                            + " Query 의 문장에서 컬럼을 빼거나 그 컬럼의 Masking 을 끈 뒤 다시 시도하십시오."
                            + (found.viaStar() ? STAR_HINT : ""));
        }
    }

    /**
     * 이 version 의 어느 Document Query 든 키 이름이 걸린 컬럼을 읽으면 거부한다. 해석하지 못하는 문장은 건너뛴다.
     *
     * <p>호출자는 version 을 바꾼 뒤, 커밋 전에 부른다 — 던지면 그 트랜잭션이 되돌아가야 한다.
     */
    public void rejectIfAnyDocumentQueryReadsKeyedColumn(Long versionId) {
        Found found = documentQueriesReading(versionId, SemanticColumn::hasKeyName, true);
        if (!found.readers().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "반영하면 Document Query 가 Encryption Key Name 이나 Decryption Key Name 이 걸린 컬럼을 읽게 됩니다: "
                            + String.join(", ", found.readers()) + KEYED_WHY + " Branch 에서 그 Document Query 의"
                            + " 문장에서 컬럼을 빼거나 그 컬럼의 키 이름을 지운 뒤 다시 시도하십시오."
                            + (found.viaStar() ? STAR_HINT : ""));
        }
    }

    /** {@code readers} 는 Document Query 이름 — version 전체를 훑을 때는 {@code 이름(표.컬럼, …)} 꼴. */
    private record Found(List<String> readers, boolean viaStar) {
    }

    private Found documentQueriesReading(Long versionId, Predicate<SemanticColumn> guarded, boolean conditionsRead) {
        List<String> found = new ArrayList<>();
        boolean viaStar = false;
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(versionId)) {
            String sql = textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                    DocumentQueryReader.FIELD_SQL);
            DbSource connection = universeService.dbConnectionForBinding(query.getUniverseSourceId()).orElse(null);
            if (sql == null || connection == null) {
                continue;
            }
            Reads reads = readsOf(sql, connection.resolveDialect(), conditionsRead);
            if (reads == null) {
                continue;
            }
            GuardedReads read = guardedColumnsRead(versionId, query.getUniverseSourceId(), reads, guarded);
            if (!read.columns().isEmpty()) {
                found.add(query.getName() + "(" + String.join(", ", read.columns()) + ")");
                viaStar |= read.viaStar();
            }
        }
        return new Found(found, viaStar);
    }

    /** {@code columns} 는 {@code 표.컬럼} 꼴, {@code viaStar} 는 그 가운데 이름 없이 {@code *} 로만 읽힌 것이 있는지. */
    private record GuardedReads(List<String> columns, boolean viaStar) {
    }

    private GuardedReads guardedColumnsRead(Long versionId, Long universeSourceId, Reads reads,
                                            Predicate<SemanticColumn> guarded) {
        List<String> columns = new ArrayList<>();
        boolean viaStar = false;
        for (SemanticTable table : tablesRead(versionId, universeSourceId, reads)) {
            String tableName = bare(table.getTableName());
            for (SemanticColumn column : columnRepository.findByVersionIdAndTableIdOrderByNameAsc(
                    versionId, table.getTableId())) {
                if (guarded.test(column) && reads.reads(tableName, columnName(column))) {
                    columns.add(table.getTableName() + "." + column.getColumn());
                    viaStar |= !reads.columns().contains(columnName(column));
                }
            }
        }
        return new GuardedReads(columns, viaStar);
    }

    /** 이 version 의 Document Query 가 그 컬럼을 읽으면 Masking 을 켜지 못하게 한다. 해석하지 못하는 문장은 건너뛴다. */
    public void rejectIfReadByDocumentQuery(Long versionId, SemanticTable table, SemanticColumn column) {
        Found found = documentQueriesReading(versionId, table, column, false);
        if (!found.readers().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 컬럼은 Document Query 가 읽고 있어 Masking 을 켤 수 없습니다: " + String.join(", ", found.readers())
                            + " — 문서 텍스트는 가리지 않아 Masking 이 걸려도 값이 그대로 나갑니다. 그 Document Query 에서"
                            + " 컬럼을 빼십시오." + (found.viaStar() ? STAR_HINT : ""));
        }
    }

    /** 이 version 의 Document Query 가 그 컬럼을 읽으면 키 이름을 걸지 못하게 한다. 해석하지 못하는 문장은 건너뛴다. */
    public void rejectKeyNameIfReadByDocumentQuery(Long versionId, SemanticTable table, SemanticColumn column) {
        Found found = documentQueriesReading(versionId, table, column, true);
        if (!found.readers().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 컬럼은 Document Query 가 읽고 있어 Encryption Key Name·Decryption Key Name 을 걸 수 없습니다: "
                            + String.join(", ", found.readers()) + KEYED_WHY + " 그 Document Query 에서 컬럼을 빼십시오."
                            + (found.viaStar() ? STAR_HINT : ""));
        }
    }

    private Found documentQueriesReading(Long versionId, SemanticTable table, SemanticColumn column,
                                         boolean conditionsRead) {
        String bareTable = table.getTableName() == null ? null : bare(table.getTableName());
        List<String> readers = new ArrayList<>();
        boolean viaStar = false;
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(versionId)) {
            if (!query.getUniverseSourceId().equals(table.getUniverseSourceId())) {
                continue;
            }
            String sql = textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                    DocumentQueryReader.FIELD_SQL);
            DbSource connection = universeService.dbConnectionForBinding(query.getUniverseSourceId()).orElse(null);
            if (sql == null || connection == null) {
                continue;
            }
            Reads reads = readsOf(sql, connection.resolveDialect(), conditionsRead);
            if (reads != null && reads.tables().contains(bareTable) && reads.reads(bareTable, columnName(column))) {
                readers.add(query.getName());
                viaStar |= !reads.columns().contains(columnName(column));
            }
        }
        return new Found(readers, viaStar);
    }

    // conditionsRead: 키 이름은 조건 자리(WHERE·JOIN ON·GROUP BY·ORDER BY)도 읽기로 센다 — 암호화 컬럼은 그 자리에서
    // 위임 SQL 로도 거부되는 컬럼이다. Masking 은 문서 텍스트로 나가는 값만 본다.
    static Reads readsOf(String sql, String dialect, boolean conditionsRead) {
        SqlAnalyzer.Analysis analysis;
        try {
            analysis = SqlAnalyzer.analyze(sql, dialect, null, false);
        } catch (RuntimeException e) {
            return null;
        }
        if (analysis == null || !analysis.valid() || analysis.references() == null
                || analysis.references().tables().isEmpty()) {
            return null;
        }
        Set<String> tables = new LinkedHashSet<>();
        analysis.references().tables().forEach(table -> tables.add(bare(table)));
        // 함수 인자·연산까지 따라가는 값의 출처가 먼저다 — 되짚기만 읽으면 UPPER(ssn) 같은 자리를 놓친다.
        Set<String> columns = new LinkedHashSet<>();
        Map<String, List<String>> valueSources = analysis.valueSources();
        if (valueSources != null) {
            valueSources.values().forEach(sources -> sources.forEach(source -> columns.add(bare(source))));
        }
        Map<String, String> trace = analysis.selectAliasTrace();
        if (trace != null) {
            trace.values().forEach(source -> columns.add(bare(source)));
        }
        if (conditionsRead) {
            analysis.references().columns().forEach(ref -> {
                if (ref.column() != null) {
                    columns.add(bare(ref.column()));
                }
            });
        }
        // 실테이블의 * 는 되짚기가 컬럼 목록을 몰라 비워 두는 자리다 — 비었다고 읽지 않는 것이 아니다.
        Set<String> starTables = new LinkedHashSet<>();
        try {
            SelectAliasTrace.extractStarTables(SqlAst.parseOne(sql, Dialect.of(dialect)))
                    .forEach(table -> starTables.add(bare(table)));
        } catch (RuntimeException e) {
            return null;
        }
        return new Reads(tables, columns, starTables);
    }

    private List<SemanticTable> tablesRead(Long versionId, Long universeSourceId, Reads reads) {
        List<SemanticTable> tables = new ArrayList<>();
        for (String name : reads.tables()) {
            for (SemanticTable table : tableRepository.findAllByVersionIdAndTableNameIgnoreCase(versionId, name)) {
                if (universeSourceId.equals(table.getUniverseSourceId())) {
                    tables.add(table);
                }
            }
        }
        return tables;
    }

    private static boolean masksAnyone(SemanticColumn column) {
        MaskLevel level = column.getMaskLevel();
        return level != null && level.masksForUsers();
    }

    private static String columnName(SemanticColumn column) {
        return column.getColumn() == null ? "" : column.getColumn().toLowerCase(Locale.ROOT);
    }

    // 분석은 한정자를 붙여 주기도 한다 — 마지막 토막이 이름이다.
    private static String bare(String name) {
        int dot = name.lastIndexOf('.');
        String segment = dot < 0 ? name : name.substring(dot + 1);
        return segment.replace("\"", "").replace("`", "").toLowerCase(Locale.ROOT);
    }
}
