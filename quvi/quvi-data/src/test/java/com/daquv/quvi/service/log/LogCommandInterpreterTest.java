package com.daquv.quvi.service.log;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.regex.PatternSyntaxException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — getLog 의 shell-like command DSL(JVM 해석) 의 input→output 동작 잠금.
 * 에이전트는 bash 처럼 쓰고, 없는 명령·옵션은 있는 것을 알리며 거부됨을 보장한다 (셸/프로세스 미사용, 순수 함수).
 * 마지막 두 test 는 property 다 — 정규식 시간 상한, 줄 밖에 닿는 옵션이 하나도 없음.
 *
 * Rule: OBS-C6, OBS-I16, MSF-A4
 */
class LogCommandInterpreterTest {

    private static final List<String> LINES = List.of(
            "line1 INFO start",
            "line2 ERROR boom",
            "line3 info detail",
            "line4 WARN careful",
            "line5 ERROR again");

    private static final List<String> CONTEXT = List.of("a", "b", "ERR 1", "c", "d", "e", "f", "ERR 2", "g");

    private static List<String> run(List<String> lines, String command) {
        return LogCommandInterpreter.run(lines, command);
    }

    // ── 기본 ──

    @Test
    void tail_returns_last_n() {
        assertThat(run(LINES, "tail -n 2")).containsExactly("line4 WARN careful", "line5 ERROR again");
        // bare N, -N 형태도 동일
        assertThat(run(LINES, "tail 2")).hasSize(2);
        assertThat(run(LINES, "tail -2")).hasSize(2);
    }

    @Test
    void head_returns_first_n() {
        assertThat(run(LINES, "head -n 1")).containsExactly("line1 INFO start");
    }

    @Test
    void head_and_tail_take_signed_counts_like_bash() {
        assertThat(run(LINES, "head -n -2")).hasSize(3);
        assertThat(run(LINES, "tail -n +4")).containsExactly("line4 WARN careful", "line5 ERROR again");
    }

    @Test
    void tac_and_cat_n() {
        assertThat(run(List.of("a", "b"), "tac")).containsExactly("b", "a");
        assertThat(run(List.of("a"), "cat -n")).containsExactly("     1\ta");
    }

    @Test
    void blank_command_defaults_to_recent_view() {
        assertThat(run(LINES, null)).isEqualTo(LINES);
        assertThat(run(LINES, "  ")).isEqualTo(LINES);
    }

    @Test
    void pipe_chains_stages() {
        assertThat(run(LINES, "grep -i error | tail -n 1")).containsExactly("line5 ERROR again");
    }

    // ── grep ──

    @Test
    void grep_filters_case_insensitive_and_invert() {
        assertThat(run(LINES, "grep ERROR")).containsExactly("line2 ERROR boom", "line5 ERROR again");
        assertThat(run(LINES, "grep -i info")).containsExactly("line1 INFO start", "line3 info detail");
        assertThat(run(LINES, "grep -v ERROR")).hasSize(3);
    }

    @Test
    void grep_context_separates_distant_groups_like_gnu() {
        assertThat(run(CONTEXT, "grep -A1 ERR")).containsExactly("ERR 1", "c", "--", "ERR 2", "g");
        assertThat(run(CONTEXT, "grep -B 1 ERR")).containsExactly("b", "ERR 1", "--", "f", "ERR 2");
        assertThat(run(CONTEXT, "grep -2 ERR")).hasSize(9).doesNotContain("--");
    }

    @Test
    void grep_numbers_match_lines_with_colon_and_context_lines_with_dash() {
        assertThat(run(CONTEXT, "grep -n -C1 ERR"))
                .containsExactly("2-b", "3:ERR 1", "4-c", "--", "7-f", "8:ERR 2", "9-g");
    }

    @Test
    void grep_counts_extracts_and_limits() {
        assertThat(run(LINES, "grep -c ERROR")).containsExactly("2");
        assertThat(run(LINES, "grep -vc ERROR")).containsExactly("3");
        assertThat(run(LINES, "grep -on ERROR")).containsExactly("2:ERROR", "5:ERROR");
        assertThat(run(LINES, "grep -o 'line[0-9]'")).containsExactly("line1", "line2", "line3", "line4", "line5");
        assertThat(run(LINES, "grep -m 1 ERROR")).containsExactly("line2 ERROR boom");
    }

