package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.config.security.AuthContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * SL analyzer / cascade rewriter 가 분석 직전에 필요로 하는 request 컨텍스트 해소.
 *
 * <p>인증되지 않은 호출(admin 일부 tooling) 도 SL 분석은 동작해야 하므로 userId 는 null 을
 * 허용한다.
 *
 * <p><b>방언은 부르는 사람이 아니라 versionId 가 정한다.</b> 여기에 userId 로 방언을 뽑는 짝을
 * 두지 말 것 — 그러면 같은 카탈로그가 보는 사람마다 다르게 검증된다.
 *
 * <p>⚠️ <b>async worker thread 에서 {@link #currentUserIdOrNull} 에 기대지 말 것</b> —
 * SecurityContext 가 없어 userId 가 null 이 되고, 그러면 manifest 해석이 빈 값이 된다(common
 * Setting 이 있는 배포에서만 통과). quvibot 등 per-workflow 경로는 {@code SqlServiceFactory} 로
 * config 기반 client 를 만들어 여기를 우회한다.
 */
@Component
@RequiredArgsConstructor
public class SlAnalyzerContext {

    private static final String DEFAULT_DIALECT = "postgres";

    private final UniverseService universeService;
    private final LayerVersionRepository layerVersionRepository;
    private final SemanticTableRepository semanticTableRepository;

    public String currentUserIdOrNull() {
        try {
            return AuthContext.getCurrentUserId();
        } catch (BusinessException e) {
            return null;
        }
    }

    /**
     * 그 version 의 Universe 가 든 소스들의 방언 — {@link #resolveDialectForVersion} 의 것이 맨 앞이고 겹치지 않는다. 소스가
     * 하나면 그것 하나다.
     */
    public List<String> dialectsForVersion(Long versionId) {
        Set<String> dialects = new LinkedHashSet<>();
        dialects.add(resolveDialectForVersion(versionId));
        Long universeId = versionId == null ? null
                : layerVersionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        if (universeId != null) {
            for (Long connectionId : universeService.dbSourceIdsOf(universeId)) {
                universeService.storedDbConnection(connectionId)
                        .filter(connection -> connection.getDbType() != null)
                        .ifPresent(connection -> dialects.add(connection.resolveDialect()));
            }
        }
        return List.copyOf(dialects);
    }

    /** 그 version 의 Semantic Table 을 이름으로 찾는 색인 — 조각이 짚은 테이블의 소스를 가릴 때 쓴다. */
    public TableIndex tableIndex(Long versionId) {
        return SemanticIdentityHelper.tableIndex(versionId == null ? List.of()
                : semanticTableRepository.findByVersionIdOrderByNameAsc(versionId));
    }

    /** 그 binding(universe source) 의 DB Source 방언. 모르면 {@code null}. */
    public String dialectOfBinding(Long universeSourceId) {
        return universeService.dbConnectionForBinding(universeSourceId)
                .filter(connection -> connection.getDbType() != null)
                .map(DbSource::resolveDialect)
                .orElse(null);
    }

    /**
     * 저장된 SL 카탈로그(join·expression·gold SQL)를 읽을 때 쓰는 기본 방언 — 그 version 의 universe 가
     * <b>기본 소스</b>로 든 DbSource 에서 푼다. 유도가 안 되면 {@code postgres}.
     *
     * <p><b>why</b>: 여기가 <b>보는 사람</b>의 커넥션에서 방언을 뽑던 시절엔 같은 versionId 의 검증
     * 결과가 누가 부르느냐에 따라 달라졌다 — 2026-08-26 실측: versionId=1515
     * 를 oracle 사용자로 부르면 1건, bigquery 사용자로 부르면 2건이고, versionId=1510 은 개수는
     * 같고 구성원이 다르다. 카탈로그는 보는 사람의 것이 아니라 그 소스의 것이다.
     *
     * <p><b>함정</b>: 소스를 여럿 든 universe 의 join·expression 을 이 방언 하나로 읽지 않는다 — 다른 소스의 조각은
     * 그 소스의 방언으로 읽어야 한다({@link ExprDialect}).
     */
    public String resolveDialectForVersion(Long versionId) {
        if (versionId == null) return DEFAULT_DIALECT;
        Long universeId = layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId).orElse(null);
        if (universeId == null) return DEFAULT_DIALECT;
        String dialect = universeService.dialectHintForUniverse(universeId);
        return dialect == null ? DEFAULT_DIALECT : dialect;
    }
}
