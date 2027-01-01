package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.SettingService;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 같은 사유로 거듭 돌지 못한 확인(Universe 를 떠난 구독자 등)은 INFO 를 한 줄만 남기고, 사유가 바뀌면 그때
 * 다시 한 줄을 남긴다. 만료가 없는 recipient 구독이 주기마다 log 를 쌓아 실제 실패를 묻지 않게 한다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙여 둔 ListAppender 가 떨어진다.
@Isolated
class McpEventDispatcherCheckFailureLogTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(McpEventDispatcher.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void theSameSkipReasonIsLoggedOnceAndANewReasonIsLoggedAgain() {
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                throw new StatementRefusedException("Query Execution Failed: relation t does not exist", null);
            }
        };
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("user1")).thenReturn(Optional.of(
                new UsernamePasswordAuthenticationToken("user1", null, List.of(new SimpleGrantedAuthority("ROLE_SIGNED_IN")))));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(8L);
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_1");
        s.setUniverseId(7L);
        s.setUserId("user1");
        McpEventDispatcher dispatcher = new McpEventDispatcher(null, null, null, new MemoryStore(s), evaluator,
                mock(McpEventStreams.class), List.of(), settings, roles, true, 300);
        Instant t = Instant.parse("2026-11-21T00:00:00Z");

        for (int i = 0; i < 5; i++) {
            dispatcher.check(condition(), s, t.plusSeconds(60L * i));
        }
        assertThat(infos()).singleElement()
                .satisfies(e -> assertThat(e.getFormattedMessage()).contains(McpEventDispatcher.LEFT_UNIVERSE));

        when(settings.universeIdOf("user1")).thenReturn(7L);
        dispatcher.check(condition(), s, t.plusSeconds(600));
        dispatcher.check(condition(), s, t.plusSeconds(660));

        assertThat(infos()).hasSize(2);
        assertThat(infos().get(1).getFormattedMessage()).contains("relation t does not exist");
    }

    private List<ILoggingEvent> infos() {
        return appender.list.stream().filter(e -> e.getLevel() == Level.INFO).toList();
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
