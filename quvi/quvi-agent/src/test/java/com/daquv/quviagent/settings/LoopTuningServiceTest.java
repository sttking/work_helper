package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.store.LongTexts;

/**
 * Purpose: invariant — 배포의 루프 조정값은 화면에서 저장한 칸은 그 값이, 비운 칸은 제품 기본값이 서고, 기본값은 quvi 와 맞춘 값이다
 * (회차 상한 24·같은 호출 반복 상한 3·창 초과 복구 5·압축 임계 0.8·헛도는 경고 끔·상한에서 마지막 답 켬). 0 이하의 회차 상한·반복 상한과
 * 2 미만의 경고 횟수는 비운 칸으로 본다(quvi 의 {@code effective*} 규칙). 범위 밖 값은 까닭과 함께 거절한다. 매 턴이 저장소를 읽지 않도록
 * 잠깐 들고 있되 저장한 instance 는 바로 새 값을 쓰고, 저장된 값을 못 읽어도 턴은 서지 않는다.
 *
 * Rule: AGH-I36, SBS-C2
 */
@SpringBootTest
class LoopTuningServiceTest {

    @Autowired
    private LongTexts texts;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private LoopTuningService service;

    @BeforeEach
    void setUp() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                texts.delete(LoopTuningService.TEXT_TYPE, LoopTuningService.TEXT_ID));
        service = new LoopTuningService(texts, transactionManager);
    }

    private static LoopTuningService.Request request(Integer iterations, Integer repeated, Integer overflow,
                                                     Double ratio, Integer noProgress, Integer sameTool,
                                                     Boolean finalOnLimit) {
        return new LoopTuningService.Request(iterations, repeated, overflow, ratio, noProgress, sameTool,
                finalOnLimit, null, null, null);
    }

    private static LoopTuningService.Request toolLimits(Integer toolCalls, Integer subagents, Integer seconds) {
        return new LoopTuningService.Request(null, null, null, null, null, null, null, toolCalls, subagents, seconds);
    }

    @Test
    @DisplayName("제품 기본값은 quvi 와 맞춘 값이다")
    void productDefaultsMatchQuvi() {
        LoopTuning d = service.current();

        assertThat(d.maxIterations()).isEqualTo(0);
        assertThat(d.maxRepeatedFailures()).isEqualTo(3);
        assertThat(d.maxOverflowRecoveries()).isEqualTo(5);
        assertThat(d.compactRatio()).isEqualTo(0.8);
        assertThat(d.guard()).isEqualTo(new LoopGuard(0, 0, true));
        assertThat(service.view().stored()).isFalse();
    }

    @Test
    @DisplayName("저장한 칸은 그 값이, 비운 칸은 제품 기본값이 서고, 지우면 모두 기본값으로 돌아온다")
    void savedCellsWinAndEmptyCellsFallBack() {
        service.save("admin", request(40, null, 2, 0.5, 3, null, false));

        LoopTuning saved = service.current();
        assertThat(saved.maxIterations()).isEqualTo(40);
        assertThat(saved.maxRepeatedFailures()).isEqualTo(3);
        assertThat(saved.maxOverflowRecoveries()).isEqualTo(2);
        assertThat(saved.compactRatio()).isEqualTo(0.5);
        assertThat(saved.guard()).isEqualTo(new LoopGuard(3, 0, false));
        LoopTuningService.View view = service.view();
        assertThat(view.stored()).isTrue();
        assertThat(view.updatedBy()).isEqualTo("admin");
        assertThat(view.values().maxRepeatedFailures()).isNull();

        service.clear();
        assertThat(service.current()).isEqualTo(LoopTuning.DEFAULT);
        assertThat(service.view().stored()).isFalse();
    }

    @Test
    @DisplayName("반복 상한 0 이하와 2 미만의 경고 횟수는 비운 칸이고, 회차 상한 0 은 상한 없음이며, 복구 0 과 압축 0 은 끈 값이다")
    void invalidCellsAreEmptyAndZeroIsOffWhereZeroMeansOff() {
        service.save("admin", request(0, -2, 0, 0.0, 1, 0, null));

        LoopTuning t = service.current();
        assertThat(t.maxIterations()).isEqualTo(LoopTuning.DEFAULT.maxIterations());
        assertThat(t.maxRepeatedFailures()).isEqualTo(LoopTuning.DEFAULT.maxRepeatedFailures());
        assertThat(t.guard()).isEqualTo(LoopGuard.DEFAULT);
        assertThat(t.maxOverflowRecoveries()).isZero();
        assertThat(t.compactRatio()).isZero();
        assertThat(t.maxIterations()).isZero();
        assertThat(service.view().values().maxIterations()).isZero();
    }

    @Test
    @DisplayName("회차 상한을 비운 칸과 0 은 모두 상한 없음이고, 음수는 비운 칸이다")
    void anEmptyOrZeroIterationLimitIsUnlimited() {
        service.save("admin", request(40, null, null, null, null, null, null));
        service.save("admin", request(0, null, null, null, null, null, null));
        assertThat(service.current().maxIterations()).isZero();

        service.save("admin", request(40, null, null, null, null, null, null));
        service.save("admin", request(-3, null, null, null, null, null, null));
        assertThat(service.current().maxIterations()).isZero();
        assertThat(service.view().values().maxIterations()).isNull();
    }

    @Test
    @DisplayName("도구 호출 상한·서브에이전트 수·시간은 저장한 값이 서고, 비운 칸은 null 로 남아 배포 값이 선다")
    void toolAndSubagentLimitsAreStoredAndAnEmptyCellStaysUnset() {
        assertThat(service.current().maxToolCalls()).isNull();

        service.save("admin", toolLimits(500, 0, 120));
        LoopTuning saved = service.current();
        assertThat(saved.maxToolCalls()).isEqualTo(500);
        assertThat(saved.maxSubagents()).isZero();
        assertThat(saved.subagentSeconds()).isEqualTo(120);

        service.save("admin", toolLimits(0, null, -1));
        LoopTuning emptied = service.current();
        assertThat(emptied.maxToolCalls()).isNull();
        assertThat(emptied.maxSubagents()).isNull();
        assertThat(emptied.subagentSeconds()).isNull();
    }

    private static LoopTuningService.Request subSessions(Integer count) {
        return new LoopTuningService.Request(null, null, null, null, null, null, null, null, null, null, count, null);
    }

    @Test
    @DisplayName("동시 서브 세션은 비운 칸과 0 이 상한 없음이고, 양수는 크기에 상관없이 그 값이 선다")
    void subSessionsAreUnlimitedUnlessAPositiveNumberIsSaved() {
        assertThat(service.current().subSessionsAtOnce()).isZero();

        service.save("admin", subSessions(500));
        assertThat(service.current().subSessionsAtOnce()).isEqualTo(500);

        service.save("admin", subSessions(0));
        assertThat(service.current().subSessionsAtOnce()).isZero();
        assertThat(service.view().values().maxSubSessions()).isNull();
    }

    private static LoopTuningService.Request toolTimeout(Integer seconds) {
        return new LoopTuningService.Request(null, null, null, null, null, null, null, null, null, null, null, null, seconds);
    }

    @Test
    @DisplayName("도구 호출 시간 상한의 0 은 제한 없음으로 저장되고, 비운 칸·음수는 기본값이 선다")
    void aZeroToolCallTimeLimitIsStoredAsUnlimited() {
        service.save("admin", toolTimeout(0));
        assertThat(service.current().toolTimeoutSeconds()).isZero();
        assertThat(service.view().values().toolTimeoutSeconds()).isZero();

        service.save("admin", toolTimeout(LoopTuningService.TOOL_TIMEOUT_SECONDS_CEILING));
        assertThat(service.current().toolTimeoutSeconds()).isEqualTo(86_400);

        service.save("admin", toolTimeout(-1));
        assertThat(service.current().toolTimeoutSeconds()).isNull();
        service.save("admin", toolTimeout(null));
        assertThat(service.current().toolTimeoutSeconds()).isNull();
    }

    @Test
    @DisplayName("범위 밖 값은 까닭과 함께 거절하고 아무것도 쓰지 않는다")
    void refusesOutOfRangeValues() {
        Map<String, LoopTuningService.Request> refused = new LinkedHashMap<>();
        refused.put("iteration", request(LoopTuningService.MAX_ITERATIONS_CEILING + 1, null, null, null, null, null,
                null));
        refused.put("repeated", request(null, LoopTuningService.MAX_REPEATED_FAILURES_CEILING + 1, null, null, null,
                null, null));
        refused.put("recovery", request(null, null, LoopTuningService.MAX_OVERFLOW_RECOVERIES_CEILING + 1, null, null,
                null, null));
        refused.put("tool calls", toolLimits(LoopTuningService.MAX_TOOL_CALLS_CEILING + 1, null, null));
        refused.put("subagents", toolLimits(null, LoopTuningService.MAX_SUBAGENTS_CEILING + 1, null));
        refused.put("subagent seconds", toolLimits(null, null, LoopTuningService.SUBAGENT_SECONDS_CEILING + 1));
        refused.put("tool call seconds", toolTimeout(LoopTuningService.TOOL_TIMEOUT_SECONDS_CEILING + 1));
        refused.put("negative recovery", request(null, null, -1, null, null, null, null));
        refused.put("ratio above one", request(null, null, null, 1.5, null, null, null));
        refused.put("negative ratio", request(null, null, null, -0.1, null, null, null));
        refused.put("warning", request(null, null, null, null, LoopTuningService.WARN_AFTER_CEILING + 1, null, null));
        refused.forEach((name, r) -> assertThatThrownBy(() -> service.save("admin", r)).as(name)
                .isInstanceOf(SettingRejectedException.class).hasMessageContaining("must"));
        assertThat(service.view().stored()).isFalse();

        // 경계값은 받는다
        service.save("admin", request(LoopTuningService.MAX_ITERATIONS_CEILING, 1,
                LoopTuningService.MAX_OVERFLOW_RECOVERIES_CEILING, 1.0, 2, 2, true));
        assertThat(service.current().maxIterations()).isEqualTo(LoopTuningService.MAX_ITERATIONS_CEILING);
    }

    @Test
    @DisplayName("매 턴이 저장소를 읽지 않는다 — 다른 instance 가 쓴 값은 잠깐 늦고, 이 instance 의 저장은 바로 먹는다")
    void readsAreHeldBrieflyAndSavingRefreshes() {
        assertThat(service.current()).isEqualTo(LoopTuning.DEFAULT);

        new LoopTuningService(texts, transactionManager).save("other", request(10, null, null, null, null, null,
                null));
        assertThat(service.current()).isEqualTo(LoopTuning.DEFAULT);

        service.save("admin", request(30, null, null, null, null, null, null));
        assertThat(service.current().maxIterations()).isEqualTo(30);
    }

    @Test
    @DisplayName("저장된 값을 못 읽으면 턴을 세우지 않고 제품 기본값으로 돈다")
    void unreadableStoreFallsBackWithoutFailing() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> texts.write(
                LoopTuningService.TEXT_TYPE, LoopTuningService.TEXT_ID, LoopTuningService.TEXT_FIELD, "{not json"));

        assertThat(service.current()).isEqualTo(LoopTuning.DEFAULT);
        assertThat(service.view().stored()).isFalse();
    }

    @Test
    @DisplayName("더 새 버전이 칸을 더해 저장한 값도 아는 칸은 그대로 선다")
    void aCellOfANewerVersionLosesNoneOfTheOthers() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> texts.write(
                LoopTuningService.TEXT_TYPE, LoopTuningService.TEXT_ID, LoopTuningService.TEXT_FIELD,
                "{\"maxIterations\":40,\"cellOfALaterVersion\":{\"x\":1}}"));

        assertThat(service.current().maxIterations()).isEqualTo(40);
    }
}
