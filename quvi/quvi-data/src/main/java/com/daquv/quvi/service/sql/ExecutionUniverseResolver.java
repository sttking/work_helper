package com.daquv.quvi.service.sql;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.universe.UniverseService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 저장된 SQL 을 다시 실행하는 표면(DB 브라우저·Saved SQL·보고서)이 <b>어느 Universe 의 큐레이션으로</b>
 * 그 문장을 실행할지 정하는 한 자리.
 *
 * <p>이름 해소와 권한 셰이핑이 이 답을 공유해야 한다 — 갈리면 A 의 semantic table 이름으로 편 문장에
 * B 의 행 규칙이 걸린다. 그래서 {@link SemanticSqlGateway} 가 한 번만 묻고 두 층에 같이 넘긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExecutionUniverseResolver {

    private final SettingService settingService;
    private final UniverseService universeService;
    private final SlVersionQueryService versionQueryService;

    /**
     * 이 사용자의 Universe 가 그 DbSource 를 실제로 묶고 있으면 그것이다 — DbSource 되짚기보다
     * 먼저 본다.
     *
     * <p><b>why</b>: 한 DbSource 위에 Universe 가 둘 이상 설 수 있다(D10). 되짚기는 그때 지목 불가로
     * 던지므로 화면이 통째로 막히고, 하나만 있어도 그것이 이 사용자의 Universe 라는 보장은 없다 —
     * 남의 Universe 큐레이션으로 실행되면 조용히 틀린 테이블·틀린 행이 나온다. 사용자가 볼
     * DbSource 는 애초에 그 사용자의 Universe 에서 풀려 나온 것이라, 여기서 되짚는 것은 이미 아는
     * 답을 버리고 다시 묻는 셈이다.
     *
     * <p>사용자 Universe 밖의 DbSource(Saved SQL 이 지목한 다른 대상 등)이면 되짚기로 내려간다 —
     * 그쪽의 지목 불가 예외도 그대로 살린다.
     */
    public Long resolve(Long dbConnectionId, String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId != null
                && universeService.universeSourceIdFor(universeId, dbConnectionId) != null) {
            return universeId;
        }
        return universeService.universeIdForDbConnection(dbConnectionId);
    }

    /**
     * 문장을 푼 Version 의 Universe 가 그 DbSource 를 묶었으면 그 binding 이다. {@code versionId} 가 null 이거나 그 Universe 가
     * 묶지 않았으면 {@link #bindingOf(Long, String)} 와 같다. 못 짚으면 {@code null} 이다.
     */
    public Long bindingOf(Long dbConnectionId, String userId, Long versionId) {
        // 소스는 Version 과 같은 Universe 에서 짚는다 — 저장물을 대신 돌리는 자리는 저장물의 Universe 로 Version 을 정하는데, 실행하는
        // 사람의 Universe 로 binding 을 짚으면 manifest 의 어느 semantic table 과도 소스가 맞지 않아 Access Rule 이 빠진다.
        Long binding;
        try {
            Long universeId = versionId == null ? null
                    : versionQueryService.findVersionById(versionId).map(LayerVersion::getUniverseId).orElse(null);
            binding = universeId == null ? null : universeService.universeSourceIdFor(universeId, dbConnectionId);
        } catch (RuntimeException e) {
            // 실행하는 사람의 Universe 로 내려가지 않는다 — 그 binding 은 이 Version 의 manifest 와 맞지 않을 수 있다.
            log.warn("Version {} 의 Universe 에서 DbConnection {} 의 binding 을 짚지 못해 소스를 모르는 것으로 둡니다: {}",
                    versionId, dbConnectionId, e.toString());
            return null;
        }
        return binding != null ? binding : bindingOf(dbConnectionId, userId);
    }

    /**
     * 그 DbSource 를 이 사용자의 Universe 가 묶은 binding. 어느 Universe 도 못 짚으면 {@code null} —
     * 호출자는 소스를 모르는 것으로 다룬다.
     */
    public Long bindingOf(Long dbConnectionId, String userId) {
        try {
            return universeService.universeSourceIdFor(resolve(dbConnectionId, userId), dbConnectionId);
        } catch (BusinessException e) {
            // 되짚기의 지목 불가 — 예상된 거절이다. 그래도 남긴다: 이 null 은 뒤에서 "여러 schema 또는 DB Source 에
            // 있어 정할 수 없다" 는 거부로 드러나고, 그 문구만으로는 원인이 Universe 해소였는지 알 수 없다.
            log.debug("DbConnection {} 의 binding 을 정하지 못해 소스를 모르는 것으로 둡니다 (userId={}): {}",
                    dbConnectionId, userId, e.toString());
            return null;
        } catch (RuntimeException e) {
            log.warn("DbConnection {} 의 Universe 해소가 실패해 소스를 모르는 것으로 둡니다 (userId={}): {}",
                    dbConnectionId, userId, e.toString());
            return null;
        }
    }
}
