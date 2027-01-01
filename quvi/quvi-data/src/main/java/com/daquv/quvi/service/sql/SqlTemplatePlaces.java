package com.daquv.quvi.service.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 다시 돌릴 문장의 파라미터·날짜 자리를 관문이 못 보게 sentinel 로 바꿔 두고, 관문을 지난 문장에 되돌린다. 자리는 문자열 리터럴
 * 안에 서서 sentinel 도 이름 해소가 건드리지 않는다. 리터럴 밖에 선 자리가 바뀌면 {@link #release} 가 알아챈다.
 *
 * @param sql 자리를 sentinel 로 바꾼 문장
 */
public record SqlTemplatePlaces(String sql, List<String> held) {

    // 관문의 포맷 치환이 읽는 자리 — {{…}} 와 옛 {today}·{today_dash}. 보관할 때 풀면 저장한 날의 값으로 굳는다.
    private static final Pattern PLACE = Pattern.compile("\\{\\{.+?}}|(?<!\\{)\\{today(?:_dash)?}(?!})");
    private static final String SENTINEL = "__quvi_place_%d__";

    public static SqlTemplatePlaces hold(String sql) {
        List<String> held = new ArrayList<>();
        Matcher m = PLACE.matcher(sql);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            held.add(m.group());
            m.appendReplacement(out, Matcher.quoteReplacement(SENTINEL.formatted(held.size() - 1)));
        }
        m.appendTail(out);
        return new SqlTemplatePlaces(out.toString(), List.copyOf(held));
    }

    /** @return sentinel 하나라도 정확히 한 번 남아 있지 않으면 empty — 관문이 그 자리를 바꿨다 */
    public Optional<String> release(String rewritten) {
        String out = rewritten;
        for (int i = 0; i < held.size(); i++) {
            String sentinel = SENTINEL.formatted(i);
            int at = out.indexOf(sentinel);
            if (at < 0 || out.indexOf(sentinel, at + 1) >= 0) {
                return Optional.empty();
            }
            out = out.replace(sentinel, held.get(i));
        }
        return Optional.of(out);
    }
}
