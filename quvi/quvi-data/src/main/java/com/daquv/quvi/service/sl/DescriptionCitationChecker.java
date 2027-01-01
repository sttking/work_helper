package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * description 의 인용 검사 — 인용 없이 쓴 테이블·컬럼 이름, 가리킬 대상이 없는 인용, 질의 표면에 없는
 * 컬럼을 가리키는 인용을 찾는다. 인용이 가리킬 수 있는 것은 테이블·컬럼·Expression·Join 과 Semantic Context 의
 * Skill 이다(memory 는 아니다). 판정은 경고다: 저장을 막지 않는다(인용 이전에 쓴 설명이 대부분이라 막으면 그
 * 설명들을 고칠 수 없다).
 *
 * <p>인용 없는 언급은 이름 글자({@code \p{L}·\p{N}·_})가 이어진 낱말이 이름과 대소문자까지 같을 때 잡는다.
 * 한글 이름은 뒤에 조사가 붙으므로(매출액은·고객번호로), 낱말 그대로가 이름이 아니면 끝의 조사를 떼어 본다.
 */
@Service
@RequiredArgsConstructor
public class DescriptionCitationChecker {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticContexts semanticContexts;

    public enum FindingKind {
        /** 인용 없이 쓴 테이블·컬럼 이름. */
        UNCITED,
        /** 이 version 에 없는 테이블·컬럼을 가리키는 인용. */
        BROKEN,
        /** 질의 표면에서 내려간(EXCLUDED·DEPRECATED) 컬럼을 가리키는 인용. */
        INACTIVE
    }

    /**
     * @param text       UNCITED 면 원문의 이름({@code TB_A} 또는 {@code TB_A.COL}), 아니면 인용 괄호 안
     * @param suggestion UNCITED 일 때 바꿔 쓸 인용들. 컬럼 이름만 쓴 경우 그 이름을 가진 테이블마다 하나
     */
    public record Finding(FindingKind kind, String text, List<String> suggestion) {}

    /** 인용이 가리키는 것의 종류. */
    public enum TargetKind { TABLE, COLUMN, EXPRESSION, JOIN, CONTEXT }

    /** 인용이 가리키는 것의 상태 — HIDDEN 은 질의 표면에서 내려간(EXCLUDED·DEPRECATED) 컬럼이다. */
    public enum TargetStatus { LIVE, HIDDEN, MISSING }

    /** @param kind MISSING 이면 null */
    public record Target(TargetKind kind, TargetStatus status) {}

    public Catalog loadCatalog(Long versionId) {
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Long> tableIds = tables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> columns = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        return Catalog.of(tables, columns, expressionRepository.findNamesByVersionId(versionId),
                joinRepository.findNamesByVersionId(versionId), semanticContexts.citableTitles(versionId));
    }

    public List<Finding> check(Long versionId, String description) {
        return check(versionId, description, null);
    }

    /** @param ownerColumnId 설명이 컬럼 설명이면 그 컬럼 — 자기 이름은 인용 없이 써도 잡지 않는다. null 이면 예외 없음 */
    public List<Finding> check(Long versionId, String description, Long ownerColumnId) {
        if (description == null || description.isBlank()) return List.of();
        return loadCatalog(versionId).check(description, ownerColumnId);
    }

    public Set<String> memoryTitles(Long versionId) {
        return semanticContexts.memoryTitles(versionId);
    }

    /** 한 version 의 테이블·컬럼 이름표. 여러 설명을 검사할 때 한 번 만들어 재사용한다. */
    public static final class Catalog {

        private static final Pattern NAME = Pattern.compile(
                "(?<![\\p{L}\\p{N}_.])([\\p{L}_][\\p{L}\\p{N}_]*)(?:\\.([\\p{L}_][\\p{L}\\p{N}_]*))?(?![\\p{L}\\p{N}_])");

