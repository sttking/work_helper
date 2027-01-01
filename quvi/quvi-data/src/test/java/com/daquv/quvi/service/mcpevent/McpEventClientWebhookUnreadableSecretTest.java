package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: incident — 2026-11, 저장된 webhook 비밀을 열지 못하거나(at-rest 키가 바뀜·없어짐) 연 값이 {@code whsec_} 꼴이 아니면
 * 예외가 확인 tick 으로 새어, 같은 알림을 매 tick 다시 보내고 시도 횟수·실패가 남지 않았다(#2644). 이제는 다시 보낼 수 있는 실패
 * {@code Result} 이고, 끝남 알림은 보내지 않고 넘어간다.
 */
class McpEventClientWebhookUnreadableSecretTest {

    // 키가 없는 cipher — marker 붙은 값은 열지 못하고, marker 없는 값은 그대로 돌려준다. 비밀 검사에서 막혀 egress 까지 가지 않는다.
    private final McpEventClientWebhook webhook = new McpEventClientWebhook(null, SecretCipher.disabled(), true);

    @ParameterizedTest
    @ValueSource(strings = {"QVS1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "ab", "not-a-whsec-secret!", "whsec_"})
    void aSecretThatCannotSignIsARetryableFailureNotAnException(String stored) {
        McpEventDelivery.Result result = webhook.deliver(subscription(stored), occurrence(), "cursor-1");

        assertThat(result.delivered()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.gone()).isFalse();
        assertThat(result.category()).isEqualTo("secret_unreadable");
        assertThat(result.detail()).isNull();
    }

    @Test
    void theTerminatedNoticeIsSkippedWhenTheSecretCannotSign() {
        assertThatCode(() -> webhook.terminated(subscription("QVS1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"), -32003, "ended"))
                .doesNotThrowAnyException();
    }

    private static McpEventSubscription subscription(String secret) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub-1");
        s.setEventName("ev");
        s.setMode(McpEventSubscription.Mode.WEBHOOK);
        s.setUrl("https://127.0.0.1/hook");
        s.setSecret(secret);
        return s;
    }

    private static McpEventSubscription.Occurrence occurrence() {
        return new McpEventSubscription.Occurrence(1, "ev-1", Instant.parse("2026-11-15T00:00:00Z"),
                JsonNodeFactory.instance.objectNode());
    }
}