    @Test
    void grep_alternation_in_both_dialects() {
        assertThat(run(LINES, "grep -E 'ERROR|WARN'")).hasSize(3);
        // -E 없이 쓴 \| 는 GNU 기본 정규식의 교대다
        assertThat(run(LINES, "grep 'ERROR\\|WARN'")).hasSize(3);
        // -E 에서 \| 는 문자 | 다
        assertThat(run(LINES, "grep -E 'ERROR\\|WARN'")).isEmpty();
        assertThat(run(LINES, "grep -e ERROR -e WARN")).hasSize(3);
    }

    @Test
    void grep_fixed_word_whole_line_and_posix_classes() {
        assertThat(run(List.of("a.b", "axb"), "grep -F a.b")).containsExactly("a.b");
        assertThat(run(List.of("a.b", "axb"), "grep a.b")).hasSize(2);
        assertThat(run(List.of("error", "errors"), "grep -w error")).containsExactly("error");
        assertThat(run(List.of("ab", "abc"), "grep -x ab")).containsExactly("ab");
        assertThat(run(List.of("abc", "a1"), "grep '[[:digit:]]'")).containsExactly("a1");
    }

    @Test
    void grep_accepts_bundled_flags_and_ignores_color() {
        assertThat(run(LINES, "grep -in info")).containsExactly("1:line1 INFO start", "3:line3 info detail");
        assertThat(run(LINES, "grep --color=auto ERROR")).hasSize(2);
        assertThat(run(LINES, "grep --ignore-case --invert-match error")).hasSize(3);
    }

