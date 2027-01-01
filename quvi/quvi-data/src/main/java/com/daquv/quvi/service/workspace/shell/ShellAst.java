package com.daquv.quvi.service.workspace.shell;

import java.util.List;

/** {@link ShellParser} 가 만드는 구문 나무. */
final class ShellAst {

    private ShellAst() {}

    /** {@code ;}·줄바꿈으로 이은 목록. */
    record Script(List<AndOr> items) {}

    /** @param ops pipelines 사이의 {@code &&}·{@code ||}, pipelines 보다 하나 적다 */
    record AndOr(List<Pipeline> pipelines, List<String> ops) {}

    record Pipeline(List<Command> commands, boolean negated) {}

    interface Command {
        List<Redirect> redirects();
    }

    record Simple(List<Word> words, List<Redirect> redirects) implements Command {}

    /** {@code ( … )} 는 subshell — 안에서 바꾼 cwd·변수가 밖으로 나오지 않는다. {@code { …; }} 는 그냥 묶음. */
    record Group(Script body, boolean subshell, List<Redirect> redirects) implements Command {}

    record ForLoop(String variable, List<Word> items, Script body, List<Redirect> redirects) implements Command {}

    /**
     * @param fd     0·1·2, 또는 {@link #BOTH}({@code &>})
     * @param op     {@code <}, {@code >}, {@code >>}, {@code >&}, {@code <<}, {@code <<<}
     * @param target heredoc 이면 null
     */
    record Redirect(int fd, String op, Word target, Heredoc heredoc) {
        static final int BOTH = -1;
    }

    /** 본문은 구분자 다음 줄바꿈을 만나야 읽히므로 나중에 채운다. 본문은 늘 글 그대로(확장 없음). */
    static final class Heredoc {
        final String delimiter;
        final boolean stripTabs;
        String body;

        Heredoc(String delimiter, boolean stripTabs) {
            this.delimiter = delimiter;
            this.stripTabs = stripTabs;
        }
    }

    record Word(List<Part> parts) {
        /** 따옴표·확장 없는 글자만으로 된 낱말이면 그 글, 아니면 null — 예약어 판별용. */
        String plain() {
            if (parts.size() == 1 && parts.get(0) instanceof Lit lit && !lit.quoted()) return lit.text();
            return null;
        }
    }

    interface Part {
        boolean quoted();
    }

    record Lit(String text, boolean quoted) implements Part {}

    record Var(String name, boolean quoted) implements Part {}

    record Sub(Script script, boolean quoted) implements Part {}
}
