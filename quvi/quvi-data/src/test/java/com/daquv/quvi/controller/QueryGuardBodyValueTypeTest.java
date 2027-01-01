package com.daquv.quvi.controller;

import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.QueryGuardMeasurementOperator;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSimilarityBenchService;
import com.daquv.quvi.service.queryguard.QueryGuardSimilarityProbeService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlQueryService;
import com.daquv.quvi.service.queryguard.QueryGuardTrialRunRegistry;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — Query Guard API 본문의 {@code sql}·{@code note} 에 문자열이 아닌 JSON 값(숫자·배열·객체)이 오면
 * 클라이언트 입력 오류(400)이거나 값이 없는 것으로 읽히지, 서버 오류(500)가 되지 않는다.
 */
class QueryGuardBodyValueTypeTest {

    private static final long CONN = 1L;
    private static final long SQL_ID = 10L;

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
        QueryGuardSimilarityProbeService probe = new QueryGuardSimilarityProbeService(
                mock(SimilarityService.class), lifecycle, mock(QueryGuardSettingsResolver.class),
                mock(DbSourceRepository.class), mock(SqlExecutor.class), PhysicalSqlGateways.passthrough(),
                mock(QueryGuardExecuteService.class), mock(QueryGuardTrialRunRegistry.class),
                mock(QueryGuardMeasurementOperator.class));
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new QueryGuardPoolController(lifecycle, mock(QueryGuardSqlQueryService.class),
                                mock(QueryGuardSettingsResolver.class), scopeGuard),
                        new QueryGuardSimilarityController(probe, mock(QueryGuardSimilarityBenchService.class),
                                scopeGuard))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(lifecycle.findById(SQL_ID)).thenReturn(QueryGuardSql.builder().id(SQL_ID).dbConnectionId(CONN).build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/query-guard/sql/inject", "/query-guard/similarity/search",
            "/query-guard/similarity/trial-run"})
    void nonStringSqlIsBadRequest(String path) throws Exception {
        for (String sql : new String[]{"123", "[\"SELECT 1\"]", "{\"q\":\"SELECT 1\"}"}) {
            mockMvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"dbConnectionId\":" + CONN + ",\"sql\":" + sql + "}"))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void nonStringNoteIsReadAsNoNote() throws Exception {
        for (String path : new String[]{"/query-guard/sql/" + SQL_ID + "/demote",
                "/query-guard/sql/" + SQL_ID + "/requeue"}) {
            mockMvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"note\":42}"))
                    .andExpect(status().isOk());
        }
    }
}
