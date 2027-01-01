package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code "1-50"}·{@code "1-32,34-52"}·{@code "27-28,40,46"} 꼴의 케이스 번호 묶음을 번호 목록으로 펼친다.
 *
 * <p>번호는 화면 순번(display_no)이라 삭제하면 뒤가 당겨지고, 살아 있는 케이스는 늘 {@code 1..N} 이다. 그래서 긴 목록을
 * 하나씩 나열하는 대신 구간으로 말하게 하면 개수를 세다 틀릴 일이 없다.
 */
final class EvalNoRange {

    // 오타 한 번(1-99999999)이나 구간을 여럿 이은 입력이 메모리를 먹지 않게 하는, 묶음 전체의 상한 — 케이스 수보다 한참 크다.
    private static final int MAX_SPAN = 10_000;

    private EvalNoRange() {}

    /** 형식이 틀렸거나 구간이 뒤집혔으면 고칠 곳을 말하는 {@link IllegalArgumentException}. */
    static List<Integer> parse(String spec) {
        List<Integer> nos = new ArrayList<>();
        if (spec == null || spec.isBlank()) return nos;
        for (String part : spec.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int dash = p.indexOf('-');
            if (dash < 0) {
                nos.add(number(p, spec));
                if (nos.size() > MAX_SPAN) {
                    throw new IllegalArgumentException("evalCaseRange '" + spec + "' 가 너무 큽니다.");
                }
                continue;
            }
            int from = number(p.substring(0, dash), spec);
            int to = number(p.substring(dash + 1), spec);
            if (from > to) {
                throw new IllegalArgumentException("evalCaseRange '" + p + "' 는 시작이 끝보다 큽니다 — '" + to + "-" + from
                        + "' 처럼 작은 번호부터 쓰세요.");
            }
            if (to - from + 1 > MAX_SPAN) {
                throw new IllegalArgumentException("evalCaseRange '" + p + "' 구간이 너무 큽니다.");
            }
            // long 으로 센다 — int 로 세면 끝이 Integer.MAX_VALUE 인 구간에서 no++ 가 되감겨 끝나지 않는다.
            for (long no = from; no <= to; no++) nos.add((int) no);
            // 상한은 구간 하나가 아니라 묶음 전체에 건다 — 구간을 여럿 이으면 전체 크기가 끝이 없다.
            if (nos.size() > MAX_SPAN) {
                throw new IllegalArgumentException("evalCaseRange '" + spec + "' 가 너무 큽니다.");
            }
        }
        return nos;
    }

    private static int number(String token, String spec) {
        try {
            int no = Integer.parseInt(token.trim());
            if (no < 1) throw new NumberFormatException();
            return no;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("evalCaseRange '" + spec + "' 를 읽지 못했습니다 — '1-50' 이나 "
                    + "'1-32,34-52,60' 처럼 1 이상의 번호와 구간을 쉼표로 이어 쓰세요.");
        }
    }
}
