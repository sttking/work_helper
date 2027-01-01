package com.daquv.quvi.service.workflow;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — MCP·운영자 채널의 Branch 포인터 키는 같은 text_store 에 살지만 session 이 아니다. 모양으로 알아보아야 기동 보정이
 * 그 칸만 포인터 행으로 옮기고, 계정 삭제가 session 목록과 따로 거둔다.
 */
class ChannelPointerKeyIsNotASessionTest {

    @Test
    void channelPointerKeysAreRecognisedByTheirShape() {
        assertThat(QuviBotSessionStore.isChannelPointerKey("mcp:u-1:7")).isTrue();
        assertThat(QuviBotSessionStore.isChannelPointerKey("quvibot:u-1:12")).isTrue();
        assertThat(QuviBotSessionStore.isChannelPointerKey("mcp:u-1:x")).isFalse();
        assertThat(QuviBotSessionStore.isChannelPointerKey("mcp:7")).isFalse();
        assertThat(QuviBotSessionStore.isChannelPointerKey("s-1")).isFalse();
        assertThat(QuviBotSessionStore.isChannelPointerKey(null)).isFalse();
    }
}
