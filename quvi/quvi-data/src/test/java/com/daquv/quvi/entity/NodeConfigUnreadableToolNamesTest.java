package com.daquv.quvi.entity;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 (#2551) JSON 배열이 아닌 tool_names 가 log 한 줄 없이 "도구 없음" 으로 읽혀, tool-calling
 * node 가 도구 없이 돌아도 원인이 어디에도 남지 않았다. 읽지 못한 값은 node 를 밝힌 WARN 을 남긴다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class NodeConfigUnreadableToolNamesTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(NodeConfig.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void unreadableToolNames_readAsNoTools_andWarnNamingTheNode() {
        NodeConfig nc = NodeConfig.builder()
                .id(42L).universeId(1L).versionId(10L).nodeType(NodeType.SQL_AGENT)
                .toolNames("[\"GetTableSchema\", \"Execu")
                .build();

        assertThat(nc.getToolNameList()).isEmpty();
        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == Level.WARN)
                .singleElement()
                .extracting(ILoggingEvent::getFormattedMessage)
                .satisfies(msg -> assertThat(msg).contains("id=42", "SQL_AGENT", "GetTableSchema"));
    }

    @Test
    void readableOrEmptyToolNames_leaveNoWarn() {
        NodeConfig nc = NodeConfig.builder().nodeType(NodeType.SQL_AGENT).build();
        nc.setToolNameList(List.of("GetTableSchema"));
        assertThat(nc.getToolNameList()).containsExactly("GetTableSchema");
        nc.setToolNameList(List.of());
        assertThat(nc.getToolNameList()).isEmpty();

        assertThat(appender.list).noneMatch(e -> e.getLevel() == Level.WARN);
    }
}
