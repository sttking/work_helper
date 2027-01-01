package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.service.notification.NotificationMailStyleStore;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.mcp.webhook.WebhookSendResult;
import com.daquv.quvi.service.mcp.webhook.WebhookSender;
import com.daquv.quvi.service.mcp.webhook.WebhookTemplate;
import com.daquv.quvi.service.mcp.webhook.WebhookVariables;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.notification.InMemoryNotificationLedger;
import com.daquv.quvi.service.notification.MailNotificationChannel;
import com.daquv.quvi.service.notification.NotificationChannel;
import com.daquv.quvi.service.notification.NotificationConditionRunner;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.notification.NotificationMessage;
import com.daquv.quvi.service.notification.NotificationSender;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsStore;
import com.daquv.quvi.service.notification.WebhookChannel;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 운영자가 MCP Event 를 Notification 받는 곳으로 건 구독은 그 운영자가 구독한 사람이고, 조건이 맞으면 그 알림은
 * NotificationGate 를 지나서만 받는 곳에 닿는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>구독한 사람은 구독을 건 운영자다 — event 조건의 확인도, 받는 곳의 SQL 조건도 그 운영자의 신원과 그 사람이 구독할 때 실어 온
 *       Request Attribute 로 돈다.</li>
 *   <li>event 조건이 맞아도 받는 곳의 SQL 조건이 맞지 않으면 아무것도 보내지 않고 보류하며, 그 결과(보류와 사유)가 구독의 마지막
 *       전달로 남고 최근 알림에도 MCP Event 가 부른 것으로 남는다.</li>
 *   <li>받는 곳의 조건이 맞으면 그 받는 곳의 통로로 한 번 나가고, 근거 표는 구독한 사람에게 가린 그 행이다.</li>
 *   <li>받는 곳의 통로가 Webhook 이면 보내는 본문의 {@code {{event.name}}}·{@code {{subscription.id}}}·{@code {{fired_at}}} 은
 *       그 event 조건의 이름, 그 구독의 id, 조건을 확인한 시각이다. 그 발송의 Audit Log 행위자는 MCP Event 다 — 구독한 운영자는
 *       그 신원으로 조건이 돌 뿐 보내지 않았다.</li>
 *   <li>이미 선 구독을 같은 것으로 다시 걸면 새로 만들지 않고, Request Attribute 만 이번 요청의 값으로 바뀐다.</li>
 *   <li>받는 곳은 그 Universe 에 이름 붙은 것만 고를 수 있다 — 주소를 넘기면 구독이 서지 않는다.</li>
 *   <li>MCP Event 는 Webhook 발송이나 Notification 통로를 직접 부르지 않는다 — 밖으로 나가는 알림은 문 하나다.</li>
 * </ul>
 *
 * Rule: MEV-I11, MC-C8, AU-I5
 */
class McpEventRecipientSubscriptionTest {

    private static final Long UNIVERSE = 7L;
    private static final String OPERATOR = "operator-1";
    private static final String GATE_SQL = "SELECT 1 FROM calendar WHERE business_day = 1";

    private final Map<String, String> textStore = new HashMap<>();
    private final List<NotificationMessage> outbox = new ArrayList<>();
    private final List<WebhookVariables> posted = new ArrayList<>();
    private final List<String> postedBy = new ArrayList<>();
    private final List<String> checkedAs = new ArrayList<>();
    private final List<String> gateConditionRanAs = new ArrayList<>();
    private boolean gateConditionMet;

