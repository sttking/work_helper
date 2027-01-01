package com.daquv.quviagent.mcp;

import java.net.Socket;
import java.net.URI;

import com.daquv.quviagent.llm.egress.EgressRoute;

/**
 * quring 이 스스로 닿지 못하는 MCP Server 로 가는 길 — 한 대화가, 그 대화를 만든 사람의 PC 를 거쳐 닿는다. 그 서버의 인가 서버로 가는
 * 요청도 같은 길을 탄다.
 *
 * <p>계약: 한 사람의 턴(또는 화면의 읽기) 하나가 쓰고 버린다. 스레드 안전하다.
 */
public interface PcRoute extends EgressRoute {

    String sessionId();

    /** 같은 대화에서 다른 사람의 토큰으로 가는 길. */
    PcRoute as(String person);

    /**
     * PC 에 아무것도 묻지 않고 지금 갈 수 있는지만 본다.
     *
     * @throws PcRouteUnavailable 갈 수 없다
     */
    void check(URI target);

    /** @throws PcRouteUnavailable 갈 수 없거나, 그 PC 가 열어 주지 않았다 */
    @Override
    Socket open(URI target);

    /** 대화와 사람 → 그 길. */
    interface Source {
        PcRoute of(String sessionId, String person);
    }

    /** 이 스레드에서 보내는 요청이 타는 길. 없으면 null. */
    static PcRoute current() {
        return Scope.CURRENT.get();
    }

    /** 계약: 연 스레드에서 닫는다(try-with-resources). {@code route} 가 null 이면 직접 간다. */
    static Scope along(PcRoute route) {
        return new Scope(route);
    }

    final class Scope implements AutoCloseable {
        private static final ThreadLocal<PcRoute> CURRENT = new ThreadLocal<>();

        private final PcRoute previous = CURRENT.get();

        private Scope(PcRoute route) {
            set(route);
        }

        @Override
        public void close() {
            set(previous);
        }

        private static void set(PcRoute route) {
            if (route == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(route);
            }
        }
    }
}
