package com.daquv.quvi.service.sql.access;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 이번 요청의 권한 속성이 잠깐 머무는 자리.
 *
 * <p><b>요청 스레드 하나에만 산다.</b> {@code InheritableThreadLocal} 이 아닌 것이 의도다 — 물려주면
 * 풀 스레드에 값이 남아 다음 요청이 남의 권한값으로 셰이핑된다. Workflow 처럼 스레드를 건너가는
 * 경로는 진입에서 {@link #current()} 로 <b>복사해 자기 상태에 들고 간다</b>.
 *
 * <p>세운 적이 없으면 {@link RequestAttributes#empty()} 다 — 속성을 안 싣는 호출자의 동작이 종전과
 * 같다는 것이 이 기본값이다.
 */
public final class RequestAttributeContext {

    private static final ThreadLocal<RequestAttributes> CURRENT = new ThreadLocal<>();

    private RequestAttributeContext() {}

    public static RequestAttributes current() {
        RequestAttributes attributes = CURRENT.get();
        return attributes != null ? attributes : RequestAttributes.empty();
    }

    public static void set(RequestAttributes attributes) {
        CURRENT.set(attributes != null ? attributes : RequestAttributes.empty());
    }

    public static void clear() {
        CURRENT.remove();
    }

    /**
     * 지금 스레드가 든 속성을 잡아, 다른 스레드에서 도는 일에 실어 준다.
     *
     * <p>스레드를 건너가는 자리가 직접 잡고 푸는 대신 이것을 쓴다 — 잡는 것과 지우는 것이 갈리면
     * 한쪽만 고쳐진다. 속성이 안 건너가도 예외가 나지 않고 <b>판정만 조용히 넓어지므로</b>, 누락은
     * 그 자리가 아니라 한참 뒤의 권한에서 드러난다.
     *
     * <p>끝나면 그 스레드의 원래 값으로 돌린다 — 풀 스레드는 원래 값이 없으니 지워지고, 호출 스레드에서
     * 바로 돌린 경우(순차 실행)는 호출자의 속성이 남는다.
     */
    public static <T, R> Function<T, R> carrying(Function<T, R> work) {
        RequestAttributes captured = current();
        return input -> supplyWith(captured, () -> work.apply(input));
    }

    /**
     * 일 하나 동안만 이 스레드의 속성을 {@code attributes} 로 바꿔 세운다. 끝나면 그 전 것으로 돌린다 —
     * 지우면 같은 스레드에서 이어지는 다음 일이 실행한 사람의 속성을 잃는다.
     */
    public static <R> R supplyWith(RequestAttributes attributes, Supplier<R> work) {
        RequestAttributes previous = CURRENT.get();
        set(attributes);
        try {
            return work.get();
        } finally {
            if (previous != null) {
                CURRENT.set(previous);
            } else {
                clear();
            }
        }
    }

    /** {@link #carrying(Function)} 의 인자 없는 모양. */
    public static Runnable carrying(Runnable work) {
        RequestAttributes captured = current();
        return () -> supplyWith(captured, () -> {
            work.run();
            return null;
        });
    }
}
