package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Access Rule 조각의 subquery 가 실행 대상과 다른 DB Source 를 짚었는지 판정하고, 그렇다면 그 소스에서 돌린다.
 *
 * <p><b>소속을 모르는 테이블은 실행 대상의 것으로 본다.</b> semantic table 이 아닌 이름(권한 카탈로그 같은 시스템
 * table)은 종전처럼 조각과 함께 실행 대상으로 간다 — 다른 소스로 보낼 근거가 없다.
 *
 * <p>여기서 돌리는 문장의 행은 사람에게 가지 않고 규칙의 값이 된다. 그래서 Access Rule 을 다시 걸지 않고
 * ({@link PhysicalSqlGateway#unshapedRuleValues}), 실행 주체는 이번 요청자다 — 권한 table 을 읽는 권한도 요청자의 것이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccessRuleSourceLocator {

    // 셰이핑 공용 경로가 부르는 자리라 실행 스택을 기동 시점에 끌어오면 의존이 한 바퀴를 돈다 — 부를 때 푼다.
    private final ObjectProvider<SqlTableResolver> sqlTableResolver;
    private final ObjectProvider<UniverseService> universeService;
    private final ObjectProvider<PhysicalSqlGateway> physicalSqlGateway;
    private final ObjectProvider<SqlExecutor> sqlExecutor;
    // Query Guard 를 끈 배포에는 bean 이 없다 — 없으면 판정하지 않는다.
    private final ObjectProvider<QueryGuardGateService> queryGuardGate;

    /**
     * @param target    이 문장이 실제로 갈 연결
     * @param versionId 규칙을 읽은 Semantic Layer version — 조각이 테이블을 짚었을 때 처음 한 번 푼다. 못 풀면
     *                  판정할 재료가 없어 같은 소스로 본다
     * @param userId    이번 요청자 — 다른 소스 조회의 실행 주체
     */
    public AccessRuleSources forTarget(DbSource target, Supplier<Long> versionId, String userId) {
        if (target == null || target.getId() == null || versionId == null) {
            return AccessRuleSources.SAME_SOURCE;
        }
        Long[] resolved = new Long[1];
        boolean[] done = new boolean[1];
        return tables -> {
            if (!done[0]) {
                resolved[0] = versionId.get();
                done[0] = true;
            }
            return resolved[0] == null ? null : executing(locate(tables, target, resolved[0]), userId);
        };
    }

    /**
     * 등록 검증용 — 판정은 같고 다른 소스에서 <b>돌리지 않는다</b>(빈 결과로 친다). 모양이 값으로 옮겨질 수
     * 있는지만 본다.
     */
    public AccessRuleSources dryRun(DbSource target, Long versionId) {
        if (target == null || target.getId() == null || versionId == null) {
            return AccessRuleSources.SAME_SOURCE;
        }
        return tables -> notExecuting(locate(tables, target, versionId));
    }

    /** @param sourceId 그 연결을 짚은 semantic table 의 binding */
    private record Located(DbSource connection, Long sourceId) {}

    /** 조각이 짚은 다른 DB Source — 실행 대상과 다른 소스를 짚지 않았으면 null. */
    private Located locate(Set<String> tables, DbSource target, Long versionId) {
        SqlTableResolver.TableResult resolved = sqlTableResolver.getObject().resolveTables(versionId, tables);
        if (resolved.tables().isEmpty()) {
            return null;
        }
        Map<Long, Optional<DbSource>> byBinding = new HashMap<>();
        Function<SemanticTable, DbSource> connectionOf = model -> byBinding.computeIfAbsent(
                model.getUniverseSourceId(),
                binding -> universeService.getObject().dbConnectionForBinding(binding)).orElse(null);
        Set<Long> connectionIds = new LinkedHashSet<>();
        Located foreign = null;
        for (SemanticTable model : chosenTables(resolved, target, connectionOf, versionId)) {
            DbSource connection = connectionOf.apply(model);
            if (connection == null || connection.getId() == null) {
                throw new AccessRuleSources.Refused("Access Rule 이 짚은 테이블의 DB Source 를 찾지 못했습니다.");
            }
            connectionIds.add(connection.getId());
            if (!connection.getId().equals(target.getId())) {
                foreign = new Located(connection, model.getUniverseSourceId());
            }
        }
        if (foreign == null) {
            return null;
        }
        if (connectionIds.size() > 1) {
            throw new AccessRuleSources.Refused("subquery 하나는 한 DB Source 의 테이블만 짚을 수 있습니다 — "
                    + "Access Rule 의 subquery 가 여러 DB Source 의 테이블을 함께 짚었습니다.");
        }
        if (!resolved.unresolvedTables().isEmpty()) {
            throw new AccessRuleSources.Refused("subquery 하나는 한 DB Source 의 테이블만 짚을 수 있습니다 — "
                    + "Access Rule 의 subquery 가 다른 DB Source 의 테이블과 Semantic Layer 에 없는 테이블을 "
                    + "함께 짚었습니다.");
        }
        return foreign;
    }

    /**
     * 참조마다 읽을 semantic table 하나. 한 이름이 여러 소스의 semantic table 로 풀리면(source 가 다른 동명 table) 실행 대상
     * 소스의 것이다 — 이름순 대표를 따르면 같은 이름의 남의 권한 table 을 읽는다. 실행 대상에 없는데 후보가
     * 여러 소스에 걸치면 고를 근거가 없어 거부한다. {@code schema.table} 로 쓴 참조는 그 schema 의 후보만 놓고 고른다 —
     * 실행 대상에 schema 가 다른 동명 table 이 있다고 다른 소스의 table 을 실행 대상으로 보내지 않는다.
     */
    private static Collection<SemanticTable> chosenTables(SqlTableResolver.TableResult resolved, DbSource target,
            Function<SemanticTable, DbSource> connectionOf, Long versionId) {
        if (resolved.candidates() == null || resolved.candidates().isEmpty()) {
            return resolved.tables();
        }
        Set<SemanticTable> chosen = new LinkedHashSet<>();
        for (Map.Entry<String, List<SemanticTable>> reference : resolved.candidates().entrySet()) {
            List<SemanticTable> candidates = SqlTableResolver.narrowBySchema(reference.getValue(), reference.getKey());
            if (candidates.size() == 1) {
                chosen.add(candidates.get(0));
                continue;
            }
            SemanticTable onTarget = null;
            Set<Long> sources = new LinkedHashSet<>();
            for (SemanticTable candidate : candidates) {
                DbSource connection = connectionOf.apply(candidate);
                Long id = connection == null ? null : connection.getId();
                sources.add(id);
                if (onTarget == null && target.getId().equals(id)) {
                    onTarget = candidate;
                }
            }
            if (onTarget != null) {
                chosen.add(onTarget);
            } else if (sources.size() == 1) {
                chosen.add(candidates.get(0));
            } else {
                // 이름은 log 에도 남기지 않는다 — 소스 좌표만으로 운영자가 Semantic Layer 에서 찾는다.
                log.warn("Access Rule 조각의 테이블이 여러 DB Source 의 semantic table 로 풀려 거부 - versionId: {}, "
                        + "target: {}, 후보 소스: {}", versionId, target.getId(), sources);
                throw new AccessRuleSources.Refused("Access Rule 의 subquery 가 짚은 테이블이 여러 DB Source 에 "
                        + "있고 실행 대상 DB Source 에는 없어, 어느 것을 읽을지 정할 수 없습니다.");
            }
        }
        return chosen;
    }

    private AccessRuleSources.Foreign executing(Located located, String userId) {
        return located == null ? null : foreign(located,
                (sql, attributes, maxRows) -> run(sql, located.connection(), userId, attributes, maxRows));
    }

    private static AccessRuleSources.Foreign notExecuting(Located located) {
        return located == null ? null : foreign(located, (sql, attributes, maxRows) -> List.of());
    }

    private interface Fetch {
        List<Object[]> fetch(String sql, RequestAttributes attributes, int maxRows);
    }

    private static AccessRuleSources.Foreign foreign(Located located, Fetch fetch) {
        String dialect = located.connection().resolveDialect();
        return new AccessRuleSources.Foreign() {
            @Override
            public String dialect() {
                return dialect;
            }

            @Override
            public Long sourceId() {
                return located.sourceId();
            }

            @Override
            public List<Object[]> fetch(String sql, RequestAttributes attributes, int maxRows) {
                return fetch.fetch(sql, attributes, maxRows);
            }
        };
    }

    private List<Object[]> run(String sql, DbSource connection, String userId,
                               RequestAttributes attributes, int maxRows) {
        // filler 게이트는 실행 대상과 같다 — quvi-data 가 먼저 채우고, 남은 자리는 PROXY 게이트웨이만 채울 수 있다.
        Dialect dialect = Dialect.of(connection.resolveDialect());
        PlaceholderFiller.Filled filled = PlaceholderFiller.fill(sql, attributes, dialect);
        if (!filled.remaining().isEmpty() && !connection.isProxy()) {
            throw new AccessRuleSources.Refused("Access Rule 의 placeholder 값을 채울 수 없어 다른 DB Source 의 "
                    + "권한 조건을 조회하지 않았습니다.");
        }
        ExecutableSql executable = physicalSqlGateway.getObject().unshapedRuleValues(sql, connection,
                "Access Rule 조각의 값 — 행이 사람에게 가지 않고 규칙의 리터럴이 된다", userId,
                marked -> PlaceholderFiller.fill(marked, attributes, dialect).sql());
        String workflowId = "access-rule-" + UUID.randomUUID();
        // 규칙 값도 고객 DB 로 나가는 문장이라 값을 읽는 그 DB Source 에서 판정받는다. 막히면 규칙을 걸 수 없으므로 셰이핑 거부다 —
        // 규칙 없이 실행하지 않는다. 사유는 판정 문구를 싣지 않는다: 거부 사유는 사람에게 보이고 소스의 정체를 담지 않는다.
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate.getIfAvailable(),
                executable, connection, userId, workflowId, QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            log.info("Query Guard gate BLOCK (Access Rule 값 조회): workflowId={}, connectionId={}, reason={}",
                    workflowId, connection.getId(), admission.decision().getErrorMessageText());
            throw new AccessRuleSources.Refused("Query Guard 가 다른 DB Source 의 권한 조건 조회를 막아 Access Rule 을 "
                    + "걸 수 없습니다.");
        }
        List<Object[]> rows = new ArrayList<>();
        List<ColumnType> types = new ArrayList<>();
        boolean cut;
        try {
            cut = admission.run(clearance -> sqlExecutor.getObject().streamBounded(executable, connection,
                    new SqlExecutor.BoundedRead(maxRows), workflowId, userId, new SqlExecutor.RowBatchHandler() {
                        @Override
                        public void onHeader(List<ColumnHeader> columns) {
                            columns.forEach(column -> types.add(column.type()));
                        }

                        @Override
                        public void onBatch(List<Object[]> batch) {
                            // 값은 실행 대상의 리터럴이 된다 — 소스에서 맞던 행을 그대로 맞히려면 CHAR 의 칸 채우기를 떼고 옮긴다.
                            for (Object[] row : batch) {
                                rows.add(carried(row, types));
                            }
                        }
                    }, clearance));
        } catch (Exception e) {
            throw new IllegalStateException("다른 DB Source 조회 실패", e);
        }
        // 상한에 닿기 전에 끊겼다면 소스(PROXY gateway)가 앞 행만 준 것이다 — 호출자의 "상한 초과" 셈으로는 보이지 않고,
        // 빠진 값은 NOT IN · NOT EXISTS 자리에서 막을 행을 허용한다. 앞 행으로 규칙을 만들지 않고 셰이핑을 거부한다.
        if (cut && rows.size() < maxRows) {
            throw new AccessRuleSources.Refused("다른 DB Source 가 권한 조건 결과의 앞 행만 돌려주어 Access Rule 을 "
                    + "걸 수 없습니다.");
        }
        return rows;
    }

    private static Object[] carried(Object[] row, List<ColumnType> types) {
        Object[] out = row.clone();
        for (int i = 0; i < out.length && i < types.size(); i++) {
            if (types.get(i) != null) {
                out[i] = types.get(i).carried(out[i]);
            }
        }
        return out;
    }
}
