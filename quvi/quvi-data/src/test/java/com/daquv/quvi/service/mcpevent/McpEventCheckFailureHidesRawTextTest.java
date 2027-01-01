package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.user.UserRoleService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.sql.SQLNonTransientConnectionException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP Event 화면에 남는 조건 확인 실패 사유와 받는 곳 발송 결과는 서버 사건의 예외 원문을 싣지 않고, 고정 문구와
 * 원문을 남긴 ERROR log 줄을 찾는 오류 ID 를 싣는다. 운영자가 고칠 거절 — 제품이 쓴 문장, 운영자가 쓴 조건 SQL 을 DB 가 거부한
 * 사유 — 은 그대로 남는다. 저장 전에 조건을 시험으로 돌린 응답도 같은 갈래다 — 서버 사건은 5xx, 거절은 4xx 다.
 *
 * Rule: SS-I9
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class McpEventCheckFailureHidesRawTextTest {

    private static final String RAW = "Connection to 10.0.3.7:5432 refused (pool HikariPool-7, /var/lib/quvi/duckdb/spill)";
    private static final String REQUEST_ID = "req-condition-test-1";
    private static final Pattern ERROR_ID = Pattern.compile("\\(error ID: ([0-9a-f-]{36})\\)$");
    private static final Instant NOW = Instant.parse("2026-11-21T00:00:00Z");

    private ListAppender<ILoggingEvent> dispatcherLog;
    private ListAppender<ILoggingEvent> deliveryLog;
    private ListAppender<ILoggingEvent> responseLog;

    @BeforeEach
    void setUp() {
        dispatcherLog = attach(McpEventDispatcher.class);
        deliveryLog = attach(McpEventRecipientDelivery.class);
        responseLog = attach(GlobalExceptionHandler.class);
        MDC.put("requestId", REQUEST_ID);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpEventDispatcher.class)).detachAppender(dispatcherLog);
        ((Logger) LoggerFactory.getLogger(McpEventRecipientDelivery.class)).detachAppender(deliveryLog);
        ((Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class)).detachAppender(responseLog);
        MDC.remove("requestId");
    }

    @Test
    void aServerIncidentDuringTheCheckKeepsNoRawTextAndNamesItsLogLine() {
        String reason = checkFailingWith(new IllegalStateException("could not open the source",
                new SQLNonTransientConnectionException(RAW)));

        assertPointsAtTheLogLineHoldingTheRawText(reason, dispatcherLog);
    }

    @Test
    void theDatabasesRefusalOfTheConditionStatementKeepsItsSentence() {
        String refusal = "Query Execution Failed: ERROR: column \"amt\" does not exist";

        assertThat(checkFailingWith(new StatementRefusedException(refusal, null))).isEqualTo(refusal);
    }

    @Test
    void theProductsOwnSentenceAboutAMissingDbSourceKeepsItsSentence() {
        String sentence = "no DB Source is available to the subscriber";

        assertThat(checkFailingWith(new McpEventEvaluator.Unrunnable(sentence))).isEqualTo(sentence);
    }

    @Test
    void aQueryGuardBlockOfTheConditionStatementKeepsItsReason() {
        assertThat(checkFailingWith(queryGuardBlock())).isEqualTo(queryGuardBlock().getMessage());
    }

    @Test
    void aFederationFailureThatIsNotAQueryGuardBlockKeepsNoRawText() {
        String reason = checkFailingWith(new FederationException(FederationException.Kind.EXTRACTION_FAILED, RAW));

        assertPointsAtTheLogLineHoldingTheRawText(reason, dispatcherLog);
    }

    @Test
    void aServerIncidentWhileHandingToTheRecipientKeepsNoRawTextAndNamesItsLogLine() {
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public <T> T asPerson(String userId, Map<String, List<String>> attributes, Supplier<T> work) {
                throw new IllegalStateException(RAW);
            }
        };
        McpEventStore store = new MemoryStore(subscription());
        McpEventRecipientDelivery delivery = new McpEventRecipientDelivery(mock(NotificationGate.class), evaluator, store);
        McpEventSubscription s = subscription();
        s.setMode(McpEventSubscription.Mode.RECIPIENT);
        s.setRecipient("finance");

        McpEventDelivery.Result result = delivery.deliver(s,
                new McpEventSubscription.Occurrence(1, "evt_1", NOW, null), "cursor");

        assertThat(result.delivered()).isFalse();
        assertPointsAtTheLogLineHoldingTheRawText(result.detail(), deliveryLog);
    }

    @Test
    void aServerIncidentDuringATestRunAnswersAsAServerErrorNamingItsLogLine() {
        ResponseEntity<ErrorResponse<Void>> answer = testRunFailingWith(new IllegalStateException(RAW));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(answer.getBody().getMessage()).startsWith(ExceptionMessage.INTERNAL_ERROR.getMessage())
                .contains(REQUEST_ID).doesNotContain("10.0.3.7");
        assertThat(responseLog.list).anySatisfy(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getFormattedMessage()).contains(REQUEST_ID);
            assertThat(rawTextOf(line)).contains(RAW);
        });
    }

    @Test
    void aRefusalDuringATestRunKeepsItsSentenceAsARequestRefusal() {
        String missingSource = "no DB Source is available to the subscriber";
        String dbRefusal = "Query Execution Failed: ERROR: column \"amt\" does not exist";

        for (RuntimeException refusal : List.of(new McpEventEvaluator.Unrunnable(missingSource),
                new StatementRefusedException(dbRefusal, null),
                new IllegalStateException("wrapped", new StatementRefusedException(dbRefusal, null)))) {
            ResponseEntity<ErrorResponse<Void>> answer = testRunFailingWith(refusal);

            assertThat(answer.getStatusCode().is4xxClientError()).isTrue();
            assertThat(answer.getBody().getMessage())
                    .isEqualTo(refusal instanceof McpEventEvaluator.Unrunnable ? missingSource : dbRefusal);
        }
    }

    @Test
    void aQueryGuardBlockDuringATestRunKeepsItsReasonAsARequestRefusal() {
        ResponseEntity<ErrorResponse<Void>> answer = testRunFailingWith(queryGuardBlock());

        assertThat(answer.getStatusCode().is4xxClientError()).isTrue();
        assertThat(answer.getBody().getMessage()).isEqualTo(queryGuardBlock().getMessage())
                .contains("no predicate on the partition column");
    }

    private static FederationException queryGuardBlock() {
        return new FederationException(QueryGuardGateDecision.blocked("no predicate on the partition column", 11L));
    }

    // 화면이 받는 본문까지 본다 — 오류 ID 와 원문을 남기는 log 줄은 공용 처리기가 만든다.
    private static ResponseEntity<ErrorResponse<Void>> testRunFailingWith(RuntimeException failure) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(7L);
        McpEventConditionService service = new McpEventConditionService(null, settings, null, null,
                evaluatorFailingWith(failure), null, null, null, List.of(), true, false);
        McpEventConditionRequest request = new McpEventConditionRequest("sales.drop", "Sales dropped", "SELECT n FROM t",
                List.of(), 10, null, "BECOMES_MET", null, "COUNT", false, 11L, null, null);

        return new GlobalExceptionHandler().handleBusinessException(
                catchThrowableOfType(() -> service.test(request, "user1"), BusinessException.class));
    }

    private static McpEventEvaluator evaluatorFailingWith(RuntimeException failure) {
        return new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                throw failure;
            }
        };
    }

    private String checkFailingWith(RuntimeException failure) {
        McpEventEvaluator evaluator = evaluatorFailingWith(failure);
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("user1")).thenReturn(Optional.of(
                new UsernamePasswordAuthenticationToken("user1", null, List.of(new SimpleGrantedAuthority("ROLE_SIGNED_IN")))));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(7L);
        McpEventSubscription s = subscription();
        McpEventDispatcher dispatcher = new McpEventDispatcher(null, null, null, new MemoryStore(s), evaluator,
                mock(McpEventStreams.class), List.of(), settings, roles, true, 300);

        assertThat(dispatcher.check(condition(), s, NOW)).isEmpty();
        return s.getLastCheckError();
    }

    private static void assertPointsAtTheLogLineHoldingTheRawText(String shown, ListAppender<ILoggingEvent> log) {
        assertThat(shown).startsWith(McpEventDispatcher.UNEXPECTED_FAILURE).doesNotContain("10.0.3.7");
        Matcher id = ERROR_ID.matcher(shown);
        assertThat(id.find()).as("'the server log has the details' 는 찾을 log 줄을 가리켜야 한다: %s", shown).isTrue();
        assertThat(log.list)
                .as("원문을 남긴 ERROR 줄이 화면의 사유와 같은 ID 를 싣는다")
                .anySatisfy(line -> {
                    assertThat(line.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(line.getFormattedMessage()).contains(id.group(1));
                    assertThat(rawTextOf(line)).contains(RAW);
                });
    }

    private static String rawTextOf(ILoggingEvent line) {
        StringBuilder out = new StringBuilder();
        for (var t = line.getThrowableProxy(); t != null; t = t.getCause()) {
            out.append(t.getMessage()).append('\n');
        }
        return out.toString();
    }

    private ListAppender<ILoggingEvent> attach(Class<?> type) {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(type)).addAppender(appender);
        return appender;
    }

    private static McpEventSubscription subscription() {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_1");
        s.setUniverseId(7L);
        s.setUserId("user1");
        s.setEventName("sales.drop");
        return s;
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setName("sales.drop");
        c.setSql("SELECT n FROM t");
        c.setEveryMinutes(1);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.COUNT);
        c.setEnabled(true);
        c.setUniverseSourceId(11L);
        return c;
    }

    private static final class MemoryStore extends McpEventStore {
        private final Map<String, McpEventSubscription> subs = new HashMap<>();

        MemoryStore(McpEventSubscription s) {
            super(null, null, null, null);
            subs.put(s.getId(), s);
        }

        @Override
        public List<McpEventCondition> conditions(Long universeId) {
            return List.of();
        }

        @Override
        public Optional<McpEventSubscription> subscription(Long universeId, String id) {
            return Optional.ofNullable(subs.get(id));
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            McpEventSubscription s = subs.get(id);
            if (s != null) change.accept(s);
            return Optional.ofNullable(s);
        }
    }
}
