package com.daquv.quvi.config.filter;

import java.util.List;

/**
 * 앞단·감시가 인증 없이 부르는 상태 경로. 보안 설정(열기)·기동 문(닫지 않기)·controller 가 이 목록 하나를 읽는다 —
 * 한 곳이라도 빠지면 기동 중에 "죽음" 과 "준비 안 됨" 을 가르지 못하거나 인증에 막힌다.
 */
public final class ProbePaths {

    public static final String LIVE = "/health/live";
    public static final String READY = "/health/ready";
    public static final String VERSION = "/version";

    /** 배포가 instance 를 바꿔 끼울 때 남은 일을 묻는 문 — 자기 비밀값으로만 열린다({@code InstanceController}). */
    public static final String INSTANCE = "/internal/instance";

    public static final List<String> ALL = List.of(LIVE, READY, VERSION);

    private ProbePaths() {
    }
}
