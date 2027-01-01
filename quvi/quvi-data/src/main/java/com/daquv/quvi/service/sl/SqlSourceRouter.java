package com.daquv.quvi.service.sl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Collection;
import java.util.function.Supplier;

import com.daquv.quvi.entity.SemanticTable;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 한 SQL 문장이 어느 소스에서 돌아야 하는지를 <b>참조 semantic table 에서 유도</b>한다.
 *
 * <p>도구는 소스를 인자로 받지 않는다 — 받는 순간 물리 은닉이 도구 표면에서 깨진다. agent 는 semantic table
 * 이름만 쓰고, semantic table 이 소스 좌표({@code universeSourceId})를 들고 있으므로 시스템이 유도한다.
 *
 * <p><b>계약</b>: 참조 semantic table 이 소스 둘 이상에 걸치면 유도가 아니라 <b>거부</b>다. 한 문장은 한
 * 엔진에서만 돌 수 있고, 시스템이 대신 쪼개면 그건 agent 가 쓴 문장이 아니게 된다. 거부 문구는
 * 의미 공간에만 산다 — 소스의 정체(이름·개수·좌표)도 물리 테이블명도 담지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SqlSourceRouter {

    private final SqlTableResolver sqlTableResolver;

    /**
     * @param universeSourceId   유도된 소스 binding. SL semantic table 을 하나도 참조하지 않으면 {@code null}
     * @param semanticTableNames 유도의 근거가 된 semantic table 이름들 (참조 순서). 거부면 거부 문장이 싣는 이름을 빠짐없이
     *                           담는다 — 닫힌 table 의 이름이 그 문장으로 나가는지를 호출자가 이것으로 판정한다
     * @param rejectReason       소스가 갈렸을 때의 의미 공간 거부 문장. 아니면 {@code null}
     * @param physicalTables     semantic table 이름 → 그 물리 테이블 이름. 거부·판정 대상 아님이면 비어 있다
     */
    public record Route(Long universeSourceId, List<String> semanticTableNames, String rejectReason,
            Map<String, String> physicalTables) {

        public Route(Long universeSourceId, List<String> semanticTableNames, String rejectReason) {
            this(universeSourceId, semanticTableNames, rejectReason, Map.of());
        }

        public Route {
            physicalTables = physicalTables == null ? Map.of() : physicalTables;
        }

        public boolean rejected() {
            return rejectReason != null;
        }

        /** 소스가 하나로 정해졌나 — {@code false} 는 거부일 수도, SL 참조가 없어 판정 대상이 아닐 수도. */
        public boolean resolved() {
            return universeSourceId != null;
        }
    }

    /**
     * federation 적재명이 피해야 할 이름 — 소스 유도와 <b>같은 색인</b>에서 나온다. 유도와 회피가
     * 다른 출처를 보면 회피가 늦거나 과해진다.
     */
    public Set<String> reservedNames(Long versionId) {
        return sqlTableResolver.reservedNames(versionId);
    }

    public Route route(Long versionId, Set<String> referencedTables) {
        return route(versionId, referencedTables, () -> null);
    }

    /**
     * @param pinnedSourceId 호출자가 한 DB Source 에 묶여 있을 때 그 소스의 binding. 같은 이름의 테이블이 여러
     *                       소스에 있을 때에만 불린다 — 호출자가 소스를 따라갈 수 있으면 {@code null} 을 낸다
     */
    public Route route(Long versionId, Set<String> referencedTables, Supplier<Long> pinnedSourceId) {
        if (versionId == null || referencedTables == null || referencedTables.isEmpty()) {
            return new Route(null, List.of(), null);
        }
        SqlTableResolver.TableResult resolved = sqlTableResolver.resolveTables(versionId, referencedTables);
        if (resolved.tables().isEmpty()) {
            // SL semantic table 을 하나도 안 짚은 문장 — 첨부 표 단독·시스템 카탈로그 등. 이 축의 판정 대상이 아니다.
            return new Route(null, List.of(), null);
        }

        // 참조마다 따로 풀어 모은다 — 한 참조에서 떨어진 후보를 다른 참조가 이름으로 짚었을 수 있다.
        Set<SemanticTable> tables = new LinkedHashSet<>();
        List<String> ambiguous = new ArrayList<>();
        resolved.candidates().forEach((reference, found) -> {
            List<SemanticTable> narrowed = SqlTableResolver.narrowBySchema(found, reference);
            if (narrowed.stream().map(SemanticTable::getUniverseSourceId).distinct().count() < 2) {
                tables.addAll(SqlTableResolver.representatives(narrowed, reference));
                return;
            }
            // 소스가 다른 동명 테이블은 정상 상태다. 대표 하나로 정하면 사용자가 쓰지 않은 소스로 조용히 간다.
            List<SemanticTable> picked = pickAmong(narrowed, reference, pinnedSourceId);
            if (picked.isEmpty()) {
                narrowed.forEach(m -> ambiguous.add(m.getName()));
            } else {
                tables.addAll(picked);
            }
        });
        if (!ambiguous.isEmpty()) {
            log.info("[sl-route] 같은 이름의 테이블이 여러 소스에 있어 정할 수 없음 - versionId={}, tables={}",
                    versionId, ambiguous);
            Set<String> named = new LinkedHashSet<>();
            tables.forEach(m -> named.add(m.getName()));
            named.addAll(ambiguous);
            return new Route(null, List.copyOf(named), ambiguousSentence(ambiguous));
        }

        Map<Long, List<String>> bySource = new LinkedHashMap<>();
        List<String> semanticTableNames = new ArrayList<>();
        Map<String, String> physicalTables = new LinkedHashMap<>();
        for (SemanticTable m : tables) {
            semanticTableNames.add(m.getName());
            physicalTables.putIfAbsent(m.getName(), m.getTableName());
            bySource.computeIfAbsent(m.getUniverseSourceId(), k -> new ArrayList<>()).add(m.getName());
        }
        if (bySource.size() == 1) {
            return new Route(bySource.keySet().iterator().next(), semanticTableNames, null, physicalTables);
        }

        log.info("[sl-route] 소스가 갈린 문장 - versionId={}, 그룹={}", versionId, bySource.values());
        return new Route(null, semanticTableNames, rejectSentence(bySource.values()));
    }

    /** 논리 이름으로 쓴 참조가 먼저, 다음이 호출자가 묶인 소스. 둘 다 아니면 빈 목록 — 정할 수 없다. */
    private static List<SemanticTable> pickAmong(List<SemanticTable> narrowed, String reference,
            Supplier<Long> pinnedSourceId) {
        String bare = reference.substring(reference.lastIndexOf('.') + 1).trim();
        List<SemanticTable> byLogicalName = narrowed.stream()
                .filter(m -> m.getName() != null && m.getName().equalsIgnoreCase(bare)).toList();
        if (!byLogicalName.isEmpty()) {
            return byLogicalName;
        }
        Long pinned = pinnedSourceId == null ? null : pinnedSourceId.get();
        if (pinned == null) {
            return List.of();
        }
        return narrowed.stream().filter(m -> Objects.equals(m.getUniverseSourceId(), pinned)).toList();
    }

    private static String ambiguousSentence(List<String> semanticTableNames) {
        return "같은 이름의 테이블이 여러 DB Source 에 있어 어느 쪽인지 정할 수 없습니다 ["
                + String.join(", ", semanticTableNames) + "] — Semantic Layer 의 table 이름으로 쓰세요.";
    }

    /**
     * 거부는 재작성 신호다 — agent 가 어떻게 쪼개야 하는지 보이도록 <b>같이 쓸 수 있는 것끼리 묶어</b>
     * 낸다. 묶음만 보이고 그 묶음이 왜 갈렸는지는 안 보인다: 이유가 물리이기 때문이다.
     */
    private static String rejectSentence(Collection<List<String>> groups) {
        StringBuilder sb = new StringBuilder("한 번의 조회로 함께 읽을 수 없는 테이블이 섞였습니다. ");
        boolean first = true;
        for (List<String> group : groups) {
            if (!first) {
                sb.append(" · ");
            }
            sb.append('[').append(String.join(", ", group)).append(']');
            first = false;
        }
        sb.append(" — 묶음마다 따로 조회한 뒤 그 결과를 합치세요.");
        return sb.toString();
    }
}
