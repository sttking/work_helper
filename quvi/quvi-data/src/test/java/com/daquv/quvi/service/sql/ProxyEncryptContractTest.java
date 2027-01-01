package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * boundary — gateway 의 {@code /encrypt}: 요청은 {@code {keyName, values, workflowId, userId}} 를 {@code {base}/encrypt} 로 보내고,
 * 응답 캐리어의 행은 보낸 값의 차례대로 하나씩 암호문으로 읽힌다(null 값의 자리는 null). 행 수가 다르거나, 컬럼이 하나가 아니거나,
 * null 이 아닌 값의 자리가 빈 응답은 wire 위반으로 거절한다.
 * Rule: PX-C15
 */
class ProxyEncryptContractTest {

    private final EgressHttpClient egress = mock(EgressHttpClient.class);
    private final ProxyService proxy = new ProxyService(egress, new LegacySchemaResponseAdapter(), 30000L);
    private final List<String> sent = new ArrayList<>();

    @Test
    void valuesGoOutWithTheKeyNameAndComeBackInOrder() throws Exception {
        answer("{\"success\":true,\"columns\":[{\"name\":\"value\",\"type\":\"VARCHAR\"}],"
                + "\"rows\":[[\"c1\"],[null],[\"c3\"]]}");

        List<String> out = proxy.encryptValues(gateway(), "customer.phone", Arrays.asList("010", null, "011"),
                "pipeline-run-7", "user1");

        assertThat(out).containsExactly("c1", null, "c3");
        JsonNode body = JsonMappers.DEFAULT.readTree(sent.get(1));
        assertThat(sent.get(0)).isEqualTo("https://gw.example.com/encrypt");
        assertThat(body.path("keyName").asText()).isEqualTo("customer.phone");
        assertThat(body.path("values").toString()).isEqualTo("[\"010\",null,\"011\"]");
        assertThat(body.path("workflowId").asText()).isEqualTo("pipeline-run-7");
        assertThat(body.path("userId").asText()).isEqualTo("user1");
    }

    @Test
    void aResponseWithAnotherRowCountIsRejected() throws Exception {
        answer("{\"success\":true,\"columns\":[{\"name\":\"value\",\"type\":\"VARCHAR\"}],\"rows\":[[\"c1\"]]}");

        assertThatThrownBy(() -> proxy.encryptValues(gateway(), "k", List.of("a", "b"), null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("/encrypt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[[\"c1\"],[null]]", "[[\"c1\"],[]]", "[[\"c1\"],null]"})
    void aMissingCiphertextForARealValueIsRejectedByPositionWithoutTheValue(String rows) throws Exception {
        answer("{\"success\":true,\"columns\":[{\"name\":\"value\",\"type\":\"VARCHAR\"}],\"rows\":" + rows + "}");

        assertThatThrownBy(() -> proxy.encryptValues(gateway(), "k", List.of("010", "011"), null, null))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR))
                .hasMessageContaining("2번째")
                .hasMessageNotContaining("011");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"columns\":[],\"rows\":[[]]",
            "\"columns\":[{\"name\":\"a\",\"type\":\"VARCHAR\"},{\"name\":\"b\",\"type\":\"VARCHAR\"}],\"rows\":[[\"010\",\"c1\"]]"})
    void aResponseWithOtherThanOneColumnIsRejected(String carrier) throws Exception {
        answer("{\"success\":true," + carrier + "}");

        assertThatThrownBy(() -> proxy.encryptValues(gateway(), "k", List.of("010"), null, null))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR))
                .hasMessageContaining("컬럼 수");
    }

    private void answer(String response) throws Exception {
        when(egress.postJson(any(), anyString(), anyString(), any(), anyLong())).thenAnswer(inv -> {
            sent.add(inv.getArgument(1));
            sent.add(inv.getArgument(2));
            return response;
        });
    }

    private static DbSource gateway() {
        DbSource g = ConnectionFixtures.createProxyConnection();
        g.setHost("https://gw.example.com");
        g.setPort(null);
        return g;
    }
}
