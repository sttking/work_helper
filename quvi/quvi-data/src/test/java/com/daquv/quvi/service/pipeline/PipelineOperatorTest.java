package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.DesignatedOperators;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant — a run no person pressed goes out under the definition's Operator, and an Operator who can no longer sign
 * in or no longer holds System Admin makes the run fail before it fetches anything, never going out under another
 * identity; a pressed run goes out as the person who pressed.
 *
 * Rule: DP-I22, SX-I9
 */
class PipelineOperatorTest {

    private final AtomicBoolean fetched = new AtomicBoolean();
    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final PipelineRunRepository runs = mock(PipelineRunRepository.class);
    private final UserRoleService roles = mock(UserRoleService.class);
    private DesignatedOperator designatedOperator = DesignatedOperators.valid();

    private PipelineRunner runner() {
        DbSourceFetcher fetcher = mock(DbSourceFetcher.class);
        when(fetcher.fetch(any(), any(), any(), any(), anyLong(), any())).thenAnswer(inv -> {
            fetched.set(true);
            return 0;
        });
        PipelineDefinitionStore store = mock(PipelineDefinitionStore.class);
        when(store.read(any())).thenReturn(new PipelineDefinition(null, null, null));
        PipelineRunner runner = new PipelineRunner(pipelines, runs, mock(PipelineRunStreamRepository.class),
                mock(PipelineQuarantineRepository.class), mock(PipelineObjectRepository.class),
                mock(DbSourceRepository.class), store, mock(PipelineCursorStore.class), mock(EgressHttpClient.class),
                fetcher, mock(TargetTableReader.class), mock(PipelineTargetConnection.class), mock(ProxyService.class), new ObjectMapper(),
                mock(InstanceIdProvider.class), 1);
        runner.wire(mock(NamedLock.class), roles, designatedOperator, mock(AuditLogService.class),
                mock(PipelineNotifier.class));
        return runner;
    }

    private PipelineRun runOf(PipelineRunTrigger trigger, String startedBy) {
        Pipeline p = Pipeline.builder().pipelineId(10L).name("daily").sourceKind(PipelineSourceKind.DB)
                .targetDbSourceId(1L).savedBy("user1").operatorUserId("operator1")
                .build();
        PipelineRun run = PipelineRun.builder().pipelineRunId(7L).pipelineId(10L).trigger(trigger).startedBy(startedBy)
                .state(PipelineRunState.RUNNING).runDate(LocalDate.of(2026, 12, 1)).startedAt(LocalDateTime.now())
                .build();
        when(pipelines.findById(10L)).thenReturn(Optional.of(p));
        when(runs.findById(7L)).thenReturn(Optional.of(run));
        when(runs.stateOf(7L)).thenReturn(Optional.of(PipelineRunState.RUNNING));
        return run;
    }

    @Test
    void aScheduledRunWhoseOperatorLostSystemAdminFailsBeforeFetching() {
        PipelineRun run = runOf(PipelineRunTrigger.SCHEDULE, null);
        when(roles.rolesOfUserId("operator1")).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));

        runner().execute(10L, 7L);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("Operator 'operator1'").contains("System Admin");
        assertThat(run.getErrorId()).isNotBlank();
        assertThat(fetched).isFalse();
    }

    @Test
    void aScheduledRunWhoseOperatorCanNoLongerSignInFailsBeforeFetching() {
        PipelineRun run = runOf(PipelineRunTrigger.SCHEDULE, null);
        // 회수·만료된 계정은 행도 역할 행도 남는다 — 역할만 물으면 지나간다.
        when(roles.rolesOfUserId("operator1")).thenReturn(Set.of(QuviRole.SYSTEM_ADMIN));
        designatedOperator = DesignatedOperators.gone("Operator 'operator1' 가 더 이상 유효하지 않아 실행하지 않았습니다");

        runner().execute(10L, 7L);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("Operator 'operator1'").contains("유효하지 않아");
        assertThat(fetched).isFalse();
    }

    @Test
    void aScheduledRunWhoseOperatorHoldsSystemAdminGoesOn() {
        PipelineRun run = runOf(PipelineRunTrigger.DEPENDENCY, null);
        when(roles.rolesOfUserId("operator1")).thenReturn(Set.of(QuviRole.SYSTEM_ADMIN));

        runner().execute(10L, 7L);

        // 대상 DB Source 가 없어 실패하지만 Operator 때문은 아니다.
        assertThat(run.getFailureReason()).doesNotContain("Operator");
    }

    @Test
    void aPressedRunGoesOutAsThePersonWhoPressed() {
        PipelineRun run = runOf(PipelineRunTrigger.RUN_NOW, "user2");
        when(roles.rolesOfUserId(any())).thenReturn(Set.of());

        runner().execute(10L, 7L);

        assertThat(run.getFailureReason()).doesNotContain("Operator");
        assertThat(PipelineRunner.actorOf(pipelines.findById(10L).orElseThrow(), run)).isEqualTo("user2");
        assertThat(PipelineRunner.actorOf(pipelines.findById(10L).orElseThrow(),
                PipelineRun.builder().trigger(PipelineRunTrigger.SCHEDULE).build())).isEqualTo("pipeline:daily");
    }
}
