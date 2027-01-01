package com.daquv.quviagent.support;

import java.security.SecureRandom;

/** 앱이 짓는 BIGINT 기본 키 — 체인에 시퀀스가 없다(MySQL 에 없는 것을 방언마다 흉내 내지 않는다). */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    // 63비트 난수 — 행이 백만 개여도 겹칠 확률은 10^-7 아래이고, 겹치면 기본 키가 INSERT 를 거절한다.
    public static long newLong() {
        long v;
        do {
            v = RANDOM.nextLong() & Long.MAX_VALUE;
        } while (v == 0);
        return v;
    }
}
