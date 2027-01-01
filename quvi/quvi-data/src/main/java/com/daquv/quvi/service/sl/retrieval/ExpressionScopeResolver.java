package com.daquv.quvi.service.sl.retrieval;

import com.daquv.quvi.service.sl.expr.ExprComments;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.ColumnRef;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * NL2SQL 프롬프트에 노출할 expression 을 선택 semantic table scope 로 정밀하게 좁힌다.
 *
 * <p>기존 {@code SemanticSchemaBuilder} 의 토큰 prefilter 는 expr 본문에 선택 semantic table semantic column
 * <i>이름</i>이 토큰으로 등장하는지만 봐서, {@code curr_cd}·{@code com_nm} 같은 공유 컬럼명을
 * 통해 다른 semantic table 의 expression 이 대량 누출됐다. 본 resolver 는 SQL 분석이 추출한
 * 실제 references (tables + columns, 별칭 해소 포함) 로 판정한다
 * ({@link ExpressionReferenceIndexLoader}).
 *
 * <p>판정 규칙 (expression scope):
 * <ol>
 *   <li>refs.tables 가 있으면 → 그중 하나라도 선택 semantic table 이면 keep, 타 테이블만이면 drop.</li>
 *   <li>refs.tables 가 비어 있으면(FROM 없는 조각) → qualified 컬럼은 그 qualifier 테이블이 <b>전부</b>
 *       선택 semantic table 이면 keep (공유 컬럼명이어도 qualifier 가 타 semantic table 이면 drop —
 *       {@code aicfo_get_acct_info.cntrct_amt} 는 {@code cntrct_amt} 가 선택 semantic table 에도 있는 이름이어도
 *       drop). unqualified
 *       컬럼은 선택 semantic table 엔 없고 다른 semantic table 카탈로그엔 있으면 drop, 어느 semantic table 에도 없으면 keep(graceful).
 *       즉 <b>provably foreign-only 일 때만 제외</b>하고 unknown 컬럼은 keep 한다 (positive-evidence-only).
 *       동명 컬럼이 선택·타 semantic table 양쪽에 있는 <i>진짜 공유 컬럼</i>은 (선택 semantic table semantic column 에도 존재하므로)
 *       drop 조건 불충족 → keep — expression↔semantic table ownership 이 스키마에 없어 그 조각이 선택 semantic table 에도
 *       실제 적용 가능하기 때문이며, 이는 의도된 구조적 한계다(force-drop 하지 않는다).</li>
 *   <li>판정 근거가 전혀 없으면(index miss / parse 실패로 빈 refs) → 본문에 semantic table 이름이 string 으로
 *       word-boundary 로 박혀 있는지로 fallback: 선택 semantic table 이름이 있으면 keep, 타 semantic table 이름만 있으면 drop
 *       (파싱 실패 템플릿 누출 차단 — {@code aicfo_get_cash_position WHERE view_dv='외화'} 가 acct_info
 *       scope 에 들어오면 본문의 테이블명으로 drop), 아무 semantic table 이름도 없으면 keep. positive evidence 가
 *       있을 때만 drop 하는 graceful degradation.</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpressionScopeResolver {

    private final ExpressionReferenceIndexLoader referenceIndexLoader;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;

    /**
     * exprBodies 중 선택 semantic table scope 안에 있는 body 만 추린다. scope Undecidable(versionId/선택semantic table
     * 미해석)면 입력을 그대로 통과시킨다 — narrowing 자체를 적용하지 않는 안전 경로.
     */
    public Set<String> inScopeBodies(Long versionId, Collection<String> exprBodies,
                                     Collection<String> selectedTableNames) {
        return inScopeBodies(versionId, exprBodies, selectedTableNames, null);
    }

    /**
     * {@link #inScopeBodies(Long, Collection, Collection)} 와 동일하되, reference index cold-build 시
     * 분석에 쓸 client 를 명시 주입한다 — SecurityContext 가 없는 async worker
     * thread(NL2SQL 프롬프트 경로)에서도 정밀 scope 가 동작하도록 한다. null 이면 인증 컨텍스트 경로.
     */
    public Set<String> inScopeBodies(Long versionId, Collection<String> exprBodies,
                                     Collection<String> selectedTableNames,
                                     SqlAnalysisService analysisOverride) {
        Set<String> all = new LinkedHashSet<>();
        if (exprBodies != null) {
            for (String b : exprBodies) {
                if (b != null) all.add(b);
            }
        }
        if (all.isEmpty() || versionId == null
                || selectedTableNames == null || selectedTableNames.isEmpty()) {
            return all;
        }

        TablePartition part = partitionTables(versionId, selectedTableNames);
        List<SemanticTable> selectedTables = part.selected();
        if (selectedTables.isEmpty()) {
            return all;
        }
        ColumnNames columnNames = resolveColumnNames(versionId, part);
        ScopeContext scope = new ScopeContext(selectedTables, part.index(),
                columnNames.selected(), columnNames.foreign(),
                tableTokens(selectedTables, part.index()), tableTokens(part.foreign(), part.index()));
        Map<String, ExprReferences> index = loadReferenceIndex(versionId, analysisOverride);

        Set<String> kept = new LinkedHashSet<>(all.size());
        int dropped = 0;
        for (String body : all) {
            ExprReferences refs = index.get(ExprComments.keyOf(body));
            if (scope.inScope(refs, body)) {
                kept.add(body);
            } else {
                dropped++;
            }
        }
        if (dropped > 0) {
            log.info("[ExpressionScope] versionId={} tables={} candidates={} kept={} dropped={}",
                    versionId, selectedTables.size(), all.size(), kept.size(), dropped);
        }
        return kept;
    }

    /**
     * expr map 리스트를 선택 semantic table scope 로 거른다. 각 map 의 {@code "expr"} 키가 body.
     * 누출이 없거나(scope Undecidable 포함) scope 가 입력 전체를 통과시키면 입력 리스트를 그대로(동일
     * reference) 반환한다 — 호출자가 reference 비교로 "변경 없음"을 판별할 수 있다. {@code "expr"} 가
     * String 이 아니거나 없는 map 은 body 로 보지 않는다(scope 판정에서 제외하되 통과 set 에는 남지 않음).
     *
     * <p>semantic table 조회 실패는 잡지 않는다 — 선택 semantic table 을 모르면 좁힐 기준이 없고, 그 degrade
     * 경계·로그는 호출자가 소유한다. reference 인덱스 실패는 여기서 본문 이름 판정으로 내린다.
     */
    public List<Map<String, Object>> inScopeExpressions(Long versionId, List<Map<String, Object>> exprMaps,
                                                        Collection<String> selectedTableNames,
                                                        SqlAnalysisService analysisOverride) {
        Set<String> bodies = new LinkedHashSet<>();
        for (Map<String, Object> e : exprMaps) {
            Object b = e.get("expr");
            if (b instanceof String s) bodies.add(s);
        }
        Set<String> inScope = inScopeBodies(versionId, bodies, selectedTableNames, analysisOverride);
        if (inScope.size() == bodies.size()) {
            return exprMaps;
        }
        List<Map<String, Object>> scoped = new ArrayList<>(inScope.size());
        for (Map<String, Object> e : exprMaps) {
            Object b = e.get("expr");
            if (b instanceof String s && inScope.contains(s)) scoped.add(e);
        }
        return scoped;
    }

    // 분석기를 못 얻으면 전체 통과가 아니라 모든 후보를 "판정 근거 없음" 으로 본다 — 전체 통과는 타 semantic table
    // 본문 이름 판정까지 꺼서, 분석이 죽은 동안 프롬프트 전체에 cross-semantic-table 누출이 돌아온다.
    private Map<String, ExprReferences> loadReferenceIndex(Long versionId, SqlAnalysisService analysisOverride) {
        try {
            return referenceIndexLoader.load(versionId, analysisOverride);
        } catch (Exception ex) {
            log.warn("[ExpressionScope] versionId={} reference 인덱스 build 실패, 본문 이름으로 판정: {}",
                    versionId, ex.toString());
            return Map.of();
        }
    }

    /**
     * 한 version 의 선택 semantic table 에 대한 판정 재료 — repository 없이 규칙만 시험할 수 있게 떼어 둔다.
     * 컬럼 이름·테이블 토큰 집합은 소문자여야 하고, {@code tables} 는 version 의 semantic table 전부로 만든 index 다.
     */
    record ScopeContext(List<SemanticTable> selectedTables, TableIndex tables,
                        Set<String> selectedColumnNames, Set<String> foreignColumnNames,
                        Set<String> selectedTableTokens, Set<String> foreignTableTokens) {

        /** {@code refs} 가 null 이면 index miss — 규칙 3 으로 판정한다. */
        boolean inScope(ExprReferences refs, String body) {
            if (refs == null) {
                return noEvidenceKeep(body, selectedTableTokens, foreignTableTokens); // 규칙 3: index miss
            }
            if (!refs.tables().isEmpty()) {
                // 규칙 1 — 상관 서브쿼리의 바깥 table 은 FROM 이 아니라 한정된 컬럼으로만 온다. FROM 만 보면 그 table 을
                // 읽는 식이 서브쿼리가 읽는 다른 table 쪽에만 서고 정작 바깥 table 에서는 빠진다.
                for (String table : refs.tables()) {
                    if (tableIsSelectedTable(table, selectedTables, tables)) {
                        return true;
                    }
                }
                for (ColumnRef c : refs.columns()) {
                    if (c.table() != null && !c.table().isBlank()
                            && tableIsSelectedTable(c.table(), selectedTables, tables)) {
                        return true;
                    }
                }
                return false;
            }
            // 규칙 2 — qualified 여부는 analyze_sql 이 채운 columns[].table 로 가른다(명시 qualifier 만 온다).
            List<ColumnRef> columns = refs.columns();
            if (columns.isEmpty()) {
                return noEvidenceKeep(body, selectedTableTokens, foreignTableTokens);
            }
            for (ColumnRef c : columns) {
                String tbl = c.table();
                if (tbl != null && !tbl.isBlank()) {
                    if (!tableIsSelectedTable(tbl, selectedTables, tables)) {
                        return false;
                    }
                } else {
                    String col = c.column();
                    if (col != null) {
                        String lc = col.toLowerCase(Locale.ROOT);
                        if (!selectedColumnNames.contains(lc) && foreignColumnNames.contains(lc)) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }
    }

    // 물리명이 여러 semantic table 에 걸리면 어느 semantic table 도 아니다 — 선택 semantic table 의 것으로 보면 다른 schema 의 동명 테이블을
    // 딛는 expression 이 선택 scope 에 섞인다.
    private static boolean tableIsSelectedTable(String table, List<SemanticTable> selectedTables, TableIndex tables) {
        for (SemanticTable m : selectedTables) {
            if (tables.refersTo(table, m)) {
                return true;
            }
        }
        return false;
    }

    private record TablePartition(List<SemanticTable> selected, List<SemanticTable> foreign, TableIndex index) {}

    /**
     * 선택 이름은 {@link TableIndex} 로 semantic table 하나에 푼다(논리 name 우선, 물리 tableName 은 유일할 때만). 타 semantic table 은 그 외
     * 전부. 한 번의 조회로 양쪽을 만든다 — 선택/타를 따로 질의하면 같은 쿼리가 두 번 나간다.
     */
    private TablePartition partitionTables(Long versionId, Collection<String> selectedTableNames) {
        List<SemanticTable> all = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        TableIndex index = SemanticIdentityHelper.tableIndex(all);
        Set<SemanticTable> wanted = new HashSet<>();
        for (String n : selectedTableNames) {
            index.resolve(n).ifPresent(wanted::add);
        }
        List<SemanticTable> selected = new ArrayList<>();
        List<SemanticTable> foreign = new ArrayList<>();
        for (SemanticTable m : all) {
            if (wanted.contains(m)) selected.add(m);
            else foreign.add(m);
        }
        return new TablePartition(selected, foreign, index);
    }

    private record ColumnNames(Set<String> selected, Set<String> foreign) {}

    /**
     * 선택/타 semantic table 의 semantic column 이름(name + column) 집합 — 소문자. 타 쪽은 unqualified 컬럼 "확실히
     * 외부" 판정용. 둘을 합치면 version 의 semantic column 전부라 한 번 읽어 tableId 로 가른다 — 쪽마다 질의하면
     * 같은 행을 두 번에 나눠 읽는다.
     */
    private ColumnNames resolveColumnNames(Long versionId, TablePartition part) {
        Set<Long> selectedIds = new HashSet<>();
        for (SemanticTable m : part.selected()) selectedIds.add(m.getTableId());
        Set<Long> foreignIds = new HashSet<>();
        for (SemanticTable m : part.foreign()) foreignIds.add(m.getTableId());
        Set<String> selected = new HashSet<>();
        Set<String> foreign = new HashSet<>();
        for (SemanticColumn el : columnRepository.findByVersionIdOrderByNameAsc(versionId)) {
            Set<String> target = selectedIds.contains(el.getTableId()) ? selected
                    : foreignIds.contains(el.getTableId()) ? foreign : null;
            if (target == null) continue;
            if (el.getName() != null && !el.getName().isBlank()) target.add(el.getName().toLowerCase(Locale.ROOT));
            if (el.getColumn() != null && !el.getColumn().isBlank()) target.add(el.getColumn().toLowerCase(Locale.ROOT));
        }
        return new ColumnNames(selected, foreign);
    }

    /**
     * semantic table 들의 식별 토큰(name + 그 semantic table 로만 풀리는 tableName) — 소문자. parse 실패 expr 의 본문 테이블명 string
     * 매칭용. 여러 semantic table 이 나눠 가진 물리명은 어느 쪽 근거도 아니라 빠진다(규칙 3 의 "근거 없음 → keep").
     */
    private static Set<String> tableTokens(List<SemanticTable> tables, TableIndex index) {
        Set<String> tokens = new HashSet<>();
        for (SemanticTable m : tables) {
            if (m.getName() != null && !m.getName().isBlank()) tokens.add(m.getName().toLowerCase(Locale.ROOT));
            if (m.getTableName() != null && !m.getTableName().isBlank() && index.refersTo(m.getTableName(), m)) {
                tokens.add(m.getTableName().toLowerCase(Locale.ROOT));
            }
        }
        return tokens;
    }

    /**
     * 규칙 3 (클래스doc). analyze 근거가 전혀 없을 때 — parse 실패든 index miss 든 — 의 fallback.
     */
    private static boolean noEvidenceKeep(String body, Set<String> selectedTableTokens,
                                          Set<String> foreignTableTokens) {
        if (body == null) return true;
        String lc = ExprComments.strip(body).toLowerCase(Locale.ROOT);
        if (referencesAnyToken(lc, selectedTableTokens)) return true;
        if (referencesAnyToken(lc, foreignTableTokens)) return false;
        return true;
    }

    private static boolean referencesAnyToken(String lcBody, Set<String> tokens) {
        for (String t : tokens) {
            if (t == null || t.isEmpty()) continue;
            int idx = lcBody.indexOf(t);
            while (idx >= 0) {
                boolean leftOk = idx == 0 || !isIdentChar(lcBody.charAt(idx - 1));
                int end = idx + t.length();
                boolean rightOk = end >= lcBody.length() || !isIdentChar(lcBody.charAt(end));
                if (leftOk && rightOk) return true;
                idx = lcBody.indexOf(t, idx + 1);
            }
        }
        return false;
    }

    private static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
