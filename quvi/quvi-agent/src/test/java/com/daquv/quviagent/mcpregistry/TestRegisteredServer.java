package com.daquv.quviagent.mcpregistry;

import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 시험이 등록부에 서버 하나(quvi-data)를 올려 두는 자리 — {@code test.mcp-server.url} 이 있는 컨텍스트가 뜰 때 그 주소로 등록한다.
 * 서버가 스스로 묻는 서버({@code asksBeforeWrites})이고 quring 이 찍는 토큰이 아니라 사람의 grant 로 부른다.
 */
@Component
@ConditionalOnProperty("test.mcp-server.url")
class TestRegisteredServer {

    private final QuringMcpServerRepository repository;
    private final String url;

    TestRegisteredServer(QuringMcpServerRepository repository, @Value("${test.mcp-server.url}") String url) {
        this.repository = repository;
        this.url = url;
    }

    @EventListener(ApplicationReadyEvent.class)
    void register() {
        if (repository.findById("quvi-data").isEmpty()) {
            repository.saveAndFlush(QuringMcpServer.builder().name("quvi-data").address(url).asksBeforeWrites(true)
                    .quringIssued(false).registeredBy("admin").registeredAt(LocalDateTime.now()).build());
        }
    }
}
