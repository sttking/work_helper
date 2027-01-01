package com.daquv.quvi.service.sql.write;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 쓰기가 닿는 테이블 가운데 울타리 — Access Rule·Masking·Encryption / Decryption Key Name — 가 선 것. 어느 Universe 의 semantic
 * table 이든, 살아 있는 version(main·열린 Branch)에 선 것이면 울타리다.
 *
 * <p>울타리에서 빠지는 것은 Request Attribute 만 읽는 두 규칙 — {@code deny} 와 조건 있는 {@code column} — 이다. 그것은
 * 문장을 다시 쓰지 않고 요청자만으로 판정되므로 {@link Fence#rules} 로 따로 돌려주고, 판정은 부르는 쪽이 한다.
 *
 * <p>{@code where} 규칙만 선 테이블도 울타리가 아니라 {@link Fence#rowRuled} 로 돌려준다 — 쓰기를 그 규칙 안에 가둘 수 있는지는
 * {@link WriteRowRules} 가 정한다. 살아 있는 version 마다 그 규칙이 다르면 어느 것을 지켜야 하는지 모르므로 울타리다.
 *
 * <p>⛔ 읽지 못하면 울타리로 본다 — 틀려서 넓어지는 쪽이다. 셰이핑은 SELECT 를 전제하므로 울타리 친 테이블에 닿는 쓰기는 그 사람이
 * 못 보는 행을 지우거나 울타리 밖 테이블로 옮긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WriteFenceLocator {

    // 닫힌 version 은 다시 실행되지 않는 이력이다 — 세면 이미 걷은 규칙이 옛 version 에 남았다는 이유로 영영 막힌다.
    private static final List<LayerVersionStatus> LIVE = List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN);

    private final UniverseSourceRepository bindings;
    private final SemanticTableRepository tables;
    private final SemanticColumnRepository columns;
    private final SemanticAccessRuleRepository accessRules;

    /**
     * 요청자의 Request Attribute 로 판정하는 규칙 하나 — 쓰기가 닿는 테이블에 선 것.
     *
     * @param table     문장에 적힌 그대로의 이름
     * @param condition 규칙의 조건. {@code deny} 는 거짓이면, {@code column} 은 참이 아니면 효력이 선다
     * @param hidden    {@code column} 이 가리는 컬럼 — 소문자 이름(논리·물리 둘 다) → 거절 응답에 싣는 표기. {@code deny} 는 비어 있다
     */
    public record Rule(String table, AccessRuleType type, String condition, Map<String, String> hidden) {

        public Rule {
            hidden = hidden == null ? Map.of() : Map.copyOf(hidden);
        }
    }

    /**
     * @param names      울타리가 선 이름 — 닿는 이름을 다 읽었으면 적힌 그대로, 아니면 그 DB Source 의 물리 테이블 이름
     * @param unreadable 울타리를 읽지 못했다 — 울타리로 본다
     * @param rules      울타리가 아니라 요청자로 판정할 규칙 — 닿는 이름을 다 읽었을 때만 담긴다
     * @param rowRuled   {@code where} 규칙이 선 이름 — 같은 테이블을 여러 표기로 적었으면 그 모두다. 울타리가 아니지만, 쓰기를 그 규칙 안에 가두지 못하면 돌지 않는다
     */
    public record Fence(List<String> names, boolean unreadable, List<Rule> rules, List<String> rowRuled) {

        public Fence {
            rules = rules == null ? List.of() : List.copyOf(rules);
            rowRuled = rowRuled == null ? List.of() : List.copyOf(rowRuled);
        }

        public Fence(List<String> names, boolean unreadable, List<Rule> rules) {
            this(names, unreadable, rules, List.of());
        }

        public Fence(List<String> names, boolean unreadable) {
            this(names, unreadable, List.of());
        }

        public boolean fenced() {
            return unreadable || !names.isEmpty();
        }
    }

    /**
     * @param touched    문장에 적힌 그대로의 이름(읽고 쓰는 것 모두). 한정자는 점으로 잇는다
     * @param tablesKnown 닿는 테이블을 다 읽었는가 — 아니면 그 DB Source 의 테이블 어느 것에든 울타리가 서면 울타리다
     */
    @Transactional(readOnly = true)
    public Fence locate(Long dbSourceId, Collection<String> touched, boolean tablesKnown) {
        try {
            List<Long> bound = bindings.findAllBySourceKindAndSourceId(UniverseSourceKind.DB, dbSourceId).stream()
                    .map(UniverseSource::getUniverseSourceId).toList();
            if (bound.isEmpty()) {
                return new Fence(List.of(), false);
            }
            Map<Long, List<SemanticTable>> byVersion = new LinkedHashMap<>();
            Map<SemanticTable, String> matchedName = new LinkedHashMap<>();
            for (SemanticTable table : tables.findAllOfBindingsInVersions(bound, LIVE)) {
                String written = tablesKnown ? writtenNameOf(table, touched) : table.getTableName();
                if (written != null) {
                    byVersion.computeIfAbsent(table.getVersionId(), v -> new ArrayList<>()).add(table);
                    matchedName.put(table, written);
                }
            }
            Set<String> fenced = new LinkedHashSet<>();
            List<Rule> judged = new ArrayList<>();
            Map<String, Set<List<String>>> rowRules = new LinkedHashMap<>();
            byVersion.forEach((versionId, candidates) -> {
                List<Long> ids = candidates.stream().map(SemanticTable::getTableId).toList();
                Set<Long> fencedIds = new LinkedHashSet<>();
                List<SemanticColumn> versionColumns = TableScopedQueries.columns(columns, versionId, ids);
                Map<Long, List<SemanticAccessRule>> rulesByTable = new LinkedHashMap<>();
                for (SemanticAccessRule rule : TableScopedQueries.accessRules(accessRules, versionId, ids)) {
                    rulesByTable.computeIfAbsent(rule.getTableId(), t -> new ArrayList<>()).add(rule);
                }
                for (SemanticColumn column : versionColumns) {
                    if (fences(column)) {
                        fencedIds.add(column.getTableId());
                    }
                }
                for (SemanticTable table : candidates) {
                    List<Rule> own = new ArrayList<>();
                    List<String> ownRowRules = new ArrayList<>();
                    for (SemanticAccessRule rule : rulesByTable.getOrDefault(table.getTableId(), List.of())) {
                        if (tablesKnown && holdsRows(rule)) {
                            ownRowRules.add(rule.getExpression().strip());
                            continue;
                        }
                        Rule judgeable = tablesKnown ? judgeable(rule, matchedName.get(table), table, versionColumns) : null;
                        if (judgeable == null) {
                            fencedIds.add(table.getTableId());
                        } else {
                            own.add(judgeable);
                        }
                    }
                    if (!fencedIds.contains(table.getTableId())) {
                        judged.addAll(own);
                    }
                    if (!ownRowRules.isEmpty()) {
                        ownRowRules.sort(null);
                        // 한 쓰기가 같은 테이블을 여러 표기로 적을 수 있다 — 하나만 담으면 다른 표기의 문장이 규칙 없이 돈다.
                        for (String written : writtenNamesOf(table, touched)) {
                            rowRules.computeIfAbsent(written, n -> new LinkedHashSet<>()).add(ownRowRules);
                        }
                    }
                }
                candidates.stream().filter(t -> fencedIds.contains(t.getTableId()))
                        .forEach(t -> fenced.add(matchedName.get(t)));
            });
            rowRules.forEach((name, differing) -> {
                if (differing.size() > 1) {
                    fenced.add(name);
                }
            });
            return new Fence(List.copyOf(fenced), false, judged,
                    rowRules.keySet().stream().filter(name -> !fenced.contains(name)).toList());
        } catch (RuntimeException e) {
            log.warn("[Writes] dbSourceId={} 의 울타리를 읽지 못했다 — 울타리로 본다: {}", dbSourceId, e.toString());
            return new Fence(List.of(), true);
        }
    }

    // BEST_EFFORT 는 셰이퍼가 말없이 건너뛸 수 있다 — 쓰기에서 건너뛴 규칙은 규칙 밖의 행을 바꾼 것이라 울타리로 둔다.
    private static boolean holdsRows(SemanticAccessRule rule) {
        return rule.getRuleType() == AccessRuleType.WHERE && rule.getEnforcement() == AccessRuleEnforcement.MANDATORY
                && rule.getExpression() != null && !rule.getExpression().isBlank();
    }

    /**
     * 요청자로 판정할 수 있는 규칙이면 그것, 아니면 null(울타리). 조건이 없는 {@code column}(보이는 열 목록)·{@code where}·
     * {@code relation} 과, 가릴 컬럼을 이 표에서 찾지 못하는 {@code column} 은 판정할 수 없다 — 셰이퍼도 그 규칙을 거부한다.
     */
    private static Rule judgeable(SemanticAccessRule rule, String written, SemanticTable table,
            List<SemanticColumn> versionColumns) {
        String condition = rule.getCondition() == null || rule.getCondition().isBlank() ? null : rule.getCondition().strip();
        if (rule.getRuleType() == AccessRuleType.DENY) {
            return rule.getExpression() == null || rule.getExpression().isBlank() ? null
                    : new Rule(written, AccessRuleType.DENY, rule.getExpression().strip(), Map.of());
        }
        if (rule.getRuleType() != AccessRuleType.COLUMN || condition == null || rule.getExpression() == null
                || rule.getExpression().isBlank()) {
            return null;
        }
        Map<String, String> hidden = new LinkedHashMap<>();
        for (String token : rule.getExpression().split(",")) {
            String name = token.strip();
            if (name.isEmpty()) {
                continue;
            }
            SemanticColumn found = versionColumns.stream()
                    .filter(c -> table.getTableId().equals(c.getTableId()) && (same(c.getName(), name) || same(c.getColumn(), name)))
                    .findFirst().orElse(null);
            if (found == null) {
                return null;
            }
            String reference = (table.getName() == null ? table.getTableName() : table.getName()) + "." + found.getName();
            hidden.put(lower(found.getName()), reference);
            if (found.getColumn() != null && !found.getColumn().isBlank()) {
                hidden.put(lower(found.getColumn()), reference);
            }
        }
        return hidden.isEmpty() ? null : new Rule(written, AccessRuleType.COLUMN, condition, hidden);
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    // 정책명은 바깥 API 가 가리라는 표시다 — 단계가 NONE 이어도 그 값을 가릴 사람이 있다.
    private static boolean fences(SemanticColumn column) {
        MaskLevel level = column.getMaskLevel();
        return (level != null && level != MaskLevel.NONE)
                || (column.getMaskPolicy() != null && !column.getMaskPolicy().isBlank())
                || column.hasKeyName();
    }

    /** {@code table} 을 가리키는 닿는 이름 — 없으면 null. schema 를 적지 않은 이름은 어느 schema 의 같은 이름에든 맞는다. */
    static String writtenNameOf(SemanticTable table, Collection<String> touched) {
        List<String> names = writtenNamesOf(table, touched);
        return names.isEmpty() ? null : names.get(0);
    }

    /** {@code table} 을 가리키는 닿는 이름 모두 — 적힌 순서다. */
    private static List<String> writtenNamesOf(SemanticTable table, Collection<String> touched) {
        List<String> names = new ArrayList<>();
        for (String written : touched) {
            if (written == null || written.isBlank()) {
                continue;
            }
            String[] parts = written.split("\\.");
            String name = parts[parts.length - 1];
            String schema = parts.length >= 2 ? parts[parts.length - 2] : null;
            String database = parts.length >= 3 ? parts[parts.length - 3] : null;
            if (!same(name, table.getTableName())) {
                continue;
            }
            // 빈 schema·database 는 소스의 기본값이다 — 어느 것인지 몰라 적힌 한정자와 견주지 않는다(넓히는 쪽).
            boolean schemaMatches = schema == null || blank(table.getSchemaName()) || same(schema, table.getSchemaName())
                    || same(schema, table.getDbName());
            boolean databaseMatches = database == null || blank(table.getDbName()) || same(database, table.getDbName());
            if (schemaMatches && databaseMatches) {
                names.add(written);
            }
        }
        return names;
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
