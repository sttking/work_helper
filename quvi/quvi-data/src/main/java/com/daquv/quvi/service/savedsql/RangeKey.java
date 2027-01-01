package com.daquv.quvi.service.savedsql;

import java.util.Optional;

/**
 * DATE_RANGE 칸 하나가 SQL 자리와 호출 인자로 내놓는 두 이름 — {@code <칸>_start}, {@code <칸>_end}. 이름을 짓는 쪽(파라미터 선언)과
 * 읽는 쪽(override 검증·치환)이 이 한 곳을 쓴다 — 한쪽만 바뀌면 override 는 통과하는데 자리는 치환되지 않는다.
 */
record RangeKey(String group, boolean start) {

    private static final String START = "_start";
    private static final String END = "_end";

    static String startOf(String group) {
        return group + START;
    }

    static String endOf(String group) {
        return group + END;
    }

    /** 접미사가 없으면 empty. 칸 이름이 실제 DATE_RANGE 인지는 부르는 쪽이 본다. */
    static Optional<RangeKey> of(String key) {
        if (key.endsWith(START)) {
            return Optional.of(new RangeKey(key.substring(0, key.length() - START.length()), true));
        }
        if (key.endsWith(END)) {
            return Optional.of(new RangeKey(key.substring(0, key.length() - END.length()), false));
        }
        return Optional.empty();
    }
}
