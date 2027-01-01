package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.WebhookTarget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 폼의 시험 발송은 저장된 비밀 값을 그 Webhook 의 쓰는(승인된) 정의와 같은 URL 로만 싣는다. 승인 대기
 * 정의의 URL 은 아직 아무도 승인하지 않았으므로, 그 URL 로는 폼에 친 값만 나가고 저장된 값은 나가지 않는다.
 *
 * Rule: MC-C9
 */
class WebhookDraftTestSecretTest {

    private static final long ID = 7L;
    private static final String ACTIVE_URL = "https://hooks.example.com/fire";
    private static final String PENDING_URL = "https://attacker.example.net/collect";
    private static final String STORED = "Bearer sk-live-stored";
    private static final String TYPED = "Bearer typed-in-form";

    private final McpServerVersionService versions = mock(McpServerVersionService.class);
    private final WebhookSecretStore secretStore = mock(WebhookSecretStore.class);
    private final EgressHttpClient egress = mock(EgressHttpClient.class);
    private final List<Map<String, String>> sentHeaders = new CopyOnWriteArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws IOException {
        when(versions.webhook(ID)).thenReturn(
                new WebhookTarget(ID, "wh_sales", true, definition(ACTIVE_URL), definition(PENDING_URL)));
        when(secretStore.open(ID)).thenReturn(Map.of("authorization", STORED));
        HttpResponse<String> ok = mock(HttpResponse.class);
        when(ok.statusCode()).thenReturn(200);
        when(ok.body()).thenReturn("ok");
        when(egress.postRawCapped(any(), anyString(), anyString(), anyMap(), anyLong(), anyInt())).thenAnswer(inv -> {
            sentHeaders.add(Map.copyOf(inv.<Map<String, String>>getArgument(3)));
            return ok;
        });
    }

    @Test
    void theActiveUrlCarriesTheStoredSecret() {
        WebhookSendResult result = sender().testDraft(definition(ACTIVE_URL), Map.of(), ID);

        assertThat(result.ok()).isTrue();
        assertThat(sentHeaders).singleElement().satisfies(h -> assertThat(h).containsEntry("Authorization", STORED));
    }

    @Test
    void thePendingUrlDoesNotCarryTheStoredSecret() {
        WebhookSendResult result = sender().testDraft(definition(PENDING_URL), Map.of(), ID);

        assertThat(result.ok()).isFalse();
        assertThat(result.status()).isNull();
        assertThat(result.error()).contains("Authorization");
        assertThat(sentHeaders).isEmpty();
    }

    @Test
    void thePendingUrlCarriesOnlyWhatWasTypedInTheForm() {
        WebhookSendResult result = sender().testDraft(definition(PENDING_URL), Map.of("Authorization", TYPED), ID);

        assertThat(result.ok()).isTrue();
        assertThat(sentHeaders).singleElement().satisfies(h -> assertThat(h)
                .containsEntry("Authorization", TYPED).doesNotContainValue(STORED));
    }

    private static WebhookDefinition definition(String url) {
        return new WebhookDefinition("routine-daily-sales", "매출 이상 시 Routine 실행", url,
                List.of(new WebhookDefinition.Header("Authorization", null, true)),
                "{\"text\": \"[{{event.name}}] {{rows.count}} rows\"}");
    }

    private WebhookSender sender() {
        return new WebhookSender(versions, secretStore, egress, mock(AuditLogService.class), 5000);
    }
}
