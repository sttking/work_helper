package com.daquv.quvi.service.sql;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.util.PromptDates;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Physical SQL 은 이름 해소와 값 해소만 건너뛰고 나머지는 Semantic SQL 과 같이 거친다:
 * 포맷 치환, 그리고 PROXY 연결에서는 셰이핑 바로 앞(셰이핑을 건너뛰는 문장이면 셰이핑이 섰을 자리)의 암호화 표시와
 * 실행문에 실린 복호화 목록. 같은 문장이 어느 화면에서 도느냐에 따라 다른 문장으로 나가지 않는다. PROXY 에서 표시할 근거(manifest)를
 * 들 셰이퍼를 만들지 못하면 표시 없이 나가지 않고 거부한다.
 *
 * Rule: PX-IENC6, SX-A2, SX-I2
 */
class PhysicalSqlPipelineTest {

    private static final String ENC_SQL = "SELECT acct FROM account WHERE acct = '110-234'";
    private static final String ENC_WRAPPED = "SELECT acct FROM account WHERE acct = '{{enc.PA:110-234}}'";
    private static final Map<String, Object> DECRYPT = Map.of("decrypt", Map.of("columns", List.of(
            Map.of("index", 0, "resultColumn", "acct", "sourceColumn", "acct", "decryptKeyName", "PD"))));

    private static Map<String, Object> encManifest() {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", "acct");
        element.put("column", "acct");
        element.put("enc_key", "PA");
        element.put("dec_key", "PD");
        return Map.of("semantic_tables", List.of(Map.of(
                "name", "account", "node_relation", Map.of("alias", "account"),
                "columns", List.of(element))));
    }

    private static DbSource connection(ConnectionType type) {
        return DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(type).databaseName("db").build();
    }

    /** 이 연결의 Universe main 셰이퍼가 {@code shaper} 인 관문 — 호출자가 셰이퍼를 들지 않은 경로의 모양이다. */
    @SuppressWarnings("unchecked")
    private static PhysicalSqlGateway gateway(AccessShaper shaper) {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);

