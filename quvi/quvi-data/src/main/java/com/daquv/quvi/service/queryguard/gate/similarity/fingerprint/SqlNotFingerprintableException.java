package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

/**
 * 이 SQL 로는 판정 입력을 만들 수 없다 — 파싱 실패, 또는 질의의 위험 서명을 읽지 못함.
 *
 * <p>어떻게 할지는 호출자가 정한다. pool 적재는 그 항목만 건너뛰고(한 건 때문에 그 연결의 갱신
 * 경로를 막으면 낡은 pool 이 계속 판정한다), 질의 경로는 fail-closed 로 올린다.
 */
public class SqlNotFingerprintableException extends RuntimeException {

    public SqlNotFingerprintableException(String message, Throwable cause) {
        super(message, cause);
    }
}
