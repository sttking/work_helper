package com.daquv.quvi.service.pipeline;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.UncategorizedSQLException;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Pipeline run that fails on a server incident (the target database's failure during load, a
 * code defect) stores the incident's fixed wording and an error ID as its failure reason, and the raw text is only on
 * the ERROR log line carrying that ID; a refusal the run writes itself keeps its sentence.
 *
 * Rule: SS-I9
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class PipelineRunFailureReasonHidesRawTextTest {

    private static final long PIPELINE = 3L;
    private static final long RUN = 11L;
    private static final long TARGET = 5L;
    private static final long SOURCE = 6L;
    private static final String RAW = "ERROR: duplicate key value violates unique constraint \"sales_pkey\" at 10.0.0.12";
    private static final Pattern ERROR_ID = Pattern.compile("\\(오류 ID: ([^)]+)\\)$");

    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final PipelineRunRepository runs = mock(PipelineRunRepository.class);
    private final PipelineRunStreamRepository runStreams = mock(PipelineRunStreamRepository.class);
    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final PipelineDefinitionStore store = mock(PipelineDefinitionStore.class);
    private final DbSourceFetcher fetcher = mock(DbSourceFetcher.class);
    private final PipelineTargetConnection targets = mock(PipelineTargetConnection.class);
    private final DbSource target = mock(DbSource.class);
    private final PipelineRunner runner = new PipelineRunner(pipelines, runs, runStreams,
            mock(PipelineQuarantineRepository.class), mock(PipelineObjectRepository.class), dbSources, store,
            mock(PipelineCursorStore.class), mock(EgressHttpClient.class), fetcher, mock(TargetTableReader.class),
            targets, mock(ProxyService.class), JsonMappers.DEFAULT, new InstanceIdProvider("i1"), 1);
    private final PipelineRun run = PipelineRun.builder().pipelineRunId(RUN).pipelineId(PIPELINE)
            .trigger(PipelineRunTrigger.RUN_NOW).startedBy("user1").state(PipelineRunState.RUNNING)
            .runDate(LocalDate.of(2026, 12, 1)).startedAt(LocalDateTime.now()).build();

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        runner.wire(null, null, null, null, null);
        when(runs.findById(RUN)).thenReturn(Optional.of(run));
        when(runs.stateOf(RUN)).thenReturn(Optional.of(PipelineRunState.RUNNING));
        when(runStreams.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(pipelines.findById(PIPELINE)).thenReturn(Optional.of(Pipeline.builder().pipelineId(PIPELINE)
                .name("sales").sourceKind(PipelineSourceKind.DB).targetDbSourceId(TARGET).targetSchema("demo")
                .savedBy("user1").build()));
        Column code = Column.of("code", NeutralType.TEXT, 10, null, null, null, null);
        when(store.read(PIPELINE)).thenReturn(new PipelineDefinition(null, new DbSourceRead(SOURCE, "SELECT 1"),
                List.of(PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, List.of(code), List.of(),
                        null))));
        when(store.readShape(any(), any())).thenReturn(PipelineDefinitionStore.ShapeChanges.none());
        when(fetcher.fetch(any(), any(), any(), any(), anyLong(), any())).thenReturn(0);
        when(dbSources.findById(SOURCE)).thenReturn(Optional.of(mock(DbSource.class)));
        when(dbSources.findById(TARGET)).thenReturn(Optional.of(target));
        when(target.getId()).thenReturn(TARGET);
        when(target.isActive()).thenReturn(true);
        when(target.sameTarget(target)).thenReturn(true);
        when(target.getWritesEnabled()).thenReturn(true);
        when(target.transport()).thenReturn(DbTransport.JDBC);
        when(target.getDbType()).thenReturn(DbType.POSTGRESQL);

        logger = (Logger) LoggerFactory.getLogger(PipelineRunner.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        runner.stop();
    }

    @Test
    void theTargetDatabasesFailureDuringLoadShowsTheIdOfTheLineHoldingTheRawText() {
        when(targets.inTarget(any(), any(), any()))
                .thenThrow(new UncategorizedSQLException("load", "INSERT INTO demo.sales", new SQLException(RAW)));

        runner.execute(PIPELINE, RUN);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains(PipelineRunner.SERVER_ERROR).doesNotContain(RAW);
        assertTheErrorLineHoldsTheRawText(run.getFailureReason(), RAW);
    }

    @Test
    void aCodeDefectShowsTheFixedWordingNotTheClassName() {
        when(store.read(PIPELINE)).thenThrow(new NullPointerException());

        runner.execute(PIPELINE, RUN);

        assertThat(run.getFailureReason()).startsWith(PipelineRunner.SERVER_ERROR)
                .doesNotContain("NullPointerException");
        assertTheErrorLineHoldsTheRawText(run.getFailureReason(), null);
    }

    @Test
    void aRefusalTheRunWritesKeepsItsSentence() {
        when(target.getWritesEnabled()).thenReturn(false);

        runner.execute(PIPELINE, RUN);

        assertThat(run.getFailureReason()).startsWith("대상 DB Source 가 쓰기를 허용하지 않습니다")
                .doesNotContain("오류 ID");
        assertThat(appender.list).noneMatch(line -> line.getLevel() == Level.ERROR);
    }

    private void assertTheErrorLineHoldsTheRawText(String reason, String raw) {
        Matcher id = ERROR_ID.matcher(reason);
        assertThat(id.find()).as("사유는 찾을 log 줄을 가리켜야 한다: %s", reason).isTrue();
        assertThat(appender.list)
                .as("원문을 남긴 ERROR 줄이 사유와 같은 ID 를 싣는다")
                .anySatisfy(line -> {
                    assertThat(line.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(line.getFormattedMessage()).contains(id.group(1));
                    assertThat(line.getThrowableProxy()).isNotNull();
                    if (raw != null) {
                        assertThat(line.getThrowableProxy().getCause().getMessage()).isEqualTo(RAW);
                    }
                });
    }
}
