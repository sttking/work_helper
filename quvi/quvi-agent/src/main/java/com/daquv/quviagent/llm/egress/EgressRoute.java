package com.daquv.quviagent.llm.egress;

import java.net.Socket;
import java.net.URI;

/** 요청이 상대에게 직접 가지 않고 거쳐 갈 길 — 연결만 대신 연다. TLS 와 요청은 이 프로세스가 그 연결 위에서 상대와 맺는다. */
public interface EgressRoute {

    /**
     * @return {@code target} 의 host·port 로 열린 연결 — 받은 쪽이 닫는다. 이 주소는 길을 거치지 않고 직접 가면 null
     * @throws RuntimeException 길이 이 주소로 연결을 열어 주지 않는다 — 직접 가지도 않는다
     */
    Socket open(URI target);

    /** https 상대의 인증서와 이름을 {@code app.egress.insecure-tls} 와 상관없이 확인하는 길인가. */
    default boolean alwaysVerifies() {
        return false;
    }
}
