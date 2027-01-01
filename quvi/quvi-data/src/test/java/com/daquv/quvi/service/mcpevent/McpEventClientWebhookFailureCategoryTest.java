package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLHandshakeException;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11, client webhook 에 보내다 난 IOException 중 시간 초과·TLS·연결 거절이 아닌 것(이름을 못 풂, 연결이
 * 중간에 끊김, egress 가 감싼 비IO 원인)이 모두 {@code connection_refused} 로 남아 화면에서 진짜 거절과 구별되지 않았다(#2644).
 * 이제 그런 실패는 {@code io_error} 이고, 진짜 거절만 {@code connection_refused} 다.
 */
class McpEventClientWebhookFailureCategoryTest {

    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);
    private static final String URL = "https://93.184.216.34/hook";

    @Test
    void aFailureOfUnknownCauseIsNotLabeledARefusal() throws Exception {
        assertThat(deliverFailingWith(new UnknownHostException("hook.example"))).isEqualTo("io_error");
        assertThat(deliverFailingWith(new EOFException("EOF reached while reading"))).isEqualTo("io_error");
        assertThat(deliverFailingWith(new IOException("egress request failed", new IllegalStateException()))).isEqualTo("io_error");
        assertThat(verifyFailingWith(new IOException("connection reset"))).isEqualTo("io_error");
    }

    @Test
    void theKnownCausesKeepTheirOwnCategory() throws Exception {
        assertThat(deliverFailingWith(new ConnectException("Connection refused"))).isEqualTo("connection_refused");
        assertThat(deliverFailingWith(new HttpTimeoutException("timed out"))).isEqualTo("timeout");
        assertThat(deliverFailingWith(new SSLHandshakeException("PKIX path building failed"))).isEqualTo("tls_error");
    }

    private static String deliverFailingWith(IOException failure) throws IOException {
        McpEventDelivery.Result result = webhookFailingWith(failure).deliver(subscription(), new McpEventSubscription.Occurrence(1,
                "ev-1", Instant.parse("2026-11-15T00:00:00Z"), JsonNodeFactory.instance.objectNode()), "cursor-1");
        assertThat(result.delivered()).isFalse();
        assertThat(result.retryable()).isTrue();
        return result.category();
    }

    private static String verifyFailingWith(IOException failure) throws IOException {
        return webhookFailingWith(failure).verify(URL, SECRET, "sub-1");
    }

    private static McpEventClientWebhook webhookFailingWith(IOException failure) throws IOException {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postPinnedCapped(anyString(), any(), anyString(), any(), anyLong(), anyInt())).thenThrow(failure);
        return new McpEventClientWebhook(egress, SecretCipher.disabled(), false);
    }

    private static McpEventSubscription subscription() {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub-1");
        s.setEventName("ev");
        s.setMode(McpEventSubscription.Mode.WEBHOOK);
        s.setUrl(URL);
        s.setSecret(SECRET);
        return s;
    }
}
