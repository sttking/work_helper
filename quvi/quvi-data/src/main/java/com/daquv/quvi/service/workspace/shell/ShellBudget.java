package com.daquv.quvi.service.workspace.shell;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

/** 한 run 의 시간·정규식·스트림·쓰기 예산. 한 스레드에서만 쓴다. */
final class ShellBudget {

    static final int TIMEOUT_STATUS = 124;

    private final ShellLimits limits;
    private final long deadline;
    private long steps;
    private long writtenBytes;
    private final Set<String> writtenPaths = new HashSet<>();

    ShellBudget(ShellLimits limits) {
        this.limits = limits;
        this.deadline = System.nanoTime() + limits.timeout().toNanos();
    }

    ShellLimits limits() {
        return limits;
    }

    /** 반복의 한 바퀴마다(줄, 파일, for 한 번) 부른다. */
    void tick() {
        if (System.nanoTime() - deadline > 0) {
            String seconds = BigDecimal.valueOf(limits.timeout().toMillis()).movePointLeft(3).stripTrailingZeros()
                    .toPlainString();
            throw new ShellLimitException("command took longer than " + seconds + "s", TIMEOUT_STATUS);
        }
    }

    void step() {
        if (++steps > limits.regexSteps()) {
            throw new ShellLimitException("pattern took too long (catastrophic backtracking?) — simplify it", 1);
        }
        if ((steps & 0xFFF) == 0) {
            tick();
        }
    }

    void checkStream(long chars) {
        if (chars > limits.maxStreamChars()) {
            throw tooLarge(chars);
        }
    }

    /**
     * 쓰기 하나를 예산에 올린다 — 쓰기 전에 부른다. 같은 파일을 다시 써도 바이트는 다시 센다(디스크에 다시 쓰므로).
     *
     * @throws ShellLimitException 이 run 에서 쓴 바이트나 파일 수가 한도를 넘으면 — run 을 멈춘다
     */
    void write(String path, long bytes) {
        writtenBytes += bytes;
        writtenPaths.add(path);
        if (writtenBytes > limits.maxWriteBytes() || writtenPaths.size() > limits.maxWriteFiles()) {
            throw new ShellLimitException("this call would write more than " + limits.maxWriteFiles() + " files or "
                    + limits.maxWriteBytes() / 1_000_000 + " MB — write fewer or smaller files per call", 1);
        }
    }

    ShellLimitException tooLarge(long chars) {
        return new ShellLimitException("input too large for one command (" + chars + " characters) — narrow it first", 1);
    }

    /** 정규식에는 이것을 넘긴다 — Pattern 이 글자를 읽을 때마다 예산을 쓴다. */
    CharSequence guard(CharSequence text) {
        return text instanceof Guarded ? text : new Guarded(text, 0, text.length());
    }

    private final class Guarded implements CharSequence {
        private final CharSequence text;
        private final int start;
        private final int length;

        Guarded(CharSequence text, int start, int end) {
            this.text = text;
            this.start = start;
            this.length = end - start;
        }

        @Override
        public int length() {
            return length;
        }

        @Override
        public char charAt(int index) {
            step();
            return text.charAt(start + index);
        }

        @Override
        public CharSequence subSequence(int from, int to) {
            return new Guarded(text, start + from, start + to);
        }

        @Override
        public String toString() {
            return text.subSequence(start, start + length).toString();
        }
    }
}
