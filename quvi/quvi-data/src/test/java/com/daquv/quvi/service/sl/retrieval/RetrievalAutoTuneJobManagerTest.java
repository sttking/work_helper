package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.DomainTuningSummary;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.TuningResult;

/**
 * Purpose: incident — 2026-06-22 auto-tune 가 백그라운드 스레드(dbExecutor)로 실행되며
 *          시작 admin 의 SecurityContext 를 잃어 userId 가 null 이 되고, 빈 manifest 로
 *          분석되어 expression/model 0-evaluable 로 끝나던 회귀.
 *          fix 는 제출 작업을 DelegatingSecurityContextRunnable 로 감싸 컨텍스트를 워커
 *          스레드로 전파한 것. 본 테스트는 그 전파 invariant 를 잠근다 — 제출 시점 스레드의
 *          Authentication 이, 컨텍스트가 전혀 없는 별도 워커 스레드의 tune() 실행 중에도
 *          보여야 한다.
 *          incident — 2026-10-29 (#2551) 제출 거절이나 Error 로 끝난 job 이 RUNNING 으로 영영 남아
 *          승인 화면이 끝없이 돌던 결함.
 */
@ExtendWith(MockitoExtension.class)
class RetrievalAutoTuneJobManagerTest {

    @Mock
    private RetrievalAutoTuner autoTuner;

    @Mock
    private GoldCaseLoader goldCaseLoader;

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("start(): 제출 admin 의 SecurityContext 가 dbExecutor 워커 스레드의 tune() 까지 전파된다")
    void propagatesSecurityContextToWorkerThread() throws Exception {
        // Given: executor 가 Runnable 을 즉시 실행하지 않고 캡처만 한다 (제출 스레드와 실행 스레드 분리 위해).
        List<Runnable> captured = new ArrayList<>();
        Executor capturingExecutor = captured::add;
        RetrievalAutoTuneJobManager manager =
                new RetrievalAutoTuneJobManager(autoTuner, goldCaseLoader, capturingExecutor);

        when(goldCaseLoader.resolveUniverseId(1L)).thenReturn(7L);

        // tune() 실행 시점에 보이는 Authentication 의 principal 을 기록.
        AtomicReference<Object> principalSeenDuringTune = new AtomicReference<>("<<unset>>");
        when(autoTuner.tune(eq(1L), any())).thenAnswer(inv -> {
            Authentication a = SecurityContextHolder.getContext().getAuthentication();
            principalSeenDuringTune.set(a == null ? null : a.getPrincipal());
            return new TuningResult(
                    DomainTuningSummary.empty(RetrievalDomain.EXPRESSION.value(), 5),
                    DomainTuningSummary.empty(RetrievalDomain.TABLE.value(), 5),
                    0, 0L);
        });

        // 제출 스레드에 인증 컨텍스트 설정 (요청 스레드 = admin 을 모사).
        Authentication auth = new UsernamePasswordAuthenticationToken("admin-42", null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        // When: 제출 (여기서 DelegatingSecurityContextRunnable 이 현재 컨텍스트를 캡처).
        manager.start(1L);
        assertThat(captured).hasSize(1);

        // 제출 스레드의 컨텍스트를 비워, 워커가 캡처본에만 의존하는지 확인.
        SecurityContextHolder.clearContext();

        // 캡처한 작업을 컨텍스트가 전혀 없는 별도 스레드에서 실행.
        Thread worker = new Thread(captured.get(0));
        worker.start();
        worker.join();

        // Then: 워커 스레드의 tune() 이 제출 시점 principal 을 그대로 봐야 한다.
        assertThat(principalSeenDuringTune.get()).isEqualTo("admin-42");
    }

    /** 실패한 작업이 화면에 내는 것은 일반 문구와 오류 ID 다 — 예외 원문(DB·provider 문구)은 로그 줄에만 남는다. */
    @Test
    @DisplayName("실패한 작업의 오류 문구는 예외 원문 대신 일반 문구와 오류 ID 다")
    void aFailedJobShowsTheFixedWordingAndAnErrorIdNotTheRawText() throws Exception {
        RetrievalAutoTuneJobManager manager =
                new RetrievalAutoTuneJobManager(autoTuner, goldCaseLoader, Runnable::run);
        when(goldCaseLoader.resolveUniverseId(1L)).thenReturn(7L);
        when(autoTuner.tune(eq(1L), any()))
                .thenThrow(new IllegalStateException("ORA-00942: table or view SECRET_TBL does not exist"));

        RetrievalAutoTuneJobManager.JobState state = manager.start(1L);

        assertThat(state.status).isEqualTo(RetrievalAutoTuneJobManager.Status.FAILED);
        assertThat(state.errorMessage).doesNotContain("ORA-00942").doesNotContain("SECRET_TBL")
                .containsPattern("[0-9a-f]{8}-[0-9a-f]{4}-");
    }

    /** RUNNING 은 보관 상한에서 밀려나지 않으니, 끝나지 못한 job 이 RUNNING 으로 남으면 승인 화면이 영영 돈다. */
    @Test
    @DisplayName("dbExecutor 가 제출을 거절하면 job 은 RUNNING 으로 남지 않고 FAILED 로 닫힌다")
    void aRejectedSubmissionLeavesAFailedJobNotARunningOne() {
        Executor rejecting = task -> {
            throw new TaskRejectedException("queue full");
        };
        RetrievalAutoTuneJobManager manager =
                new RetrievalAutoTuneJobManager(autoTuner, goldCaseLoader, rejecting);
        when(goldCaseLoader.resolveUniverseId(1L)).thenReturn(7L);

        assertThatThrownBy(() -> manager.start(1L)).isInstanceOf(TaskRejectedException.class);

        RetrievalAutoTuneJobManager.JobState latest = manager.latestForVersion(1L);
        assertThat(latest).isNotNull();
        assertThat(latest.status).isEqualTo(RetrievalAutoTuneJobManager.Status.FAILED);
        assertThat(latest.errorMessage).isNotBlank();
    }

    @Test
    @DisplayName("튜닝 중 Error(OOM 등)가 나도 job 은 FAILED 로 닫히고 Error 는 그대로 올라간다")
    void anErrorDuringTuningLeavesAFailedJobNotARunningOne() {
        List<Runnable> captured = new ArrayList<>();
        RetrievalAutoTuneJobManager manager =
                new RetrievalAutoTuneJobManager(autoTuner, goldCaseLoader, captured::add);
        when(goldCaseLoader.resolveUniverseId(1L)).thenReturn(7L);
        when(autoTuner.tune(eq(1L), any())).thenThrow(new OutOfMemoryError("Java heap space"));

        RetrievalAutoTuneJobManager.JobState state = manager.start(1L);

        assertThatThrownBy(() -> captured.get(0).run()).isInstanceOf(OutOfMemoryError.class);
        assertThat(state.status).isEqualTo(RetrievalAutoTuneJobManager.Status.FAILED);
        assertThat(state.completedAt).isPositive();
    }
}
