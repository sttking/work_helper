package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.Exemption;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-03 Oracle 시험에서 MakeDataResponse 가 `sql` 로 받은 표의 합계를 채우지 못했다.
 * 오라클 NUMBER 는 전부 BigDecimal 로 오는데, agent 문장을 읽는 길이 화면 미리보기용 변환으로 그것을 문자열로 바꿔
 * 템플릿 평가기가 "숫자가 아니다"(NOT_A_NUMBER·FORMAT_SPEC)로 거절했다. 값으로 계산하는 호출자는 BigDecimal 을 그대로
 * 받고, 기본(화면·모델로 JSON 이 나가는 호출자)은 지금처럼 문자열이다.
 *
 * <p>Spring 컨텍스트를 띄우지 않는다 — 드라이버가 준 행이 결과 DTO 에 담기는 구간만 본다.
 */
class DbBrowseAgentReadKeepsDecimalTest {

    private static final String USER = "u";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.ORACLE).databaseName("db").build();
    private static final BigDecimal AMOUNT = new BigDecimal("24218073300");

    private final DbBrowseService service = service();

    @Test
    void aCallerThatComputesGetsTheDecimalAsItCame() {
        SqlQueryResultDto result = service.agentStatement(
                CONNECTION, USER, "SELECT amount, n, label FROM t", null, true)
                .read(0, 10, Exemption.because("test"));

        assertThat(result.rows().get(0)).containsExactly(AMOUNT, 5236L, "서울");
    }

    @Test
    void theDefaultStillTurnsTheDecimalIntoAPlainString() {
        SqlQueryResultDto result = service.agentStatement(
                CONNECTION, USER, "SELECT amount, n, label FROM t", null, false)
                .read(0, 10, Exemption.because("test"));

        assertThat(result.rows().get(0)).containsExactly("24218073300", 5236L, "서울");
    }

    private static DbBrowseService service() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten("SELECT amount, n, label FROM t"));
        when(semantic.toExecutable(any(), any()))
                .thenReturn(ExecutableSqlFixtures.executable("SELECT amount, n, label FROM t"));
        when(semantic.resolveVersionId(any())).thenReturn(1L);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(
                    new ColumnHeader("amount", ColumnType.OTHER),
                    new ColumnHeader("n", ColumnType.OTHER),
                    new ColumnHeader("label", ColumnType.OTHER)));
            handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{AMOUNT, 5236L, "서울"})));
            return false;
        });

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