        AccessShapingService shaping = spy(AccessShapingFixtures.sameSource());
        doReturn(Optional.of(shaper)).when(shaping).shaperForConnection(any(), any());
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);
        return new PhysicalSqlGateway(factory, provider);
    }

    /** 이 연결의 셰이퍼를 만들다 실패하는 관문 — Universe 를 하나로 정하지 못하는 경우 같은 것이다. */
    @SuppressWarnings("unchecked")
    private static PhysicalSqlGateway failingGateway() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);

        AccessShapingService shaping = spy(AccessShapingFixtures.sameSource());
        doThrow(new IllegalStateException("Universe 를 하나로 정할 수 없다")).when(shaping).shaperForConnection(any(), any());
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);
        return new PhysicalSqlGateway(factory, provider);
    }

    private static AccessShaper encShaper(AtomicReference<String> shapedInput) {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.manifest()).thenReturn(encManifest());
        when(shaper.encryptionKeys(any())).thenReturn(EncWrapper.Keys.of(encManifest()));
        when(shaper.applyAccessRules(any(), any(), any())).thenAnswer(inv -> {
            shapedInput.set(inv.getArgument(0));
            return AccessShaper.ShapeResult.notApplied(inv.getArgument(0));
        });
        return shaper;
    }

    @Test
    @DisplayName("사람에게 행을 돌려주는 Physical SQL 도 PROXY 면 셰이핑 앞에서 암호화 표시를 받고, 복호화 목록이 실행문에 붙는다")
    void shapedPhysicalSqlIsMarkedBeforeShapingOnProxy() {
        AtomicReference<String> shapedInput = new AtomicReference<>();

        PhysicalSqlGateway.Shaped shaped = gateway(encShaper(shapedInput)).shaped(ENC_SQL,
                connection(ConnectionType.PROXY), "u-1", SqlExecutionOption.EXECUTE, "test", null);

        assertThat(shapedInput.get()).isEqualTo(ENC_WRAPPED);
        assertThat(shaped.sql().sql()).isEqualTo(ENC_WRAPPED);
        assertThat(shaped.sql().proxyParams()).isEqualTo(DECRYPT);
    }

    @Test
    @DisplayName("PROXY 가 아니면 Physical SQL 도 감싸지 않는다")
    void shapedPhysicalSqlIsNotMarkedOffProxy() {
        AtomicReference<String> shapedInput = new AtomicReference<>();

        PhysicalSqlGateway.Shaped shaped = gateway(encShaper(shapedInput)).shaped(ENC_SQL,
                connection(ConnectionType.JDBC), "u-1", SqlExecutionOption.EXECUTE, "test", null);

        assertThat(shaped.sql().sql()).isEqualTo(ENC_SQL);
        assertThat(shaped.sql().proxyParams()).isNull();
    }

    @Test
    @DisplayName("Physical SQL 의 포맷 토큰도 실행 시점 값으로 메워진 뒤 셰이핑된다")
    void shapedPhysicalSqlHasFormatsSubstituted() {
        AtomicReference<String> shapedInput = new AtomicReference<>();
        String today = LocalDate.now(PromptDates.zone()).format(DateTimeFormatter.ofPattern("yyyyMMdd"));

        PhysicalSqlGateway.Shaped shaped = gateway(encShaper(shapedInput)).shaped(
                "SELECT amt FROM t_order WHERE d >= '{{today}}'",
                connection(ConnectionType.JDBC), "u-1", SqlExecutionOption.EXECUTE, "test", null);

        assertThat(shapedInput.get()).isEqualTo("SELECT amt FROM t_order WHERE d >= '" + today + "'");
        assertThat(shaped.sql().sql()).doesNotContain("{{");
    }

    @Test
    @DisplayName("셰이핑을 건너뛰는 Physical SQL 도 셰이핑이 섰을 자리에서 암호화 표시를 받는다")
    void unshapedPhysicalSqlIsMarkedWhereShapingWouldSit() {
        ExecutableSql executable = gateway(encShaper(new AtomicReference<>())).unshaped(ENC_SQL,
                connection(ConnectionType.PROXY), "행이 사람에게 가지 않는다", "operator");

        assertThat(executable.sql()).isEqualTo(ENC_WRAPPED);
        assertThat(executable.proxyParams()).isEqualTo(DECRYPT);
    }

    @Test
    @DisplayName("PROXY 에서 셰이퍼를 만들지 못하면 사람에게 가는 Physical SQL 은 표시 없이 나가지 않고 거부된다")
    void shapedPhysicalSqlIsRefusedWhenTheShaperCannotBeBuiltOnProxy() {
        PhysicalSqlGateway.Shaped shaped = failingGateway().shaped(ENC_SQL,
                connection(ConnectionType.PROXY), "u-1", SqlExecutionOption.EXECUTE, "test", null);

        assertThat(shaped.rejected()).isTrue();
        assertThat(shaped.sql()).isNull();
    }

    @Test
    @DisplayName("PROXY 에서 셰이퍼를 만들지 못하면 셰이핑을 건너뛰는 Physical SQL 도 표시 없이 나가지 않고 거부되며, 문장 탓이 아니다")
    void unshapedPhysicalSqlIsRefusedWhenTheShaperCannotBeBuiltOnProxy() {
        PhysicalSqlGateway gateway = failingGateway();

        assertThatThrownBy(() -> gateway.unshaped(ENC_SQL,
                connection(ConnectionType.PROXY), "행이 사람에게 가지 않는다", "operator"))
                .isInstanceOfSatisfying(PhysicalSqlGateway.Rejected.class,
                        rejected -> assertThat(rejected.blamesTheStatement()).isFalse());
    }

    @Test
    @DisplayName("셰이핑을 건너뛰는 Physical SQL 이라도 감쌀 수 없는 암호화 조건이면 실행문이 되지 않는다")
    void unshapedPhysicalSqlWithAnUnwrappableConditionIsRefused() {
        PhysicalSqlGateway gateway = gateway(encShaper(new AtomicReference<>()));

        assertThatThrownBy(() -> gateway.unshaped("SELECT acct FROM account WHERE acct LIKE '110%'",
                connection(ConnectionType.PROXY), "행이 사람에게 가지 않는다", "operator"))
                .isInstanceOf(PhysicalSqlGateway.Rejected.class)
                .hasMessageContaining("LIKE");
    }

    @Test
    @DisplayName("암호화 컬럼 처리가 예외로 실패하면 거부 사유에 예외 문구를 싣지 않는다 — 고정 문구만 나간다")
    void encryptionFailureReasonCarriesNoExceptionText() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.encryptionKeys(any())).thenThrow(new IllegalStateException("manifest 내부 구조 노출 문구"));

        PhysicalSqlGateway.Shaped shaped = gateway(shaper).shaped(ENC_SQL,
                connection(ConnectionType.PROXY), "u-1", SqlExecutionOption.EXECUTE, "test", null);

        assertThat(shaped.rejected()).isTrue();
        assertThat(shaped.rejectReason()).isEqualTo(EncWrapper.PROCESSING_FAILED_REASON);
    }

    @Test
    @DisplayName("Access Rule 값을 읽는 문장도 PROXY 면 리터럴은 감싸고 placeholder 자리는 감싸지 않은 채 채운다")
    void ruleValuesStatementIsMarkedButItsPlaceholderSlotsAreNot() {
        ExecutableSql executable = gateway(encShaper(new AtomicReference<>())).unshapedRuleValues(
                "SELECT acct FROM account WHERE acct = '110-234' OR acct = {{acct_no}}",
                connection(ConnectionType.PROXY), "행이 사람에게 가지 않는다", "operator",
                marked -> marked.replace("{{acct_no}}", "'999'"));

        assertThat(executable.sql())
                .isEqualTo("SELECT acct FROM account WHERE acct = '{{enc.PA:110-234}}' OR acct = '999'");
        assertThat(executable.proxyParams()).isEqualTo(DECRYPT);
    }

    @Test
    @DisplayName("Access Rule 값을 읽는 문장도 포맷 토큰은 메우되, 날짜 표현식과 이름이 같은 placeholder 는 채우는 쪽에 남긴다")
    void ruleValuesStatementSubstitutesFormatsButKeepsPlaceholders() {
        String today = LocalDate.now(PromptDates.zone()).format(DateTimeFormatter.ofPattern("yyyyMMdd"));

        ExecutableSql executable = gateway(encShaper(new AtomicReference<>())).unshapedRuleValues(
                "SELECT 1 FROM t_perm WHERE d >= '{{today}}' AND grantee = {{today}}",
                connection(ConnectionType.PROXY), "행이 사람에게 가지 않는다", "operator",
                marked -> marked.replace("{{today}}", "'u-1'"));

        assertThat(executable.sql()).isEqualTo("SELECT 1 FROM t_perm WHERE d >= '" + today + "' AND grantee = 'u-1'");
    }
}
