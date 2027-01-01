package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 문장 하나가 어디서 돌지를 정한다 — 참조 테이블을 semantic table 로 풀어 <b>한 source 면 거기서, 서브쿼리 단위로 갈리면
 * 조각으로 나눠 federation</b>. 사람이 쓴 문장(Gold·수집 쿼리)이 같은 규칙을 타게 하는 한 자리다.
 *
 * <p>소스를 고르는 것은 문장을 바꾸지 않는다. 문장이 어느 어휘(Semantic Layer·물리)로 쓰였든 같은 판정이다 —
 * semantic table 은 논리명과 물리 테이블명으로 둘 다 색인된다. 그 문장을 어떤 관문에 태울지는 호출자가 정한다.
 *
 * <p>계약: Universe 가 DB 소스를 하나만 들면 semantic table 을 하나도 안 짚은 문장도 그 소스로 간다. 둘 이상이면 semantic table 을
 * 짚지 않은 문장은 소스를 유도할 근거가 없어 거부한다 — 기본 소스를 고르면 다른 소스의 스키마를 향해 쓴 문장이 엉뚱한
 * DB 에서 돈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StatementSourcePlanner {

    private final FederationSqlRunner federationSqlRunner;
    private final SqlSourceRouter sourceRouter;
    private final EvalCaseSqlAnalyzer sqlAnalyzer;
    private final SlVersionService slVersionService;
    private final UniverseService universeService;
    private final DbSourceService dbConnectionService;

    public sealed interface Plan permits Single, FederationSql {
    }

    /** 한 source 에서 끝난다. */
    public record Single(DbSource connection) implements Plan {
    }

    /** source 가 갈려 조각으로 나눠 DuckDB 에서 합친다. */
    public record FederationSql(FederationSqlRunner.Prepared prepared) implements Plan {
    }

    /**
     * @param versionId semantic table 을 읽을 version. {@code null} 이면 Universe 의 main
     * @throws IllegalArgumentException 소스를 정할 수 없거나 나눌 수 없을 때 — 메시지가 곧 작성자에게 가는 사유다
     */
    public Plan plan(String sql, String userId, Long universeId, Long versionId) {
        Long version = versionId != null ? versionId : mainVersionOf(universeId);
        String splitProblem = null;
        if (version != null) {
            try {
                Optional<FederationSqlRunner.Prepared> prepared = federationSqlRunner.prepare(sql, version);
                if (prepared.isPresent()) {
                    return new FederationSql(prepared.get());
                }
            } catch (IllegalArgumentException e) {
                // 나눌 수 없다는 사실은 소스가 갈려 거부될 때에만 까닭으로 붙는다.
                splitProblem = e.getMessage();
            }
            SqlSourceRouter.Route route = sourceRouter.route(version, tablesOf(sql, userId, universeId, version));
            if (route.rejected()) {
                throw new IllegalArgumentException(route.rejectReason()
                        + (splitProblem != null ? " — 나눌 수 없습니다: " + splitProblem : ""));
            }
            if (route.resolved()) {
                DbSource connection = universeService.dbConnectionForBinding(route.universeSourceId())
                        .orElseThrow(() -> new IllegalArgumentException("읽는 테이블의 DB Source 연결을 찾을 수 없습니다."));
                return new Single(connection);
            }
        }
        return universeService.findSoleDbConnectionForUniverse(universeId)
                .<Plan>map(Single::new)
                .orElseThrow(() -> new IllegalArgumentException("읽는 테이블이 이 Universe 의 Semantic Layer 에 하나도 없어"
                        + " 돌릴 DB Source 를 정할 수 없습니다 — DB Source 가 여럿이면 Semantic Layer 에 있는 테이블을 읽어야 합니다."));
    }

    /**
     * 참조 테이블. 분석은 기본 소스의 방언으로 먼저 한다 — 다른 소스의 방언으로만 읽히는 문장(Oracle 의 (+) 조인 등)은
     * 거기서 못 읽혀 비어 돌아가므로, 못 읽었을 때만 Universe 의 다른 방언으로 다시 읽는다.
     */
    public Set<String> tablesOf(String sql, String userId, Long universeId, Long versionId) {
        AnalyzeSqlResult first = analyze(sql, userId, versionId, null);
        if (first != null && first.isValid()) {
            return tableRefs(first);
        }
        for (String dialect : dialectsOf(universeId)) {
            AnalyzeSqlResult retry = analyze(sql, userId, versionId, dialect);
            if (retry != null && retry.isValid()) {
                return tableRefs(retry);
            }
        }
        return Set.of();
    }

    /** 참조 테이블로 유도한 binding. 유도되지 않거나 소스가 갈리면 {@code null}. */
    public Long deriveBinding(String sql, String userId, Long universeId) {
        if (universeId == null || sql == null || sql.isBlank()) {
            return null;
        }
        Long versionId = mainVersionOf(universeId);
        if (versionId == null) {
            return null;
        }
        SqlSourceRouter.Route route = sourceRouter.route(versionId, tablesOf(sql, userId, universeId, versionId));
        if (route.rejected()) {
            log.info("[source-plan] 소스가 갈린 SQL — 유도하지 않음 (user={}, tables={})", userId, route.semanticTableNames());
        }
        return route.universeSourceId();
    }

    /**
     * 지목 없이는 돌 곳이 없는 문장인가 — Universe 가 DB 소스를 여럿 들고 문장이 semantic table 을 하나도 짚지 않을 때다.
     * 소스가 갈린 문장은 {@code false} 다: 나눌지 거부할지는 실행하는 쪽이 정한다.
     *
     * @param versionId semantic table 을 읽을 version. {@code null} 이면 Universe 의 main
     */
    public boolean needsDesignation(String sql, String userId, Long universeId, Long versionId) {
        if (universeId == null || !universeService.holdsSeveralDbSources(universeId)) {
            return false;
        }
        Long version = versionId != null ? versionId : mainVersionOf(universeId);
        SqlSourceRouter.Route route = sourceRouter.route(version, tablesOf(sql, userId, universeId, version));
        return !route.rejected() && !route.resolved();
    }

    private Long mainVersionOf(Long universeId) {
        if (universeId == null) {
            return null;
        }
        return slVersionService.findMainVersionForUniverse(universeId).map(LayerVersion::getVersionId).orElse(null);
    }

    private AnalyzeSqlResult analyze(String sql, String userId, Long versionId, String dialect) {
        try {
            return sqlAnalyzer.createShared(versionId, dialect, userId).analyze(sql, false);
        } catch (RuntimeException e) {
            log.warn("[source-plan] 참조 테이블 분석 실패 (user={}, dialect={}): {}", userId, dialect, e.getMessage());
            return null;
        }
    }

    private List<String> dialectsOf(Long universeId) {
        if (universeId == null) {
            return List.of();
        }
        return universeService.dbSourceIdsOf(universeId).stream()
                .map(dbConnectionService::findById)
                .flatMap(Optional::stream)
                .filter(connection -> connection.getDbType() != null)
                .map(DbSource::resolveDialect)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private static Set<String> tableRefs(AnalyzeSqlResult result) {
        return result.getReferences() == null ? Set.of() : new LinkedHashSet<>(result.getReferences().tables());
    }
}
