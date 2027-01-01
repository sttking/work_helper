package com.daquv.quviagent.ops.log;

import java.time.Duration;

/**
 * 한 번의 GetAgentLog command 가 쓸 수 있는 시간. 정규식 폭주(catastrophic backtracking)는 입력 길이가 아니라 패턴이
 * 만들므로 줄 단위가 아니라 문자 단위로 잰다 — 한 줄 안에서 멈추지 않는 매칭도 끊긴다.
 */
final class LogDeadline {

    private final long endNanos;
    private final long budgetMillis;

    LogDeadline(Duration budget) {
        this.budgetMillis = budget.toMillis();
        this.endNanos = System.nanoTime() + budget.toNanos();
    }

    void check() {
        if (System.nanoTime() - endNanos > 0) {
            throw new IllegalArgumentException("the command ran past its " + budgetMillis + " ms time budget — use a "
                    + "simpler pattern, or narrow the lines first (tail, sed -n 'A,Bp')");
        }
    }

    /** 정규식에 넘기는 입력. 문자를 읽는 중간중간 시간을 본다. */
    CharSequence guard(CharSequence text) {
        return new Guarded(text, this);
    }

    private static final class Guarded implements CharSequence {
        private static final int CHECK_EVERY = 1024;

        private final CharSequence text;
        private final LogDeadline deadline;
        private int reads;

        Guarded(CharSequence text, LogDeadline deadline) {
            this.text = text;
            this.deadline = deadline;
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (++reads % CHECK_EVERY == 0) {
                deadline.check();
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return text.subSequence(start, end);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