    @Test
    void grep_rejects_what_would_need_files_and_says_what_is_allowed() {
        assertThatThrownBy(() -> run(LINES, "grep -r ERROR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("option not allowed: -r")
                .hasMessageContaining("allowed:")
                .hasMessageContaining("-A");
        assertThatThrownBy(() -> run(LINES, "grep -e ERROR somefile.log"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("file operands");
        assertThatThrownBy(() -> run(LINES, "grep -A x ERROR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("-A");
        assertThatThrownBy(() -> run(LINES, "grep '('")).isInstanceOf(PatternSyntaxException.class);
    }

    // ── sed ──

    @Test
    void sed_selects_lines_by_range_last_and_pattern() {
        assertThat(run(LINES, "sed -n '2,3p'")).containsExactly("line2 ERROR boom", "line3 info detail");
        assertThat(run(LINES, "sed -n '3,$p'")).hasSize(3);
        assertThat(run(LINES, "sed -n '$p'")).containsExactly("line5 ERROR again");
        assertThat(run(LINES, "sed -n '/ERROR/p'")).containsExactly("line2 ERROR boom", "line5 ERROR again");
    }

    @Test
    void sed_deletes_and_substitutes() {
        assertThat(run(LINES, "sed '/ERROR/d'")).hasSize(3).noneMatch(l -> l.contains("ERROR"));
        assertThat(run(LINES, "sed '2,3d'")).containsExactly("line1 INFO start", "line4 WARN careful",
                "line5 ERROR again");
        assertThat(run(LINES, "sed 's/ERROR/E/'")).hasSize(5).contains("line2 E boom", "line5 E again");
        assertThat(run(List.of("aaa"), "sed 's/a/b/g'")).containsExactly("bbb");
        assertThat(run(List.of("aaa"), "sed 's/a/b/'")).containsExactly("baa");
        assertThat(run(LINES, "sed -n 's/ERROR/E/p'")).containsExactly("line2 E boom", "line5 E again");
        assertThat(run(List.of("line1 x"), "sed -E 's/(line)([0-9])/\\2-\\1/'")).containsExactly("1-line x");
        assertThat(run(List.of("a/b"), "sed 's/\\//|/'")).containsExactly("a|b");
    }

    @Test
    void sed_rejects_what_it_does_not_run_and_says_the_forms() {
        assertThatThrownBy(() -> run(LINES, "sed p")).hasMessageContaining("without -n");
        assertThatThrownBy(() -> run(LINES, "sed 'y/a/b/'")).hasMessageContaining("not supported");
        assertThatThrownBy(() -> run(LINES, "sed -e 's/a/b/' -e 's/c/d/'")).hasMessageContaining("one script");
        assertThatThrownBy(() -> run(LINES, "sed 's/a/b/e'")).hasMessageContaining("flag 'e'");
    }

    // ── sort · uniq · cut · wc ──

    @Test
    void sort_orders_by_text_number_and_field() {
        List<String> rows = List.of("b 2", "a 10", "c 1");
        assertThat(run(rows, "sort")).containsExactly("a 10", "b 2", "c 1");
        assertThat(run(rows, "sort -r")).containsExactly("c 1", "b 2", "a 10");
        assertThat(run(rows, "sort -k2 -n")).containsExactly("c 1", "b 2", "a 10");
        assertThat(run(rows, "sort -rn -k2")).containsExactly("a 10", "b 2", "c 1");
        assertThat(run(List.of("b", "a", "b"), "sort -u")).containsExactly("a", "b");
        assertThat(run(List.of("x,b", "y,a"), "sort -t, -k2")).containsExactly("y,a", "x,b");
    }

    @Test
    void uniq_collapses_adjacent_lines_and_counts() {
        List<String> rows = List.of("a", "a", "b", "a");
        assertThat(run(rows, "uniq")).containsExactly("a", "b", "a");
        assertThat(run(rows, "uniq -c")).containsExactly("      2 a", "      1 b", "      1 a");
        assertThat(run(rows, "uniq -d")).containsExactly("a");
        assertThat(run(rows, "uniq -u")).containsExactly("b", "a");
        // 가장 흔한 줄 세기
        assertThat(run(rows, "sort | uniq -c | sort -rn | head -n 1")).containsExactly("      3 a");
    }

    @Test
    void cut_picks_fields_and_characters() {
        List<String> rows = List.of("a,b,c", "d,e,f", "nodelim");
        assertThat(run(rows, "cut -d, -f2")).containsExactly("b", "e", "nodelim");
        assertThat(run(rows, "cut -s -d, -f2")).containsExactly("b", "e");
        assertThat(run(rows, "cut -d, -f1,3")).containsExactly("a,c", "d,f", "nodelim");
        assertThat(run(rows, "cut -d, -f2-")).containsExactly("b,c", "e,f", "nodelim");
        assertThat(run(rows, "cut -c1-2")).containsExactly("a,", "d,", "no");
        assertThatThrownBy(() -> run(rows, "cut -d, ")).hasMessageContaining("exactly one of");
    }

    @Test
    void wc_counts_lines_words_and_bytes() {
        assertThat(run(LINES, "wc -l")).containsExactly("5");
        assertThat(run(List.of("a b", "c"), "wc -w")).containsExactly("3");
        assertThat(run(List.of("a b", "c"), "wc")).containsExactly("2 3 6");
    }

    // ── 거절 ──

    @Test
    void disallowed_command_is_rejected_and_names_what_is_available() {
        assertThatThrownBy(() -> run(LINES, "awk '{print}'"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not allowed")
                .hasMessageContaining("available:")
                .hasMessageContaining("grep");
        assertThatThrownBy(() -> run(LINES, "tail 2 | rm -rf /"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void head_and_tail_reject_options_they_do_not_run() {
        assertThatThrownBy(() -> run(LINES, "tail -f")).hasMessageContaining("option not allowed: -f");
        assertThatThrownBy(() -> run(LINES, "head -c 5")).hasMessageContaining("option not allowed: -c");
        assertThatThrownBy(() -> run(LINES, "tail server.log")).hasMessageContaining("file operands");
    }

    // ── property ──

    /** 정규식 폭주는 패턴이 만든다 — 줄 수가 아니라 시간으로 끊는다. */
    @Test
    void a_pattern_that_never_finishes_is_cut_at_the_time_budget() {
        // JDK 17 은 (a+)+ 꼴을 최적화해 빨리 끝낸다 — 되풀이 안의 .* 는 그렇지 않다
        List<String> trap = List.of("a".repeat(60) + "b");

        assertThatThrownBy(() -> LogCommandInterpreter.run(trap, "grep '(.*a){30}'", Duration.ofMillis(100)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("time budget");
    }

    /** 안전은 연산 목록이 아니라 구조에서 나온다 — 그래도 프로세스·파일에 닿는 옵션은 처음부터 없다. */
    @Test
    void no_option_reaches_a_process_or_a_file() {
        for (String command : List.of("sort -o out.txt", "sort --compress-program=gzip", "sort -T /tmp",
                "grep -f patterns.txt x", "sed -i s/a/b/ log", "sed 'w out.txt'", "cut -d, -f1 file")) {
            assertThatThrownBy(() -> run(LINES, command)).as(command).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
