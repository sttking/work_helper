package com.daquv.quviagent.sandbox;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * docker 클라이언트가 데몬을 찾는 길 — 같은 박스의 소켓이든 다른 박스의 ssh·TLS tcp 든 이 값 하나로 갈린다. 비면 agent 프로세스의
 * {@code DOCKER_*} 환경을 그대로 따른다.
 *
 * <p>계약: 인증서·키는 파일이고 이 값은 그 디렉토리의 경로만 안다 — 내용은 읽지 않고 로그·응답에 싣지 않는다.
 *
 * @param host      {@code DOCKER_HOST}({@code ssh://user@box} · {@code tcp://box:2376} · {@code unix://...}). 비면 주지 않는다
 * @param certPath  {@code DOCKER_CERT_PATH} — {@code ca.pem}·{@code cert.pem}·{@code key.pem} 이 있는 디렉토리. 비면 주지 않는다
 * @param tlsVerify {@code DOCKER_TLS_VERIFY=1}
 */
public record DockerConnection(String host, String certPath, boolean tlsVerify) {

    public DockerConnection {
        host = host == null ? "" : host.trim();
        certPath = certPath == null ? "" : certPath.trim();
    }

    public static DockerConnection local() {
        return new DockerConnection("", "", false);
    }

    /** 클라이언트 프로세스의 환경에 덮어쓸 것. */
    Map<String, String> env() {
        Map<String, String> env = new LinkedHashMap<>();
        if (!host.isEmpty()) {
            env.put("DOCKER_HOST", host);
        }
        if (!certPath.isEmpty()) {
            env.put("DOCKER_CERT_PATH", certPath);
        }
        if (tlsVerify) {
            env.put("DOCKER_TLS_VERIFY", "1");
        }
        return env;
    }

    /** docker 의 말에서 이 연결의 주소와 인증서 경로를 가린다 — 오류 글이 로그에 남는다. */
    String scrub(String text) {
        String out = text;
        if (!certPath.isEmpty()) {
            out = out.replace(certPath, "<cert-path>");
        }
        if (!host.isEmpty()) {
            out = out.replace(host, "<docker-host>");
        }
        return out;
    }

    @Override
    public String toString() {
        return "DockerConnection[" + (host.isEmpty() ? "default" : "remote") + "]";
    }
}