    private MemoryStore store;
    private NotificationSettingsStore settingsStore;
    private NotificationLedger ledger;
    private McpEventRecipientSubscriptions subscriptions;
    private McpEventDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        TextStoreService text = mock(TextStoreService.class);
        when(text.read(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString()))
                .thenAnswer(inv -> textStore.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> textStore.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(text).write(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString(), anyString());
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class),
                mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        settingsStore = new NotificationSettingsStore(text, lock, "", 50, 1440, 0);
        ledger = InMemoryNotificationLedger.create(text, lock);

        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OPERATOR)).thenReturn(UNIVERSE);
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf(OPERATOR)).thenReturn(Optional.of(new UsernamePasswordAuthenticationToken(OPERATOR,
                null, List.of(new SimpleGrantedAuthority("ROLE_UNIVERSE_ADMIN")))));

        NotificationConditionRunner runner = mock(NotificationConditionRunner.class);
        when(runner.check(anyString(), anyString(), any(), anyBoolean())).thenAnswer(inv -> {
            gateConditionRanAs.add(inv.getArgument(0) + "|"
                    + SecurityContextHolder.getContext().getAuthentication().getName() + "|"
                    + RequestAttributeContext.current().values("dept"));
            return new NotificationConditionRunner.Check(gateConditionMet, gateConditionMet ? 1 : 0, false, null);
        });
        NotificationChannel mail = new NotificationChannel() {
            @Override
            public String id() {
                return MailNotificationChannel.ID;
            }

            @Override
            public String notReady() {
                return null;
            }

            @Override
            public void send(NotificationMessage message) {
                outbox.add(message);
            }
        };
        WebhookSender webhookSender = mock(WebhookSender.class);
        when(webhookSender.send(anyString(), any(), any())).thenAnswer(inv -> {
            posted.add(inv.getArgument(1));
            postedBy.add(inv.getArgument(2));
            return new WebhookSendResult(true, 200, 1L, null, null);
        });
        NotificationGate gate = new NotificationGate(settings, settingsStore, ledger, runner,
                new NotificationSender(List.of(mail, new WebhookChannel(webhookSender))), mock(NotificationMailStyleStore.class));

        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, roles) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                checkedAs.add(userId + "|" + attributes.get("dept"));
                List<Object[]> rows = new ArrayList<>();
                rows.add(new Object[]{"A사", 17.5});
                return new McpEventJudge.Outcome(List.of("company", "drop_pct"), rows, false);
            }
        };
        store = new MemoryStore(condition());
        subscriptions = new McpEventRecipientSubscriptions(store, settings, gate);

        Universe universe = mock(Universe.class);
        when(universe.getUniverseId()).thenReturn(UNIVERSE);
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.findAll()).thenReturn(List.of(universe));
        SchedulerLockService locks = mock(SchedulerLockService.class);
        when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        dispatcher = new McpEventDispatcher(universes, locks, instance, store, evaluator, mock(McpEventStreams.class),
                List.of(new McpEventRecipientDelivery(gate, evaluator, store)), settings, roles, true, 300);

        recipientWithCondition("재무팀", "finance@example.com");
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        RequestAttributeContext.clear();
    }

    @Test
    void anUnmetRecipientConditionHoldsAndNothingIsSent() {
        gateConditionMet = false;
        String id = subscribeAsOperator("재무팀");

        dispatcher.runTick(Instant.parse("2026-10-29T01:00:00Z"));

        assertThat(checkedAs).containsExactly(OPERATOR + "|[ops]");
        assertThat(gateConditionRanAs).containsExactly(OPERATOR + "|" + OPERATOR + "|[ops]");
        assertThat(outbox).isEmpty();
        McpEventSubscription s = store.subscription(UNIVERSE, id).orElseThrow();
        assertThat(s.getLastDeliveryResult()).isEqualTo("HELD");
        assertThat(s.getLastDeliveryDetail()).startsWith("conditionNotMet");
        assertThat(ledger.recent(UNIVERSE)).singleElement().satisfies(e -> {
            assertThat(e.source()).isEqualTo("MCP Event sales.drop");
            assertThat(e.caller()).isEqualTo(OPERATOR);
            assertThat(e.recipient()).isEqualTo("재무팀");
            assertThat(e.outcome()).isEqualTo("HELD");
        });
    }

    @Test
    void aMetRecipientConditionSendsTheMaskedRowsThroughTheRecipientsChannel() {
        gateConditionMet = true;
        String id = subscribeAsOperator("재무팀");

        dispatcher.runTick(Instant.parse("2026-10-29T01:00:00Z"));

        assertThat(outbox).singleElement().satisfies(m -> {
            assertThat(m.recipients()).containsExactly("finance@example.com");
            assertThat(m.subject()).contains("sales.drop");
            assertThat(m.evidence().columns()).containsExactly("company", "drop_pct");
            assertThat(m.evidence().rows()).singleElement().satisfies(r -> assertThat(r).containsExactly("A사", 17.5));
        });
        assertThat(store.subscription(UNIVERSE, id).orElseThrow().getLastDeliveryResult()).isEqualTo("SENT");
        assertThat(ledger.recent(UNIVERSE)).singleElement().satisfies(e -> assertThat(e.caller()).isEqualTo(OPERATOR));
    }

    @Test
    void aWebhookRecipientsBodyNamesTheEventTheSubscriptionAndTheCheckTime() throws Exception {
        settingsStore.update(UNIVERSE, s -> {
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("id-hook");
            r.setName("운영 hook");
            r.setChannel(WebhookChannel.ID);
            r.setWebhookAlias("ops-hook");
            s.getRecipients().add(r);
        });
        String id = subscribeAsOperator("운영 hook");

        dispatcher.runTick(Instant.parse("2026-10-29T01:00:00Z"));

        assertThat(posted).hasSize(1);
        String body = WebhookTemplate.fill(
                "{\"event\": \"{{event.name}}\", \"sub\": {{subscription.id}}, \"at\": {{fired_at}}, \"rows\": {{rows.json}}}",
                posted.get(0));
        JsonNode json = JsonMappers.DEFAULT.readTree(body);
        assertThat(json.path("event").asText()).isEqualTo("sales.drop");
        assertThat(json.path("sub").asText()).isEqualTo(id);
        assertThat(json.path("at").asText()).isEqualTo("2026-10-29T10:00:00+09:00");
        assertThat(json.path("rows").get(0).path("company").asText()).isEqualTo("A사");
        assertThat(store.subscription(UNIVERSE, id).orElseThrow().getLastDeliveryResult()).isEqualTo("SENT");
        assertThat(postedBy).containsExactly("mcp-event");
    }

    @Test
    void subscribingALiveSubscriptionAgainRefreshesOnlyItsRequestAttributes() {
        String id = subscribeAsOperator("재무팀");
        McpEventSubscription first = store.subscription(UNIVERSE, id).orElseThrow();
        Instant created = first.getCreatedAt();
        first.setLastDeliveryResult("SENT");

        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", List.of("sales"))));
        String again;
        try {
            again = subscriptions.subscribe(OPERATOR, "c-1", JsonMappers.DEFAULT.createObjectNode().put("threshold", 15),
                    "재무팀");
        } finally {
            RequestAttributeContext.clear();
        }

        assertThat(again).isEqualTo(id);
        assertThat(store.subscriptions(UNIVERSE)).singleElement().satisfies(s -> {
            assertThat(s.getRequestAttributes()).containsEntry("dept", List.of("sales"));
            assertThat(s.getCreatedAt()).isEqualTo(created);
            assertThat(s.getLastDeliveryResult()).isEqualTo("SENT");
        });
    }

    @Test
    void onlyANamedRecipientOfTheUniverseCanBeSubscribed() {
        assertThatThrownBy(() -> subscriptions.subscribe(OPERATOR, "c-1", null, "finance@example.com"))
                .isInstanceOf(BusinessException.class);
        assertThat(store.subscriptions(UNIVERSE)).isEmpty();
    }

    @Test
    void mcpEventNeverReachesAChannelOrAWebhookSendDirectly() {
        // notification 패키지도 함께 import 한다 — 빠지면 MailNotificationChannel·WebhookChannel 이 상위 타입
        // 없는 stub 으로 읽혀(archunit.properties) areAssignableTo 가 구체 채널 의존을 조용히 통과시킨다.
        noClasses().that().resideInAPackage("com.daquv.quvi.service.mcpevent..")
                .should().dependOnClassesThat().resideInAPackage("com.daquv.quvi.service.mcp.webhook..")
                .orShould().dependOnClassesThat().areAssignableTo(NotificationChannel.class)
                .orShould().dependOnClassesThat().areAssignableTo(NotificationSender.class)
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.daquv.quvi.service.mcpevent", "com.daquv.quvi.service.notification"));
    }

    private String subscribeAsOperator(String recipient) {
        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", List.of("ops"))));
        try {
            return subscriptions.subscribe(OPERATOR, "c-1", JsonMappers.DEFAULT.createObjectNode().put("threshold", 15),
                    recipient);
        } finally {
            RequestAttributeContext.clear();
        }
    }

    private void recipientWithCondition(String name, String address) {
        settingsStore.update(UNIVERSE, s -> {
            NotificationSettings.Definition d = new NotificationSettings.Definition();
            d.setName("business-day");
            d.setSql(GATE_SQL);
            d.setUniverseSourceId(3L);
            NotificationSettings.Condition c = new NotificationSettings.Condition();
            c.setId("gc-1");
            c.setActive(d);
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("id-" + name);
            r.setName(name);
            r.setChannel(MailNotificationChannel.ID);
            r.setAddresses(new ArrayList<>(List.of(address)));
            r.setConditions(new ArrayList<>(List.of(c)));
            s.getRecipients().add(r);
        });
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setId("c-1");
        c.setName("sales.drop");
        c.setDescription("매출이 기준보다 떨어진 회사");
        c.setSql("SELECT company, drop_pct FROM t WHERE drop_pct > :threshold");
        c.setParameters(List.of(new McpEventCondition.Parameter("threshold", McpEventCondition.ParameterType.NUMBER, null, "20")));
        c.setEveryMinutes(5);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.ROWS);
        c.setEnabled(true);
        c.setUniverseSourceId(11L);
        return c;
    }

    /** event 조건 하나와 구독 칸들을 메모리에 둔 저장소. */
    private static final class MemoryStore extends McpEventStore {
        private final McpEventCondition condition;
        private final Map<String, McpEventSubscription> subs = new LinkedHashMap<>();

        MemoryStore(McpEventCondition condition) {
            super(null, null, null, null);
            this.condition = condition;
        }

        @Override
        public List<McpEventCondition> conditions(Long universeId) {
            return List.of(condition);
        }

        @Override
        public List<McpEventCondition> readableConditions(Long universeId) {
            return conditions(universeId);
        }

        @Override
        public Optional<McpEventSubscription> subscription(Long universeId, String id) {
            return Optional.ofNullable(subs.get(id));
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return new ArrayList<>(subs.values());
        }

        @Override
        public void put(McpEventSubscription subscription) {
            subs.put(subscription.getId(), subscription);
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            McpEventSubscription s = subs.get(id);
            if (s != null) change.accept(s);
            return Optional.ofNullable(s);
        }

        @Override
        public void delete(Long universeId, String id) {
            subs.remove(id);
        }
    }
}