        // 긴 것부터 — '에서' 를 '서' 보다, '으로' 를 '로' 보다 먼저 뗀다.
        private static final List<String> PARTICLES = List.of(
                "에서는", "에서도", "으로는", "으로도", "에게는", "까지는", "부터는", "이라는", "입니다",
                "에서", "에게", "으로", "까지", "부터", "보다", "처럼", "이나", "이며", "이고", "이다", "이라", "라는",
                "은", "는", "이", "가", "을", "를", "의", "에", "로", "와", "과", "도", "만", "나", "별");

        // 인용 해석 — SQL 식별자처럼 대소문자를 가리지 않는다
        private final Map<String, SemanticTable> tableByLowerKey = new HashMap<>();
        private final Map<Long, Map<String, SemanticColumn>> columnByLowerKey = new HashMap<>();
        // 인용 없는 언급 — 산문 속 낱말과 겹치지 않게 글자 그대로 맞춘다
        private final Map<String, SemanticTable> tableByExactKey = new HashMap<>();
        private final Map<Long, Map<String, SemanticColumn>> columnByExactKey = new HashMap<>();
        private final Map<String, List<SemanticTable>> tablesByExactColumn = new HashMap<>();
        private final Map<Long, SemanticColumn> columnById = new HashMap<>();
        // Expression·Join 이름과 Semantic Context Skill 이름 — 인용은 대소문자까지 같아야 가리킨다(이름의 동일성 규칙과 같다)
        private final Map<String, TargetKind> itemNames = new LinkedHashMap<>();
        private final Set<String> contextTitles = new LinkedHashSet<>();

        private Catalog() {
        }

        public static Catalog of(Collection<SemanticTable> tables, Collection<SemanticColumn> columns) {
            return of(tables, columns, List.of());
        }

        /** @param itemNames 그 version 의 expression·join 이름 — 종류를 가르지 않는 검사용 */
        public static Catalog of(Collection<SemanticTable> tables, Collection<SemanticColumn> columns,
                                 Collection<String> itemNames) {
            return of(tables, columns, itemNames, List.of(), List.of());
        }

        public static Catalog of(Collection<SemanticTable> tables, Collection<SemanticColumn> columns,
                                 Collection<String> expressionNames, Collection<String> joinNames,
                                 Collection<String> skillTitles) {
            Catalog c = new Catalog();
            for (String name : expressionNames) {
                if (name != null && !name.isBlank()) c.itemNames.putIfAbsent(name, TargetKind.EXPRESSION);
            }
            for (String name : joinNames) {
                if (name != null && !name.isBlank()) c.itemNames.putIfAbsent(name, TargetKind.JOIN);
            }
            for (String title : skillTitles) {
                if (title != null && !title.isBlank()) c.contextTitles.add(title);
            }
            Map<String, Long> physicalCounts = new HashMap<>();
            for (SemanticTable m : tables) {
                if (m.getTableName() != null && !m.getTableName().isBlank()) {
                    physicalCounts.merge(m.getTableName().toLowerCase(Locale.ROOT), 1L, Long::sum);
                }
            }
            Map<Long, SemanticTable> byId = new HashMap<>();
            for (SemanticTable m : tables) {
                byId.put(m.getTableId(), m);
                if (m.getName() != null && !m.getName().isBlank()) {
                    c.tableByLowerKey.putIfAbsent(m.getName().toLowerCase(Locale.ROOT), m);
                    c.tableByExactKey.putIfAbsent(m.getName(), m);
                }
            }
            // 물리 이름은 그 이름을 든 semantic table 이 하나일 때만 — 소스 둘에 같은 테이블이 있으면 어느 쪽인지 모른다
            for (SemanticTable m : tables) {
                String table = m.getTableName();
                if (table == null || table.isBlank()) continue;
                if (physicalCounts.get(table.toLowerCase(Locale.ROOT)) > 1) continue;
                c.tableByLowerKey.putIfAbsent(table.toLowerCase(Locale.ROOT), m);
                c.tableByExactKey.putIfAbsent(table, m);
            }
            for (SemanticColumn e : columns) {
                SemanticTable owner = byId.get(e.getTableId());
                if (owner == null) continue;
                if (e.getColumnId() != null) c.columnById.put(e.getColumnId(), e);
                Map<String, SemanticColumn> lower =
                        c.columnByLowerKey.computeIfAbsent(e.getTableId(), k -> new HashMap<>());
                Map<String, SemanticColumn> exact =
                        c.columnByExactKey.computeIfAbsent(e.getTableId(), k -> new HashMap<>());
                for (String key : new String[] {e.getName(), e.getColumn()}) {
                    if (key == null || key.isBlank()) continue;
                    lower.putIfAbsent(key.toLowerCase(Locale.ROOT), e);
                    if (exact.putIfAbsent(key, e) == null) {
                        List<SemanticTable> owners = c.tablesByExactColumn.computeIfAbsent(key, k -> new ArrayList<>());
                        if (!owners.contains(owner)) owners.add(owner);
                    }
                }
            }
            return c;
        }

