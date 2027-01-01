package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 암호화 미리보기는 실행 직전 이름 해소(EXPRESSION() 전개 포함)를 거친 문장을 감싼다. 그래서 semantic
 * 이름으로 쓴 조건도 실행처럼 감싸 보이고, 요청 JSON 의 sql 은 게이트웨이가 받을 물리 이름의 문장이며, 펴지 못한
 * EXPRESSION() 은 실행처럼 거부로 보인다.
 *
 * Rule: SL-C1
 */
class EncPreviewWrapsWhatTheGatewayReceivesTest {

    private static final Long VERSION = 1L;
    private static final Long TABLE = 10L;

    @Test
    void aConditionOnASemanticColumnNameIsWrappedUnderItsPhysicalName() {
        Map<String, Object> c = onlyCase(
                "SELECT customer_acct_4 FROM AcctTransaction WHERE customer_acct_4 = '110-234'");

        assertThat(c.get("rejected")).isEqualTo(false);
        assertThat(c.get("applied")).isEqualTo(true);
        String wrapped = (String) c.get("wrappedSql");
        assertThat(wrapped).contains("T002M235").contains("acct_no = '{{enc.PA:110-234}}'")
                .doesNotContain("AcctTransaction").doesNotContain("customer_acct_4 =");
        assertThat(((Map<?, ?>) c.get("request")).get("sql")).isEqualTo(wrapped);
    }

    @Test
    void anExpressionCallIsExpandedBeforeWrapping() {
        Map<String, Object> c = onlyCase("SELECT amount FROM AcctTransaction WHERE EXPRESSION('vip_account')");

        assertThat(c.get("applied")).isEqualTo(true);
        assertThat((String) c.get("wrappedSql")).contains("acct_no = '{{enc.PA:999-001}}'")
                .doesNotContain("EXPRESSION");
    }

    @Test
    void anExpressionCallThatCannotBeExpandedIsShownAsRefused() {
        Map<String, Object> c = onlyCase("SELECT amount FROM AcctTransaction WHERE EXPRESSION('no_such_expression')");

        assertThat(c.get("rejected")).isEqualTo(true);
        assertThat(c.get("rejection")).isNotNull();
        assertThat(c).doesNotContainKey("request");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> onlyCase(String sql) {
        Map<String, Object> out = service().preview(VERSION, TABLE, sql);
        List<Map<String, Object>> cases = (List<Map<String, Object>>) out.get("cases");
        assertThat(cases).hasSize(1);
        return cases.get(0);
    }

    private static SemanticEncPreviewService service() {
        SemanticTable model = mock(SemanticTable.class);
        when(model.getUniverseSourceId()).thenReturn(5L);
        SemanticTableRepository tables = mock(SemanticTableRepository.class);
        when(tables.findById(any())).thenReturn(Optional.of(model));
        UniverseService universes = mock(UniverseService.class);
        when(universes.dbConnectionForBinding(5L)).thenReturn(Optional.of(DbSource.builder()
                .id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build()));
        SlVersionSerializer serializer = mock(SlVersionSerializer.class);
        when(serializer.serialize(VERSION)).thenReturn(manifest());
        return new SemanticEncPreviewService(tables, mock(SemanticColumnRepository.class), serializer,
                mock(SemanticAccessRuleService.class), universes);
    }

    private static Map<String, Object> manifest() {
        Map<String, Object> acct = new LinkedHashMap<>();
        acct.put("name", "customer_acct_4");
        acct.put("column", "acct_no");
        acct.put("enc_key", "PA");
        Map<String, Object> amount = Map.of("name", "amount", "column", "amt");
        Map<String, Object> vip = new LinkedHashMap<>();
        vip.put("name", "vip_account");
        vip.put("expr", "AcctTransaction.customer_acct_4 = '999-001'");
        vip.put("referenceable", true);
        return Map.of(
                "semantic_tables", List.of(Map.of(
                        "name", "AcctTransaction",
                        "node_relation", Map.of("alias", "T002M235"),
                        "columns", List.of(acct, amount))),
                "expressions", List.of(vip));
    }
}
