package com.daquv.quviagent.support;

import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.MDC;

import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.words.Words;

/**
 * 한 스레드의 문맥 — MDC·LLM 취소 handle·사람을 기다린 시간·말하는 언어. 일이 다른 스레드로 건널 때 제출하는 쪽에서 {@link #capture()} 하고
 * 일하는 쪽에서 {@link #bind()} 한다.
 *
 * <p>함정: 스레드에 묶인 문맥을 새로 두면 여기에 더한다 — 건너는 자리마다 손으로 옮기면 한쪽에만 더해져 갈라진다.
 */
public final class ThreadContextSnapshot {

    /** 심은 문맥을 걷고 심기 전 문맥으로 되돌린다. 예외를 던지지 않는다. */
    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    private final Map<String, String> mdc;
    private final LlmAbortScope abortScope;
    private final PersonWait personWait;
    private final Supplier<Words.Scope> spoken;

    private ThreadContextSnapshot(Map<String, String> mdc, LlmAbortScope abortScope, PersonWait personWait,
                                  Supplier<Words.Scope> spoken) {
        this.mdc = mdc;
        this.abortScope = abortScope;
        this.personWait = personWait;
        this.spoken = spoken;
    }

    public static ThreadContextSnapshot capture() {
        return new ThreadContextSnapshot(MDC.getCopyOfContextMap(), LlmAbortScope.current(), PersonWait.current(), Words.capture());
    }

    /** 반환 핸들은 반드시 {@code finally}(try-with-resources)에서 닫는다 — 안 닫으면 풀 스레드에 문맥이 남는다. */
    public Binding bind() {
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        LlmAbortScope.Binding boundAbort = LlmAbortScope.bind(abortScope);
        Binding boundWait = PersonWait.bind(personWait);
        Words.Scope boundWords = spoken.get();
        setMdc(mdc);
        // 걷어낼 때 "비우기" 가 아니라 "되돌리기" 다 — 이미 끝난 future 에 이어 붙인 일은 제출한 스레드에서 그대로 돈다.
        return () -> {
            boundWords.close();
            boundWait.close();
            boundAbort.close();
            setMdc(previousMdc);
        };
    }

    private static void setMdc(Map<String, String> map) {
        if (map == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(map);
        }
    }
}
