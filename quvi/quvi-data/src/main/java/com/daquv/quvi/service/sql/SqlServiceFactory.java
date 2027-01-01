package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import org.springframework.stereotype.Service;
import com.daquv.quvi.service.sql.access.AccessShaper;

/**
 * SQL 을 읽고 손대는 서비스들의 조립처 — 분석({@link SqlAnalysisService})과 권한 셰이핑
 * ({@link AccessShaper}).
 *
 * <p>둘 다 방언과 SL manifest 를 인스턴스에 묶어 쓰므로 호출자마다 새로 만든다. 그 조립에
 * 필요한 것(dialect · loader)이 호출자마다 다른 자리에서 오기 때문에 팩토리가 있다.
 */
@Service
public class SqlServiceFactory {

    /**
     * 호출자가 이미 가진 {@link SemanticLayerLoader} 를 주입해야 한다 — ExecuteAgent 는 프롬프트
     * 조립 경로와 분석 경로가 같은 loader 를 공유해, 한 요청에서 manifest 를 DB 에서 두 번
     * 시리얼라이즈하지 않는다.
     */
    public SqlAnalysisService createSqlAnalysis(
            QuviRuntimeConfiguration config,
            SemanticLayerLoader semanticLayerLoader) {
        return createSqlAnalysis(config.getSemanticDialect(), semanticLayerLoader);
    }

    /**
     * config 기반 SL 분석기 생성 (quvibot 등 per-workflow {@code config} 를 보유한 호출자용).
     * dialect/userId 를 {@code config} 에서 가져오므로 ThreadLocal(SecurityContext) 에 의존하지
     * 않는다 — async worker thread 에서도 안전. NL2SQL 의 config 기반 조립 패턴과 동일.
     * loader 는 {@code config.getUserId()} + 런타임 {@code versionId}(편집 branch) 로 빌드한다.
     */
    public SqlAnalysisService createSqlAnalysis(
            QuviRuntimeConfiguration config,
            Long versionId,
            SemanticService semanticService) {
        return createSqlAnalysis(config, loader(config.getUserId(), versionId, semanticService));
    }

    /**
     * 호출자가 만든 loader 로 조립한다 — 같은 문장의 셰이퍼와 manifest 를 한 번만 읽으려는 곳이 쓴다.
     */
    public SqlAnalysisService createSqlAnalysis(String dialect, SemanticLayerLoader loader) {
        requireDialect(dialect);
        requireLoader(loader);
        return new SqlAnalysisService(loader, dialect);
    }

    /**
     * {@code compile} 만 쓰는 호출자용 — manifest 없이 dialect 하나로 만든다.
     * {@code analyze} 계열은 이 인스턴스에서 SL 치환을 하지 않는다.
     */
    public SqlAnalysisService createCompileOnly(String dialect) {
        requireDialect(dialect);
        return new SqlAnalysisService(null, dialect);
    }

    /**
     * SL 분석기 생성 — admin CRUD 흐름
     * (Join/Expression/EvalCase expr 분석, rename cascade) 이 호출한다.
     *
     * @param versionId       manifest version (null 이면 active version 사용)
     * @param userId          manifest loader 가 쓸 사용자 PK
     * @param dialect         null/blank 금지
     * @param semanticService SemanticLayerLoader 가 manifest 를 가져올 때 사용
     */
    public SqlAnalysisService createSqlAnalysis(
            Long versionId,
            String userId,
            String dialect,
            SemanticService semanticService) {
        requireDialect(dialect);
        return new SqlAnalysisService(loader(userId, versionId, semanticService), dialect);
    }

    /**
     * Access Rule(행/열) 셰이퍼 생성 (config 기반). analyze 와 동일하게 현재 SL manifest 를 싣는
     * SemanticLayerLoader 를 주입한다. NL2SQL ExecuteAgent 가 호출.
     */
    public AccessShaper createAccessShaper(
            QuviRuntimeConfiguration config,
            SemanticLayerLoader semanticLayerLoader) {
        return createAccessShaper(config.getSemanticDialect(), semanticLayerLoader);
    }

    /** 호출자가 만든 loader 로 조립한다 — 같은 문장의 분석기와 manifest 를 한 번만 읽으려는 곳이 쓴다. */
    public AccessShaper createAccessShaper(String dialect, SemanticLayerLoader loader) {
        requireDialect(dialect);
        requireLoader(loader);
        return new AccessShaper(loader, dialect);
    }

    /**
     * RLS 셰이퍼 생성 (admin/test CRUD 흐름). manifest loader 는 {@code versionId}
     * (null 이면 active) 로 빌드. SemanticAccessRuleService(미리보기 검증)·
     * EvalComparisonService(gold 셰이핑) 가 호출.
     */
    public AccessShaper createAccessShaper(
            Long versionId,
            String userId,
            String dialect,
            SemanticService semanticService) {
        requireDialect(dialect);
        return new AccessShaper(loader(userId, versionId, semanticService), dialect);
    }

    private static SemanticLayerLoader loader(
            String userId, Long versionId, SemanticService semanticService) {
        return versionId != null
                ? new SemanticLayerLoader(userId, semanticService, versionId)
                : new SemanticLayerLoader(userId, semanticService);
    }

    private static void requireDialect(String dialect) {
        if (dialect == null || dialect.isBlank()) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "dialect 가 필요합니다");
        }
    }

    private static void requireLoader(SemanticLayerLoader loader) {
        if (loader == null) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "SemanticLayerLoader 가 필요합니다");
        }
    }

}
