package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CodeAutoValue;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.ListSort;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 수집 값의 거르기·페이지 — 한 수집이 수십만 행이라 화면은 이것으로 한 페이지씩만 읽는다.
 *
 * <p>걸린 조건의 절만 이어 붙인다 — 안 쓰는 파라미터를 null 로 bind 하면 PostgreSQL 이 LIKE 의 타입을 추정하지 못해
 * 터진다({@link TraceQueryRepository} 와 같은 이유).
 */
@Repository
public class CodeAutoValueQueryRepository {

    @PersistenceContext
    private EntityManager entityManager;

    /** 계약: {@code query} 는 이미 소문자로 접은 값이거나 null. */
    public List<CodeAutoValue> find(Long collectionId, String query,
                                    ListSort.Resolved<ListSort.Property> sort, int offset, int limit) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<CodeAutoValue> q = entityManager.createQuery(
                "SELECT v FROM CodeAutoValue v" + where(collectionId, query, params)
                        + ListSort.orderBy(sort, "v", "id"), CodeAutoValue.class);
        params.forEach(q::setParameter);
        return q.setFirstResult(offset).setMaxResults(limit).getResultList();
    }

    public long count(Long collectionId, String query) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<Long> q = entityManager.createQuery(
                "SELECT COUNT(v) FROM CodeAutoValue v" + where(collectionId, query, params), Long.class);
        params.forEach(q::setParameter);
        return q.getSingleResult();
    }

    /** 계약: {@code names} 는 IN 리스트로 전개되므로 호출자가 청크(≤500)로 잘라 넘긴다. */
    public long countNamed(Long collectionId, Collection<String> names) {
        if (names.isEmpty()) return 0;
        return entityManager.createQuery(
                        "SELECT COUNT(v) FROM CodeAutoValue v WHERE v.collectionId = :collectionId AND v.name IN :names",
                        Long.class)
                .setParameter("collectionId", collectionId)
                .setParameter("names", names)
                .getSingleResult();
    }

    /** collection id → 그 수집의 값 수. 값이 없는 수집은 빠진다. 계약: {@code collectionIds} 는 호출자가 청크(≤500)로 잘라 넘긴다. */
    public List<Map.Entry<Long, Long>> countByCollection(Collection<Long> collectionIds) {
        if (collectionIds.isEmpty()) return List.of();
        return entityManager.createQuery(
                        "SELECT v.collectionId, COUNT(v) FROM CodeAutoValue v WHERE v.collectionId IN :collectionIds"
                                + " GROUP BY v.collectionId", Object[].class)
                .setParameter("collectionIds", collectionIds)
                .getResultList().stream()
                .map(row -> Map.entry((Long) row[0], (Long) row[1]))
                .toList();
    }

    private static String where(Long collectionId, String query, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE v.collectionId = :collectionId");
        params.put("collectionId", collectionId);
        if (query != null && !query.isEmpty()) {
            where.append(" AND (LOWER(v.name) LIKE :pattern" + LikePatterns.ESCAPE
                    + " OR LOWER(v.codeValue) LIKE :pattern" + LikePatterns.ESCAPE + ")");
            params.put("pattern", LikePatterns.containsLower(query));
        }
        return where.toString();
    }
}
