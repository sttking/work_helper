package com.daquv.quvi.service.anomaly;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-04 (#2826): 받는 곳으로 넘기다 난 뜻밖의 실패 하나가 같은 점검의 남은 탐지를 모두 버렸고(다음 점검은
 * 같은 탐지를 다시 넘기지 않는다), 저장한 운영자의 계정이 사라진 경우와 같은 INFO 한 줄로만 남아 구별되지 않았다.
 */
@Isolated
class AnomalyWatchNotifyFailureTest {

    private static final Long UNIVERSE = 990_042L;
    private static final String OPERATOR = "op1";

    private final UserRoleService userRoles = mock(UserRoleService.class);
    private final NotificationGate gate = mock(NotificationGate.class);
    private final List<String> delivered = new ArrayList<>();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(AnomalyWatchService.class);
    private AnomalyWatchService service;

    @BeforeEach
    void setUp() {
        when(gate.send(anyLong(), anyString(), anyString(), any())).thenAnswer(inv -> {
            NotificationContent content = inv.getArgument(3);
            delivered.add(content.evidence().reference());
            return new NotificationOutcome(NotificationOutcome.Status.SENT, null, null, inv.getArgument(2), 1, false,
                    null, Map.of());
        });
        McpEventEvaluator evaluator = new McpEventEvaluator(mock(DbSourceService.class),
                mock(MaskedHeadRunner.class), userRoles);
        service = new AnomalyWatchService(mock(WorkflowRepository.class), mock(DetectionRepository.class),
                mock(AnomalyRulesStore.class), mock(TextStoreService.class), gate, evaluator,
                Clock.system(AnomalyWatchService.KST), 100, 20, new PublicBaseUrl("http://localhost"));
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void 한_건의_뜻밖의_실패는_경고와_stack_trace_로_남고_나머지_탐지는_받는_곳으로_간다() {
        Authentication operator = new UsernamePasswordAuthenticationToken(OPERATOR, null, List.of());
        when(userRoles.authenticationOf(OPERATOR)).thenReturn(Optional.of(operator));

        // 일시가 비어 근거를 만들다 실패하는 탐지가 맨 앞에 있다.
        service.notifyRecipient(UNIVERSE, rules(), List.of(alert(1L, null), alert(2L, LocalDateTime.now()),
                alert(3L, LocalDateTime.now())));

        assertThat(delivered).containsExactly("AnomalyWatch 2", "AnomalyWatch 3");
        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).singleElement()
                .satisfies(e -> {
                    assertThat(e.getFormattedMessage()).contains("detectionId=1");
                    assertThat(e.getThrowableProxy()).isNotNull();
                });
    }

    @Test
    void 저장한_운영자의_계정이_사라졌으면_경고_없이_멈춘다() {
        when(userRoles.authenticationOf(OPERATOR)).thenReturn(Optional.empty());

        service.notifyRecipient(UNIVERSE, rules(), List.of(alert(1L, LocalDateTime.now()),
                alert(2L, LocalDateTime.now())));

        assertThat(delivered).isEmpty();
        assertThat(appender.list).noneMatch(e -> e.getLevel() == Level.WARN);
        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.INFO).hasSize(1);
    }

    private static AnomalyRules rules() {
        AnomalyRules rules = new AnomalyRules();
        rules.setRecipient("security-desk");
        rules.setSavedBy(OPERATOR);
        return rules;
    }

    private static Detection alert(Long id, LocalDateTime occurredAt) {
        return Detection.builder().detectionId(id).universeId(UNIVERSE).userId("user1")
                .ruleType(AnomalyRuleType.EXCESSIVE).severity(AnomalySeverity.MEDIUM).occurredAt(occurredAt)
                .reason("하루 4건").dedupKey("key-" + id).build();
    }
}
