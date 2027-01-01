package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: property — 기본 좌표로 도는 문장 하나는 Semantic Layer manifest 를 한 번만 읽는다. 이름 해소와 권한
 * 셰이핑이 loader 를 따로 들면 같은 manifest 를 문장마다 두 번 파싱한다(DB 조회·SQL 편집기 실행, 채점 gold).
 */
class OneStatementReadsTheManifestOnceTest {

    private static final Long VERSION_ID = 9L;
    private static final String USER = "user1";
    private static final String SQL = "SELECT amt FROM sales.t_order";

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC)
            .databaseName("db")
            .build();

    private final AtomicInteger manifestReads = new AtomicInteger();
    private SqlServiceFactory factory;
    private SemanticService semanticService;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        semanticService = mock(SemanticService.class);
        lenient().when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenAnswer(inv -> {
            manifestReads.incrementAndGet();
            return "{}";
        });
        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any())).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
        VersionSettingService settings = mock(VersionSettingService.class);
        lenient().when(settings.rejectsOutsideSemanticSchema(any())).thenReturn(false);
        factory = new SqlServiceFactory();
        gateway = new SemanticSqlGateway(factory, mock(SlVersionService.class), semanticService,
                mock(ExecutionUniverseResolver.class), router,
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(), settings);
    }

    @Test
    @DisplayName("분석기·셰이퍼를 들지 않은 호출자(DB 조회)도 manifest 를 한 번만 읽는다")
    void callerWithoutAnalyzerOrShaperReadsOnce() {
        execute(request().build());

        assertThat(manifestReads).hasValue(1);
    }

    @Test
    @DisplayName("같은 Version 의 분석기만 든 호출자(채점 gold)도 셰이퍼가 그 manifest 를 이어 받는다")
    void callerWithAnalyzerOnTheSameVersionReadsOnce() {
        execute(request()
                .analysis(factory.createSqlAnalysis(VERSION_ID, USER, "postgres", semanticService))
                .build());

        assertThat(manifestReads).hasValue(1);
    }

    private void execute(SemanticSqlRequest request) {
        SemanticSqlGateway.Executable executable = gateway.toExecutable(gateway.rewrite(request), request);
        assertThat(executable.rejected()).as(executable.rejectReason()).isFalse();
    }

    private static SemanticSqlRequest.SemanticSqlRequestBuilder request() {
        return SemanticSqlRequest.builder()
                .sql(SQL).userId(USER).connection(CONNECTION).versionId(VERSION_ID)
                .option(SqlExecutionOption.EXECUTE);
    }
}
