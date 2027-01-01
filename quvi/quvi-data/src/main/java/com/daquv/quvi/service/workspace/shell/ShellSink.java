package com.daquv.quvi.service.workspace.shell;

/** 명령의 출력이 가는 곳 — 화면(agent 가 받는 출력), 파이프·리다이렉트 버퍼, /dev/null. */
abstract class ShellSink {

    static final ShellSink NULL = new ShellSink() {
        @Override
        void write(String text) {
        }
    };

    abstract void write(String text);

    /** agent 가 받는 출력. 앞 {@code cap} 글자만 쥐고 나머지는 세기만 한다. */
    static final class Terminal extends ShellSink {
        private final int cap;
        private final ShellBudget budget;
        private final StringBuilder head = new StringBuilder();
        private long total;

        Terminal(int cap, ShellBudget budget) {
            this.cap = cap;
            this.budget = budget;
        }

        @Override
        void write(String text) {
            budget.tick();
            total += text.length();
            if (head.length() <= cap) {
                head.append(text, 0, Math.min(text.length(), cap + 1 - head.length()));
            }
        }

        /** @param abort run 을 멈춘 사유 — 자른 뒤에도 보이도록 맨 끝에 붙인다. null 이면 없음 */
        ShellResult result(String abort, int status) {
            long full = total + (abort == null ? 0 : abort.length() + 1);
            if (total <= cap) {
                StringBuilder out = new StringBuilder(head);
                if (abort != null) {
                    if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
                    out.append(abort).append('\n');
                }
                return new ShellResult(out.toString(), status, out.length(), false);
            }
            int keep = cap;
            // 서로게이트 쌍을 가르지 않는다 — 반쪽 글자는 JSON 으로 나가며 깨진다.
            if (keep > 0 && Character.isHighSurrogate(head.charAt(keep - 1))) keep--;
            StringBuilder out = new StringBuilder(head.substring(0, keep));
            if (keep > 0 && out.charAt(keep - 1) != '\n') out.append('\n');
            out.append("[output cut at ").append(keep).append(" of ").append(full)
                    .append(" characters — narrow it with grep, head, tail or sed -n 'A,Bp']\n");
            if (abort != null) out.append(abort).append('\n');
            return new ShellResult(out.toString(), status, full, true);
        }
    }

    /** 파이프·명령 치환·리다이렉트가 다음 단계로 넘길 글. maxStreamChars 를 넘으면 run 을 멈춘다. */
    static class Buffer extends ShellSink {
        private final ShellBudget budget;
        private final StringBuilder text = new StringBuilder();

        Buffer(ShellBudget budget) {
            this.budget = budget;
        }

        @Override
        void write(String chunk) {
            long size = (long) text.length() + chunk.length();
            if (size > budget.limits().maxStreamChars()) {
                throw budget.tooLarge(size);
            }
            text.append(chunk);
        }

        String text() {
            return text.toString();
        }
    }

    /** {@code > path}·{@code >> path} — 명령이 끝난 뒤 한 번에 쓴다. */
    static final class FileTarget extends Buffer {
        final String path;
        final boolean append;

        FileTarget(ShellBudget budget, String path, boolean append) {
            super(budget);
            this.path = path;
            this.append = append;
        }
    }
}
