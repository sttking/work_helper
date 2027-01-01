package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-06-08 MCP grant 가 config tenant(공용 'qv_dev')로 collapse 돼 cross-user GWS 유출
 *  (A 인증 → B 질문이 A 토큰으로 실행 → B 에게 A 의 메일/캘린더/드라이브 노출).
 *  {@code McpToolService} 는 진입 boundary 가 실은 <b>actingUserId</b>(실제 resource owner)를 원격 호출
 *  신원으로 그대로 넘긴다 — tenant 파생·폴백 금지. null 은 blank 로 눌러 OAUTH fail-closed(무신원이
 *  무인증으로 새지 않게).
 *
 * Rule: MC-A5
 */
@ExtendWith(MockitoExtension.class)
class McpToolServiceActingIdentityTest {

    @Mock private McpToolRegistry registry;
    @Mock private McpToolClient client;
    @Mock private RemoteMcpServerRepository serverRepository;
    @InjectMocks private McpToolService service;

    private static McpToolEntry qplayEntry() {
        RemoteMcpServer server = RemoteMcpServer.builder().id(1L).alias("QPLAY").build();
        return new McpToolEntry(server, "chat_list_spaces", null);
    }

    @Test
    void callTool_passes_acting_user_as_remote_identity() {
        // Given — 진입에서 실은 실제 행위자(resource owner)
        McpToolEntry entry = qplayEntry();
        when(registry.get("QPLAY__chat_list_spaces")).thenReturn(Optional.of(entry));
        when(serverRepository.findById(1L)).thenReturn(Optional.of(entry.server()));
        when(client.callTool(any(), eq("chat_list_spaces"), anyMap(), any())).thenReturn("ok");

        // When
        service.callTool("QPLAY__chat_list_spaces", Map.of(), "seoy0316@daquv.com");

        // Then — 원격 호출 신원이 그 행위자 그대로 (tenant 파생·폴백 없음)
        ArgumentCaptor<String> actor = ArgumentCaptor.forClass(String.class);
        verify(client).callTool(eq(entry.server()), eq("chat_list_spaces"), anyMap(), actor.capture());
        assertThat(actor.getValue()).isEqualTo("seoy0316@daquv.com");
    }

    @Test
    void callTool_coerces_null_actor_to_blank_for_failclosed() {
        // Given — 행위자 미상(null): tool-call 경로는 무신원을 무인증으로 흘리지 않는다
        McpToolEntry entry = qplayEntry();
        when(registry.get("QPLAY__chat_list_spaces")).thenReturn(Optional.of(entry));
        when(serverRepository.findById(1L)).thenReturn(Optional.of(entry.server()));
        when(client.callTool(any(), eq("chat_list_spaces"), anyMap(), any())).thenReturn("ok");

        // When
        service.callTool("QPLAY__chat_list_spaces", Map.of(), null);

        // Then — blank 으로 눌러 전달 → OAUTH 서버는 하위 credential provider 가 fail-closed
        ArgumentCaptor<String> actor = ArgumentCaptor.forClass(String.class);
        verify(client).callTool(eq(entry.server()), eq("chat_list_spaces"), anyMap(), actor.capture());
        assertThat(actor.getValue()).isEqualTo("");
    }
}