        public List<Finding> check(String text) {
            return check(text, null);
        }

        /** @param ownerColumnId 설명이 컬럼 설명이면 그 컬럼 — 자기 이름은 인용 없이 써도 잡지 않는다. null 이면 예외 없음 */
        public List<Finding> check(String text, Long ownerColumnId) {
            if (text == null || text.isBlank()) return List.of();
            // 컬럼 설명 속 자기 이름은 대개 참조가 아니라 같은 글자의 값이다(코드 그룹 이름을 컬럼 이름으로 짓는
            // 공통코드 — WHERE GROUP_CD = 'CHNL_CD'). 인용하면 값이 깨지고, 경고를 남기면 고칠 길이 없다.
            SemanticColumn owner = ownerColumnId == null ? null : columnById.get(ownerColumnId);
            Map<String, Finding> out = new LinkedHashMap<>();
            for (DescriptionCitations.Citation citation : DescriptionCitations.parse(text)) {
                Resolved r = resolve(citation.target());
                if (r == null) {
                    out.putIfAbsent("B:" + citation.target(),
                            new Finding(FindingKind.BROKEN, citation.target(), List.of()));
                } else if (r.column() != null && r.column().getVisibility() != null
                        && r.column().getVisibility().isInactive()) {
                    out.putIfAbsent("I:" + citation.target(),
                            new Finding(FindingKind.INACTIVE, citation.target(), List.of()));
                }
            }
            Matcher m = NAME.matcher(DescriptionCitations.blankCitations(text));
            while (m.find()) {
                String first = m.group(1);
                String second = m.group(2);
                if (second != null) {
                    SemanticTable table = tableByExactKey.get(first);
                    if (table != null) second = stem(second, w -> exactColumn(table, w) != null);
                    SemanticColumn column = table == null ? null : exactColumn(table, second);
                    if (column != null) {
                        if (column == owner) continue;
                        String mention = first + "." + second;
                        out.putIfAbsent("U:" + mention, new Finding(FindingKind.UNCITED, mention,
                                List.of(cite(table, second))));
                        continue;
                    }
                }
                if (second == null) first = stem(first, w -> isName(w) || namesOwner(w, owner));
                else second = stem(second, w -> isName(w) || namesOwner(w, owner));
                if (!namesOwner(first, owner)) addBareMention(first, out);
                if (second != null && !namesOwner(second, owner)) addBareMention(second, out);
            }
            return List.copyOf(out.values());
        }

