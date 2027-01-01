package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.notification.NotificationGate;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP client 가 받는 "unknown event"(NotFound, kind: event)는 event 조건 목록을 읽었고 그 이름이 정말 없을
 * 때뿐이다. 목록을 읽지 못하면(저장소 오류, 깨진 문서) client 의 요청은 다시 시도할 내부 오류로 답하고, 운영자의 받는 곳 구독은
 * "승인된 조건을 고르라" 로 거절되지 않는다.
 *
 * Rule: MEV-T4
 */
class McpEventClientUnreadableConditionsTest {

    private static final long UNIVERSE = 7L;
    private static final String EVENT = "sales.drop";

    private final TextStoreService text = mock(TextStoreService.class);
    private final McpEventStore store = new McpEventStore(text, mock(UniverseRepository.class), SecretCipher.disabled(),
            new SubscriptionRowsInMemory().repository);
    private final SettingService settings = mock(SettingService.class);

    McpEventClientUnreadableConditionsTest() {
        when(settings.universeIdOf("kim")).thenReturn(UNIVERSE);
    }

    @Test
    void aStoreErrorAnswersPollWithAnInternalErrorNotUnknownEvent() {
        conditionsReadFails();

        assertThatThrownBy(() -> subscriptions().poll("kim", EVENT, null, null, null, Map.of()))
                .isInstanceOfSatisfying(McpEventException.class,
                        e -> assertThat(e.getCode()).isEqualTo(McpEventException.INTERNAL_ERROR));
        verify(text, never()).write(eq(TextStoreEntityType.MCP_EVENT_SUB), anyString(), anyString(), anyString());
    }

    @Test
    void anUnparseableListAnswersUnsubscribeWithAnInternalErrorNotUnknownEvent() {
        when(text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS)).thenReturn("{not json");

        assertThatThrownBy(() -> subscriptions().unsubscribe("kim", EVENT, null, "https://client.example/hook"))
                .isInstanceOfSatisfying(McpEventException.class,
                        e -> assertThat(e.getCode()).isEqualTo(McpEventException.INTERNAL_ERROR));
    }

    @Test
    void aStoreErrorAnswersListWithAnInternalErrorNotAnEmptyList() {
        conditionsReadFails();

        assertThatThrownBy(() -> subscriptions().list("kim"))
                .isInstanceOfSatisfying(McpEventException.class,
                        e -> assertThat(e.getCode()).isEqualTo(McpEventException.INTERNAL_ERROR));
    }

    @Test
    void aReadableListWithoutTheNameIsStillUnknownEvent() {
        when(text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS)).thenReturn("[]");

        assertThatThrownBy(() -> subscriptions().poll("kim", EVENT, null, null, null, Map.of()))
                .isInstanceOfSatisfying(McpEventException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(McpEventException.NOT_FOUND);
                    assertThat(e.getData().path("kind").asText()).isEqualTo("event");
                });
    }

    @Test
    void aStoreErrorIsNotRefusedAsAnUnapprovedConditionForARecipientSubscription() {
        conditionsReadFails();
        McpEventRecipientSubscriptions recipients =
                new McpEventRecipientSubscriptions(store, settings, mock(NotificationGate.class));

        assertThatThrownBy(() -> recipients.subscribe("kim", "c-1", JsonNodeFactory.instance.objectNode(), "ops"))
                .isNotInstanceOf(BusinessException.class)
                .hasMessageContaining("store down");
    }

    private void conditionsReadFails() {
        when(text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS))
                .thenThrow(new IllegalStateException("store down"));
    }

    private McpEventSubscriptions subscriptions() {
        @SuppressWarnings("unchecked")
        ObjectProvider<McpEventClientWebhook> webhooks = mock(ObjectProvider.class);
        return new McpEventSubscriptions(store, settings, mock(McpEventStreams.class), webhooks, SecretCipher.disabled());
    }
}
