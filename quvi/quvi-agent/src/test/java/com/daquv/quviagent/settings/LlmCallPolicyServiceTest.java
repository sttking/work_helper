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
import com.daquv.quviagent.llm.common.LlmCallPolicy;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.store.LongTexts;

/**
 * Purpose: invariant — 배포의 LLM 호출 정책은 화면에서 저장한 값이 있으면 그것이, 없으면 제품 기본값이 서고, 저장은 다시
 * 할 수 없는 실패의 키와 범위 밖 값을 까닭과 함께 거절한다. 매 호출이 저장소를 읽지 않도록 잠깐 들고 있되, 저장한 instance 는 바로
 * 새 값을 쓴다. 저장된 값을 못 읽어도 호출은 서지 않는다. quvi-data 의 같은 시험을 옮겼다(version 의 덮기는 quring 에 없다).
 *
 * Rule: LLM-I13, LLM-I14
 */
@SpringBootTest
class LlmCallPolicyServiceTest {

    @Autowired
    private LongTexts texts;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private LlmCallPolicyService service;

    @BeforeEach
    void setUp() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                texts.delete(LlmCallPolicyService.TEXT_TYPE, LlmCallPolicyService.TEXT_ID));
        service = new LlmCallPolicyService(texts, transactionManager);
    }

    private static LlmCallPolicyService.Request request(Integer cap, Integer base, Integer max,
                                                        Map<String, Integer> retries) {
        return new LlmCallPolicyService.Request(cap, base == null ? null : base.longValue(),
                max == null ? null : max.longValue(), retries);
    }

    @Test
    @DisplayName("저장한 적 없으면 제품 기본값이 서고, 저장하면 그 값이, 지우면 다시 제품 기본값이 선다")
    void savedValuesWinUntilCleared() {
        assertThat(service.current()).isEqualTo(LlmCallPolicy.DEFAULT);
        assertThat(service.view().stored()).isFalse();

        service.save("admin", request(8, 500, 10_000, Map.of("429", 5, "timeout", 1)));

        LlmCallPolicy saved = service.current();
        assertThat(saved.maxConcurrentCalls()).isEqualTo(8);
        assertThat(saved.retry().retries()).containsExactlyInAnyOrderEntriesOf(Map.of("429", 5, "timeout", 1));
        assertThat(saved.retry().baseDelayMs()).isEqualTo(500);
        assertThat(saved.retry().maxDelayMs()).isEqualTo(10_000);
        LlmCallPolicyService.View view = service.view();
        assertThat(view.stored()).isTrue();
        assertThat(view.updatedBy()).isEqualTo("admin");

        service.clear();
        assertThat(service.current()).isEqualTo(LlmCallPolicy.DEFAULT);
        assertThat(service.view().stored()).isFalse();
    }

    @Test
    @DisplayName("빈 칸은 제품 기본값으로 저장된다")
    void blanksSaveAsProductDefaults() {
        service.save("admin", request(null, null, null, null));

        assertThat(service.current().maxConcurrentCalls()).isEqualTo(LlmCallPolicy.DEFAULT.maxConcurrentCalls());
        assertThat(service.current().retry().retries()).isEqualTo(LlmRetryPolicy.DEFAULT.retries());
    }

    @Test
    @DisplayName("다시 할 수 없는 실패의 키와 범위 밖 값은 까닭과 함께 거절하고 아무것도 쓰지 않는다")
    void refusesKeysThatAreNeverRetriedAndOutOfRangeValues() {
        Map<String, LlmCallPolicyService.Request> refused = new LinkedHashMap<>();
        refused.put("401", request(32, 2_000, 60_000, Map.of("401", 2)));
        refused.put("4xx", request(32, 2_000, 60_000, Map.of("4xx", 2)));
        refused.put("count", request(32, 2_000, 60_000, Map.of("429", LlmRetryPolicy.MAX_RETRIES + 1)));
        refused.put("negative count", request(32, 2_000, 60_000, Map.of("429", -1)));
        refused.put("cap", request(LlmCallPolicyService.MAX_CONCURRENT_CALLS + 1, 2_000, 60_000, Map.of()));
        refused.put("negative cap", request(-1, 2_000, 60_000, Map.of()));
        refused.put("base", request(32, (int) LlmRetryPolicy.MAX_BASE_DELAY_MS + 1, 600_000, Map.of()));
        refused.put("max", request(32, 2_000, (int) LlmRetryPolicy.MAX_MAX_DELAY_MS + 1, Map.of()));
        refused.put("max < base", request(32, 5_000, 1_000, Map.of()));
        refused.forEach((name, r) -> assertThatThrownBy(() -> service.save("admin", r)).as(name)
                .isInstanceOf(SettingRejectedException.class)
                .hasMessageContaining(name.startsWith("4") ? "not an error that can be retried" : "must"));
        assertThat(service.view().stored()).isFalse();

        // 경계값은 받는다 — 0 은 제한 없음·간격 없음·다시 하지 않음이다
        service.save("admin", request(0, 0, 0, Map.of("429", 0, "timeout", LlmRetryPolicy.MAX_RETRIES)));
        assertThat(service.current().maxConcurrentCalls()).isZero();
    }

    @Test
    @DisplayName("매 호출이 저장소를 읽지 않는다 — 다른 instance 가 쓴 값은 잠깐 늦고, 이 instance 의 저장은 바로 먹는다")
    void readsAreHeldBrieflyAndSavingRefreshes() {
        assertThat(service.current()).isEqualTo(LlmCallPolicy.DEFAULT);

        // 다른 instance 의 저장 — 이 instance 는 들고 있는 값을 계속 쓴다
        LlmCallPolicyService other = new LlmCallPolicyService(texts, transactionManager);
        other.save("other", request(4, 2_000, 60_000, Map.of("429", 1)));
        assertThat(service.current()).isEqualTo(LlmCallPolicy.DEFAULT);

        service.save("admin", request(16, 2_000, 60_000, Map.of("429", 2)));
        assertThat(service.current().maxConcurrentCalls()).isEqualTo(16);
    }

    @Test
    @DisplayName("저장된 값을 못 읽으면 호출을 세우지 않고 제품 기본값으로 돈다")
    void unreadableStoreFallsBackWithoutFailing() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> texts.write(
                LlmCallPolicyService.TEXT_TYPE, LlmCallPolicyService.TEXT_ID, LlmCallPolicyService.TEXT_FIELD,
                "{not json"));

        assertThat(service.current()).isEqualTo(LlmCallPolicy.DEFAULT);
        assertThat(service.view().stored()).isFalse();
    }
}
