package com.daquv.quvi.service.sql.access;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 스레드를 건너가는 실행은 실행 주체의 권한 속성을 들고 간다.
 *
 * <p>잠그는 주장: 권한 속성은 요청 스레드 하나에만 살고 풀 스레드가 물려받지 않는다(의도된
 * 비상속). 그래서 스레드를 건너가는 자리는 <b>진입에서 잡아 실어 줘야</b> 하고, 안 그러면
 * 조건이 전부 "모름" 으로 떨어져 판정이 조용히 넓어진다 — 예외가 나지 않으므로 그 누락은
 * 그 자리가 아니라 한참 뒤의 권한에서 드러난다.
 *
 * <p>실어 준 뒤에는 <b>그 스레드의 원래 값으로 돌린다</b> — 풀 스레드는 재사용되니 지워져야 하고(남으면
 * 다음 일이 남의 권한값으로 돈다), 호출 스레드에서 바로 돌린 일(순차 실행)은 호출자의 속성을 지우면 안 된다.
 *
 * Rule: AS-C4
 */
class RequestAttributeHandoffTest {

    @AfterEach
    void tearDown() {
        RequestAttributeContext.clear();
    }

    private static RequestAttributes deptOf(String value) {
        return RequestAttributes.of(Map.of("deptCd", List.of(value)));
    }

    @Test
    void 풀_스레드는_스스로는_속성을_못_본다() throws Exception {
        RequestAttributeContext.set(deptOf("0215"));
        AtomicReference<RequestAttributes> seen = new AtomicReference<>();

        runInPool(() -> seen.set(RequestAttributeContext.current()));

        assertThat(seen.get().isEmpty())
                .as("전제: 속성은 물려받지 않는다. 이게 거짓이면 아래 두 시험이 아무것도 안 지킨다.")
                .isTrue();
    }

    @Test
    void 실어_주면_풀_스레드가_같은_속성을_본다() throws Exception {
        RequestAttributeContext.set(deptOf("0215"));
        AtomicReference<List<String>> seen = new AtomicReference<>();

        Runnable carried = RequestAttributeContext.carrying(
                () -> seen.set(RequestAttributeContext.current().values("deptCd")));
        runInPool(carried);

        assertThat(seen.get()).containsExactly("0215");
    }

    @Test
    void 일이_끝나면_그_스레드에_속성이_안_남는다() throws Exception {
        RequestAttributeContext.set(deptOf("0215"));
        AtomicReference<RequestAttributes> after = new AtomicReference<>();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(RequestAttributeContext.carrying(() -> { })).get();
            pool.submit(() -> after.set(RequestAttributeContext.current())).get();
        } finally {
            pool.shutdown();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(after.get().isEmpty())
                .as("같은 풀 스레드가 다음 일에서 앞 일의 권한값을 싣는다")
                .isTrue();
    }

    @Test
    void 인자를_받는_모양도_같은_계약이다() throws Exception {
        RequestAttributeContext.set(deptOf("0301"));
        AtomicReference<List<String>> seen = new AtomicReference<>();

        var carried = RequestAttributeContext.<String, String>carrying(input -> {
            seen.set(RequestAttributeContext.current().values("deptCd"));
            return input;
        });
        runInPool(() -> carried.apply("case-1"));

        assertThat(seen.get()).containsExactly("0301");
    }

    @Test
    void 호출_스레드에서_바로_돌려도_호출자의_속성이_남는다() {
        RequestAttributeContext.set(deptOf("0215"));

        var carried = RequestAttributeContext.<String, String>carrying(input -> input);
        carried.apply("case-1");
        RequestAttributeContext.carrying(() -> { }).run();

        assertThat(RequestAttributeContext.current().values("deptCd"))
                .as("순차 채점은 같은 스레드에서 일을 돌린다 — 첫 케이스 뒤로 실행한 사람의 속성이 사라진다")
                .containsExactly("0215");
    }

    private static void runInPool(Runnable work) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(work).get();
        } finally {
            pool.shutdown();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
