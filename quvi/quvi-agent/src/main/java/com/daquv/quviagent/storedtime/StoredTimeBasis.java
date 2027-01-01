package com.daquv.quviagent.storedtime;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 이 DB 의 시각 칸이 적힌 기준 — 표시({@link StoredTimeMark}) 한 줄에서 읽는다. 앱 안의 {@code LocalDateTime} 은 늘 UTC 벽시계다.
 *
 * <ul>
 * <li>{@code utc}: 칸의 글자가 그 UTC 벽시계 그대로다.
 * <li>{@code jvm:<시간대>}: 앱의 UTC 벽시계를 그 시간대의 벽시계로 잘못 읽어 UTC 로 바꾼 글자다 — {@code Asia/Seoul} 이면 9시간 이르다.
 *     표시가 없던 버전이 자기 JVM 시간대로 이렇게 적었다.
 * </ul>
 */
record StoredTimeBasis(ZoneId zone) {

    static final StoredTimeBasis UTC = new StoredTimeBasis(ZoneOffset.UTC);

    private static final String UTC_MARK = "utc";
    private static final String JVM_MARK = "jvm:";

    static StoredTimeBasis writtenBy(ZoneId jvm) {
        return new StoredTimeBasis(jvm);
    }

    static StoredTimeBasis parse(String mark) {
        if (UTC_MARK.equals(mark)) {
            return UTC;
        }
        if (mark.startsWith(JVM_MARK)) {
            try {
                return new StoredTimeBasis(ZoneId.of(mark.substring(JVM_MARK.length())));
            } catch (DateTimeException e) {
                throw unknown(mark, e);
            }
        }
        throw unknown(mark, null);
    }

    String mark() {
        return this.equals(UTC) ? UTC_MARK : JVM_MARK + zone.getId();
    }

    // 모르는 표시를 어느 한쪽으로 읽으면 모든 시각이 틀어진 채로 돈다 — 멈추는 쪽이 싸다.
    private static IllegalStateException unknown(String mark, Exception cause) {
        return new IllegalStateException("The mark of how stored times are written, '" + mark + "' (" + StoredTimeMark.KEY
                + " in quring_deployment_setting), is not one this version reads. A newer version may have written it; start"
                + " that version or a later one.", cause);
    }
}
