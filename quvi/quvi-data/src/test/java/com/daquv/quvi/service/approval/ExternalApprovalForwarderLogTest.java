package com.daquv.quvi.service.approval;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 바깥으로 보내다 난 오류의 문구에는 주소와 비밀이 실릴 수 있다(예외 메시지에 요청 주소가 든다). 보내지 못한 일은 log 와
 * Audit Log 어디에도 그 문구를 싣지 않고 분류 이름과 시도 횟수만 남긴다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡는다.
 */
@Isolated
class ExternalApprovalForwarderLogTest {

    @Test
    void aSendFailureReachesNeitherTheLogNorTheAuditLogWithItsMessage() {
        ApprovalRequest request = ApprovalRequest.builder().approvalRequestId(41L).universeId(7L)
                .action(ApprovalAction.MASKING_RELEASE).source(ApprovalSource.EXTERNAL).requesterUserId("user1")
                .workflowId("wf-9").itemIndex(0).requestedDays(3).state(ApprovalState.PENDING)
                .createdAt(LocalDateTime.of(2026, 3, 2, 9, 0)).build();
        ApprovalRequestService requests = mock(ApprovalRequestService.class);
        when(requests.forwardSource(41L)).thenReturn(Optional.of(new ApprovalRequestService.ForwardSource(request, "why", "User One")));
        ExternalApprovalGateway leaking = new ExternalApprovalGateway() {
            @Override public boolean available() { return true; }
            @Override public Optional<String> forward(ApprovalRequest r, String reason, String requesterNm) {
                throw new IllegalStateException("could not reach https://10.0.0.7/approve?key=leaky-token with whsec_leakysecret");
            }
            @Override public ExternalDecision poll(ApprovalRequest r) { return ExternalDecision.none(); }
        };
        List<String> recorded = new ArrayList<>();
        AuditLogService auditLogs = mock(AuditLogService.class);
        doAnswer(i -> recorded.add(String.join("|", String.valueOf((Object) i.getArgument(0)), i.getArgument(1),
                String.valueOf((Object) i.getArgument(2)), String.valueOf((Object) i.getArgument(4)),
                String.valueOf((Object) i.getArgument(5)))))
                .when(auditLogs).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        ExternalApprovalForwarder forwarder = new ExternalApprovalForwarder(requests, leaking,
                new ApprovalAuditTrail(auditLogs), Clock.fixed(Instant.parse("2026-03-02T09:00:00Z"), ZoneOffset.UTC),
                Duration.ofMinutes(1));
        Logger logger = (Logger) LoggerFactory.getLogger(ExternalApprovalForwarder.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            forwarder.forward(41L);
        } finally {
            logger.detachAppender(appender);
        }

        String logged = appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
        assertThat(logged).contains("requestId=41").contains("reason=error");
        assertThat(logged).doesNotContain("leaky").doesNotContain("10.0.0.7").doesNotContain("whsec_");
        assertThat(appender.list).allSatisfy(e -> assertThat(e.getThrowableProxy()).isNull());
        assertThat(recorded).singleElement().asString().contains("approval.forward").contains("error")
                .doesNotContain("leaky").doesNotContain("10.0.0.7");
    }
}
