package com.daquv.quvi.repository;

import com.daquv.quvi.dto.columnlabel.ColumnLabelLens;
import com.daquv.quvi.dto.columnlabel.ColumnLabelSummaryDto;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.ListSort;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Column label 화면의 거르기·페이지·라벨 묶음. 상태는 여럿을 함께 고르고, ACTIVE 는 게이트가 얼린 것과 사람이 정한 것으로
 * 갈라 고른다({@link ColumnLabelLens}).
 *
 * <p>걸린 조건의 절만 이어 붙인다 — 안 쓰는 파라미터를 null 로 bind 하면 PostgreSQL 이 LIKE 의 타입을 추정하지 못해
 * 터진다({@link TraceQueryRepository} 와 같은 이유).
 */
@Repository
public class ColumnLabelQueryRepository {

    @PersistenceContext
    private EntityManager entityManager;

    /** 계약: {@code lenses} 가 비면 전부 — 상태로 거르지 않는다. */
    public List<ColumnLabel> find(Long universeId, Set<ColumnLabelLens> lenses, String query,
                                  ListSort.Resolved<ListSort.Property> sort, int offset, int limit) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<ColumnLabel> q = entityManager.createQuery(
                "SELECT c FROM ColumnLabel c" + where(universeId, lenses, query, params)
                        + ListSort.orderBy(sort, "c", "id"), ColumnLabel.class);
        params.forEach(q::setParameter);
        return q.setFirstResult(offset).setMaxResults(limit).getResultList();
    }

    public long count(Long universeId, Set<ColumnLabelLens> lenses, String query) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<Long> q = entityManager.createQuery(
                "SELECT COUNT(c) FROM ColumnLabel c" + where(universeId, lenses, query, params), Long.class);
        params.forEach(q::setParameter);
        return q.getSingleResult();
    }

    /**
     * 상태마다의 행 수 — 상태로는 거르지 않고 검색어만 건다. {@code active} 는 ACTIVE 전부라, 확정자가 빈 옛 행이 있으면
     * {@code autoGate + manual} 보다 크다(그 행은 어느 쪽에도 들지 않는다).
     */
    public ColumnLabelSummaryDto countByStatus(Long universeId, String query) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<Object[]> byStatus = entityManager.createQuery(
                "SELECT c.status, COUNT(c) FROM ColumnLabel c" + where(universeId, Set.of(), query, params)
                        + " GROUP BY c.status", Object[].class);
        params.forEach(byStatus::setParameter);
        Map<PromptStatus, Long> counts = new EnumMap<>(PromptStatus.class);
        for (Object[] row : byStatus.getResultList()) counts.put((PromptStatus) row[0], (Long) row[1]);
        long active = counts.getOrDefault(PromptStatus.ACTIVE, 0L);
        long autoGate = active == 0 ? 0 : count(universeId, Set.of(ColumnLabelLens.AUTO_GATE), query);
        long manual = active == 0 ? 0 : count(universeId, Set.of(ColumnLabelLens.MANUAL), query);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        return new ColumnLabelSummaryDto(active, autoGate, manual, counts.getOrDefault(PromptStatus.PENDING, 0L),
                counts.getOrDefault(PromptStatus.REJECTED, 0L), counts.getOrDefault(PromptStatus.DEACTIVE, 0L), total);
    }

    /**
     * 고른 렌즈·검색어에 맞는 행이 하나라도 있는 라벨 문구, 정렬 순서대로 한 쪽.
     *
     * <p>{@code byColumnCount} 면 그 문구가 붙은 Column 수(대소문자 무시, 그 문구의 모든 행 기준 — 머리 줄에 보이는 수와 같다)로
     * 정렬하고 같은 수는 문구 순이다. 그 수는 상태·검색어로 거르지 않은 행에서 세므로 조건은 WHERE 가 아니라 HAVING 에 둔다.
     */
    public List<String> findLabels(Long universeId, Set<ColumnLabelLens> lenses, String query,
                                   boolean byColumnCount, boolean ascending, int offset, int limit) {
        Map<String, Object> params = new LinkedHashMap<>();
        String direction = ascending ? " ASC" : " DESC";
        String jpql;
        if (byColumnCount) {
            params.put("universeId", universeId);
            String filter = filter(lenses, query, params);
            jpql = "SELECT c.label FROM ColumnLabel c WHERE c.universeId = :universeId GROUP BY c.label"
                    + (filter == null ? "" : " HAVING SUM(CASE WHEN " + filter + " THEN 1 ELSE 0 END) > 0")
                    + " ORDER BY COUNT(DISTINCT LOWER(c.columnName))" + direction + ", c.label ASC";
        } else {
            jpql = "SELECT c.label FROM ColumnLabel c" + where(universeId, lenses, query, params)
                    + " GROUP BY c.label ORDER BY c.label" + direction;
        }
        TypedQuery<String> q = entityManager.createQuery(jpql, String.class);
        params.forEach(q::setParameter);
        return q.setFirstResult(offset).setMaxResults(limit).getResultList();
    }

    public long countLabels(Long universeId, Set<ColumnLabelLens> lenses, String query) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<Long> q = entityManager.createQuery(
                "SELECT COUNT(DISTINCT c.label) FROM ColumnLabel c" + where(universeId, lenses, query, params), Long.class);
        params.forEach(q::setParameter);
        return q.getSingleResult();
    }

    /** 그 문구들의 모든 행 — 상태·검색어와 무관하다. 계약: {@code labels} 는 IN 리스트로 전개되므로 한 쪽(≤200) 크기로 넘긴다. */
    public List<ColumnLabel> findByLabels(Long universeId, Collection<String> labels) {
        if (labels.isEmpty()) return List.of();
        return entityManager.createQuery(
                        "SELECT c FROM ColumnLabel c WHERE c.universeId = :universeId AND c.label IN :labels",
                        ColumnLabel.class)
                .setParameter("universeId", universeId)
                .setParameter("labels", labels)
                .getResultList();
    }

    private static String where(Long universeId, Set<ColumnLabelLens> lenses, String query,
                                Map<String, Object> params) {
        params.put("universeId", universeId);
        String filter = filter(lenses, query, params);
        return " WHERE c.universeId = :universeId" + (filter == null ? "" : " AND " + filter);
    }

    /** 상태·검색어 조건 — 둘 다 없으면 null. 묶음 조회는 같은 조건을 HAVING 에도 쓴다. */
    private static String filter(Set<ColumnLabelLens> lenses, String query, Map<String, Object> params) {
        List<String> all = new ArrayList<>();
        if (!lenses.isEmpty() && !lenses.containsAll(ColumnLabelLens.ALL)) {
            List<String> any = new ArrayList<>();
            List<PromptStatus> plain = lenses.stream().map(ColumnLabelLens::plainStatus)
                    .flatMap(Optional::stream).toList();
            if (!plain.isEmpty()) {
                any.add("c.status IN :plain");
                params.put("plain", plain);
            }
            boolean autoGate = lenses.contains(ColumnLabelLens.AUTO_GATE);
            boolean manual = lenses.contains(ColumnLabelLens.MANUAL);
            if (autoGate && manual) {
                any.add("c.status = :active");
            } else if (autoGate) {
                any.add("(c.status = :active AND c.reviewedBy = :autoGate)");
            } else if (manual) {
                // 사람이 정한 것 — 답에 쓸 행을 고르는 순서(ColumnLabel.PRECEDENCE)와 같은 판정: 확정자가 비었으면 사람이 아니다.
                any.add("(c.status = :active AND c.reviewedBy IS NOT NULL AND c.reviewedBy <> :autoGate)");
            }
            if (autoGate || manual) params.put("active", PromptStatus.ACTIVE);
            if (autoGate != manual) params.put("autoGate", ColumnLabel.AUTO_GATE_REVIEWER);
            all.add("(" + String.join(" OR ", any) + ")");
        }
        if (query != null && !query.isBlank()) {
            all.add("(LOWER(c.columnName) LIKE :pattern" + LikePatterns.ESCAPE
                    + " OR LOWER(c.label) LIKE :pattern" + LikePatterns.ESCAPE + ")");
            params.put("pattern", LikePatterns.containsLower(query));
        }
        return all.isEmpty() ? null : String.join(" AND ", all);
    }
}