        /** 인용이 가리키는 것 — 없으면 kind 가 null 이고 MISSING 이다. */
        public Target target(String target) {
            if (target == null) return new Target(null, TargetStatus.MISSING);
            TargetKind item = itemNames.get(target);
            if (item != null) return new Target(item, TargetStatus.LIVE);
            if (contextTitles.contains(target)) return new Target(TargetKind.CONTEXT, TargetStatus.LIVE);
            Resolved r = resolve(target);
            if (r == null) return new Target(null, TargetStatus.MISSING);
            if (r.column() == null) return new Target(TargetKind.TABLE, TargetStatus.LIVE);
            boolean hidden = r.column().getVisibility() != null && r.column().getVisibility().isInactive();
            return new Target(TargetKind.COLUMN, hidden ? TargetStatus.HIDDEN : TargetStatus.LIVE);
        }

        /**
         * 인용 대상 — Expression·Join 이름, Semantic Context Skill 이름, 통째로 테이블, 어느 '.' 에서 끊었을 때 앞이 테이블·뒤가
         * 그 테이블의 컬럼 순이다. 이름이 겹치면 앞의 것이 가리킨다.
         */
        Resolved resolve(String target) {
            if (itemNames.containsKey(target) || contextTitles.contains(target)) return new Resolved(null, null);
            String lower = target.toLowerCase(Locale.ROOT);
            SemanticTable whole = tableByLowerKey.get(lower);
            if (whole != null) return new Resolved(whole, null);
            for (int i = lower.indexOf('.'); i > 0; i = lower.indexOf('.', i + 1)) {
                SemanticTable table = tableByLowerKey.get(lower.substring(0, i).trim());
                if (table == null) continue;
                Map<String, SemanticColumn> els = columnByLowerKey.getOrDefault(table.getTableId(), Map.of());
                SemanticColumn el = els.get(lower.substring(i + 1).trim());
                if (el != null) return new Resolved(table, el);
            }
            return null;
        }

        record Resolved(SemanticTable table, SemanticColumn column) {}

        private void addBareMention(String word, Map<String, Finding> out) {
            if (itemNames.containsKey(word)) {
                out.putIfAbsent("U:" + word, new Finding(FindingKind.UNCITED, word, List.of("[[" + word + "]]")));
                return;
            }
            SemanticTable table = tableByExactKey.get(word);
            if (table != null) {
                out.putIfAbsent("U:" + word, new Finding(FindingKind.UNCITED, word,
                        List.of("[[" + word + "]]")));
                return;
            }
            List<SemanticTable> owners = tablesByExactColumn.get(word);
            if (owners == null || owners.isEmpty()) return;
            Set<String> suggestions = new LinkedHashSet<>();
            for (SemanticTable owner : owners) suggestions.add(cite(owner, word));
            out.putIfAbsent("U:" + word, new Finding(FindingKind.UNCITED, word, List.copyOf(suggestions)));
        }

        private boolean isName(String word) {
            return itemNames.containsKey(word) || tableByExactKey.containsKey(word) || tablesByExactColumn.containsKey(word);
        }

        /**
         * 낱말에서 이름을 찾는다 — 낱말 그대로, 끝의 조사를 뗀 것 순. 어느 것도 이름이 아니면 낱말 그대로 돌려준다.
         */
        private static String stem(String word, Predicate<String> known) {
            if (known.test(word)) return word;
            for (String particle : PARTICLES) {
                if (word.length() > particle.length() && word.endsWith(particle)) {
                    String head = word.substring(0, word.length() - particle.length());
                    if (known.test(head)) return head;
                }
            }
            // 영문 이름 뒤에 조사 아닌 한글이 붙은 낱말(CUST_NO값)은 더 긴 낱말이다 — 한글 이름(월매출액)과 같게 이름이 아니다.
            return word;
        }

        private static boolean namesOwner(String word, SemanticColumn owner) {
            return owner != null && (word.equals(owner.getName()) || word.equals(owner.getColumn()));
        }

        private SemanticColumn exactColumn(SemanticTable table, String key) {
            return columnByExactKey.getOrDefault(table.getTableId(), Map.of()).get(key);
        }

        private static String cite(SemanticTable table, String column) {
            return "[[" + SemanticIdentityHelper.forTable(table) + "." + column + "]]";
        }
    }
}
