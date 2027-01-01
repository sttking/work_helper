package com.daquv.quviagent.mcpregistry;

import java.util.List;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 시험이 바깥 MCP Server 의 답을 바꿔 끼우는 자리 — 다른 패키지의 시험이 {@code @Import} 로 쓴다. 기본은 모든 서버가 자기 주소를 보호 자원으로
 * 밝히고(quring 을 인가 서버로 믿지 않는다), {@link #reaching} 으로 닿는 주소를 고른다.
 */
@TestConfiguration
public class OutsideMcpServers {

    /** 시험이 서버의 답을 바꾸는 손잡이. */
    public static class Handle {
        private final McpServersApiTest.Servers servers;

        Handle(McpServersApiTest.Servers servers) {
            this.servers = servers;
        }

        /** 모든 서버가 닿고 스스로를 보호 자원으로 밝힌다. */
        public void reachEverything() {
            servers.reset();
            servers.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(), List.of());
        }

        /** 주소의 host 가 {@code reaches} 에 맞는 서버만 닿고 나머지는 연결하지 못한다. */
        public void reaching(Predicate<String> reaches) {
            servers.reset();
            servers.answer = a -> reaches.test(a.getHost()) ? new ProtectedResources.Metadata(a.toString(),
                    List.of(), List.of()) : null;
            servers.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");
        }
    }

    @Bean
    @Primary
    McpServersApiTest.Servers outsideServers() {
        return new McpServersApiTest.Servers();
    }

    @Bean
    Handle outsideHandle(@Autowired McpServersApiTest.Servers servers) {
        return new Handle(servers);
    }
}
