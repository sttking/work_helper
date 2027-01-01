package com.daquv.quvi.service.sql;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessShaper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;

/**
 * 한 문장이 갈 좌표를 <b>참조 semantic table 에서</b> 푼다 — DbSource 와, 그 DbSource 의 문법에 맞춘 client 들.
 *
 * <p>왜 Setting 이 아닌가: Setting 은 Universe 를 가리키고 Universe 는 소스를 여럿 들 수 있다. Universe 에서 DbSource
 * 하나를 골라 turn 내내 쓰면 소스가 둘인 순간 답이 없어지고, 조용히 첫 번째를 고르면 <b>다른 소스의
 * 문법으로 셰이핑한 SQL 이 엉뚱한 DB 로 나간다.</b> 문장이 어느 소스에 속하는지는 이미
 * {@code SqlSourceRouter} 가 참조 semantic table 에서 유도해 두었으므로, 그 좌표를 실행 자원으로 바꾸는 것이
 * 이 클래스가 하는 전부다.
 *
 * <p>client 를 여기서 만드는 이유: 권한 셰이핑도 SL wrapping 전개도 <b>그 문장의 dialect</b> 로 파싱·
 * 생성해야 한다. main dialect 로 만든 client 를 다른 소스의 문장에 쓰면 파싱이 실패하거나 — 더 나쁘게 —
 * 성공한 채 다른 뜻이 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StatementTargetResolver {

    private final UniverseService universeService;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;

    /**
     * @param connection 이 문장이 실행될 DbSource. 좌표를 못 풀면 {@code null} — 호출자가 거부 문구를 정한다
     * @param sqlAnalysis 이 문장을 파싱·재생성할 client. <b>SL wrapping 전개가 SQL 을 다시 찍으므로</b>
     *                      dialect 가 틀리면 그것이 곧 cross-dialect 번역이 된다 — 시스템이 하지
     *                      않기로 한 바로 그것이다
     * @param shaperUnavailable 셰이퍼를 만들다 실패했다 — 규칙이 있는지 알 수 없으니 셰이핑은 거부로 돌려야 한다.
     *                          셰이퍼가 {@code null} 인 것과 다르다: 그쪽은 Semantic Layer 가 없어 걸 규칙이 없는 구성이다
     */
    public record Target(DbSource connection, AccessShaper accessShaper,
                         String dialect,
                         SqlAnalysisService sqlAnalysis, boolean shaperUnavailable) {

        public Target(DbSource connection, AccessShaper accessShaper, String dialect,
                SqlAnalysisService sqlAnalysis) {
            this(connection, accessShaper, dialect, sqlAnalysis, false);
        }

        public boolean resolved() {
            return connection != null;
        }

        Target withConnection(DbSource current) {
            return new Target(current, accessShaper, dialect, sqlAnalysis, shaperUnavailable);
        }
    }

    /**
     * @param universeSourceId {@code SqlSourceRouter} 가 유도한 binding. {@code null} 이면 이 문장은
     *                         semantic table 을 하나도 안 짚었다는 뜻이라 {@code fallback} 의 좌표로 간다. 아니면서
     *                         그 연결을 못 읽으면 {@code fallback} 이 아니라 미해소 {@link Target} 을 낸다
     * @param fallback         호출자의 좌표 — 질문 turn 은 기본 좌표(Universe 가 묶은 순서의 첫 DB Source), 소스에
     *                         매인 호출자(DB Browse 편집기 등)는 그 소스다. 소스가 여럿이어도 비지 않고, 좌표가 없을 때만
     *                         DbSource 가 {@code null} 이다.
     *                         그 DbSource 는 좌표(id)로만 읽는다 — 내는 {@link Target} 의 연결은 언제나 지금 저장된 행이다
     */
    public Target resolve(Long universeSourceId, String userId, Long versionId, Target fallback) {
        if (universeSourceId == null) {
            return withStoredConnection(fallback);
        }
        DbSource connection = universeService.dbConnectionForBinding(universeSourceId).orElse(null);
        if (connection == null) {
            // 기본 좌표로 내려가지 않는다 — 지목된 소스 대신 다른 소스가 답하면 실패로 보이지 않는 오답이 된다.
            log.info("[source] binding {} 의 연결을 찾지 못했다 — 좌표 미해소", universeSourceId);
            return new Target(null, null, null, null);
        }
        // 기본 좌표와 같은 DbSource 이면 이미 만들어 둔 client 를 그대로 쓴다 — 소스가 하나뿐인 Universe 에서
        // 이 경로가 곧 종전 동작이고, client 를 새로 만들 이유가 없다. 연결은 방금 읽은 행이다: 기본 좌표의 것은 turn
        // 시작에 읽은 사본이라, 그 사이 수정·비활성화가 commit 됐으면 옛 지문으로 실행 경로를 다시 세우고 비활성
        // 판정도 지나간다.
        if (fallback != null && fallback.connection() != null
                && connection.getId() != null
                && connection.getId().equals(fallback.connection().getId())) {
            return fallback.withConnection(connection);
        }
        String dialect = connection.resolveDialect();
        // 분석기와 셰이퍼가 같은 version 을 본다 — loader 를 나눠 들면 문장 하나에 manifest 를 두 번 읽는다.
        SemanticLayerLoader loader = versionId != null
                ? new SemanticLayerLoader(userId, semanticService, versionId)
                : new SemanticLayerLoader(userId, semanticService);
        return new Target(connection,
                sqlServiceFactory.createAccessShaper(dialect, loader),
                dialect,
                sqlServiceFactory.createSqlAnalysis(dialect, loader));
    }

    /** 이 Universe 가 묶은 DB 소스들의 방언 — 묶인 순서, 중복 없이. 방언을 내지 못하는 소스는 빠진다. */
    public List<String> boundDialects(Long universeId) {
        if (universeId == null) {
            return List.of();
        }
        Set<String> dialects = new LinkedHashSet<>();
        for (Long connectionId : universeService.dbSourceIdsOf(universeId)) {
            DbSource connection = universeService.storedDbConnection(connectionId).orElse(null);
            if (connection == null || connection.getDbType() == null) {
                continue;
            }
            String dialect = connection.resolveDialect();
            if (dialect != null && !dialect.isBlank()) {
                dialects.add(dialect);
            }
        }
        return List.copyOf(dialects);
    }

    // 못 읽으면 사본을 그대로 쓴다 — DB Source 는 지워지지 않으므로, 못 읽는 것은 저장된 적 없는 연결뿐이다.
    private Target withStoredConnection(Target fallback) {
        if (fallback == null || fallback.connection() == null || fallback.connection().getId() == null) {
            return fallback;
        }
        return universeService.storedDbConnection(fallback.connection().getId())
                .map(fallback::withConnection)
                .orElse(fallback);
    }
}
