package com.daquv.quvi.util;

import java.util.Locale;

/**
 * DbSource 하나에서 Universe 이름과 binding alias 를 유도하는 규칙 — 백필(Liquibase customChange) 전용이다.
 * 런타임에 Universe 는 조립으로만 태어나고 이름은 사람이 붙인다.
 *
 * <p>{@code DbSource} 에는 사람이 붙인 이름 칸이 없다 — 접속 좌표에서 유도할 수밖에 없다.
 */
public final class UniverseNaming {

    private static final int MAX_ALIAS_LENGTH = 100;

    private UniverseNaming() {
    }

    public static String universeName(String databaseName, String schemaName, Long connectionId) {
        if (isPresent(databaseName)) return databaseName.trim();
        if (isPresent(schemaName)) return schemaName.trim();
        return "connection-" + connectionId;
    }

    /**
     * <b>마이그레이션 전용</b>. 런타임에는 부르지 않는다 — binding 의 alias 컬럼은 v2.9.12 에서
     * 걷었다. v2.9.0·v2.9.7 의 백필이 그 컬럼이 아직 살아 있던 시점에 돌므로 여기 남는다.
     *
     * <p>따옴표 없이 쓸 수 있는 식별자를 낸다. 지원 DBMS 중 Oracle 이 가장 좁아(첫 글자는 문자)
     * 그쪽에 맞춘다.
     */
    public static String alias(String universeName) {
        String normalized = universeName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (normalized.isEmpty() || !Character.isLetter(normalized.charAt(0))) {
            normalized = "s_" + normalized;
        }
        return normalized.length() > MAX_ALIAS_LENGTH
                ? normalized.substring(0, MAX_ALIAS_LENGTH) : normalized;
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }
}
