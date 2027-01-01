package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the first start carries each Universe's earlier chat surface floors for the four spots quring has a screen
 * for to that Universe's floor on quring, so the same person sees or misses the same spot as before; a spot the earlier
 * Universe left unset keeps its default, a floor a person already set is never overwritten, a second start changes
 * nothing, a result export with no value of its own takes the one stored for the single export spot it was split from,
 * floors for spots quring has no screen for are only counted, and no value reaches a log line.
 *
 * Rule: LLM-I27, CW-I13
 */
// 로그를 붙잡는다 — 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@SpringBootTest
class ChatFloorsImportTest {

    @Autowired
    private ChatFloorsImport step;
    @Autowired
    private ChatSurfaceFloors floors;
    @Autowired
    private JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void anEarlierQuvi() {
        clear();
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, chat_surface_floors) VALUES (7, ?)",
                "{\"sqlEditor\":\"NONE\",\"imageAttachment\":\"ANY_ROLE\",\"downloadCsv\":\"SYSTEM_ADMIN\","
                        + "\"resultExport\":\"nonsense\"}");
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, chat_surface_floors) VALUES (8, ?)",
                "{\"resultExport\":\"EVERYONE\"}");
        jdbc.update("INSERT INTO quvi_universe_config (universe_id) VALUES (9)");
        logs.start();
        logger = (Logger) LoggerFactory.getLogger(ChatFloorsImport.class);
        logger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
        clear();
    }

    @Test
    void eachUniversesFloorForASpotQuringHasIsCarriedAndTheRestKeepTheirDefault() {
        assertThat(step.run()).isTrue();

        assertThat(floors.floor(7L, ChatSurface.SQL_EDITOR)).isEqualTo(ChatUiFloor.NONE);
        assertThat(floors.floor(7L, ChatSurface.IMAGE_ATTACHMENT)).isEqualTo(ChatUiFloor.ANY_ROLE);
        // 모르는 이름은 옮기지 않아 그 자리의 기본값이 선다.
        assertThat(floors.floor(7L, ChatSurface.RESULT_EXPORT)).isEqualTo(ChatSurface.RESULT_EXPORT.defaultFloor());
        assertThat(floors.floor(8L, ChatSurface.RESULT_EXPORT)).isEqualTo(ChatUiFloor.EVERYONE);
        assertThat(floors.floor(8L, ChatSurface.SQL_EDITOR)).isEqualTo(ChatSurface.SQL_EDITOR.defaultFloor());
        assertThat(floors.floor(9L, ChatSurface.SQL_EDITOR)).isEqualTo(ChatSurface.SQL_EDITOR.defaultFloor());
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("carried 3 chat surface floor(s)") && m.contains("1 floor(s) for spots"))
                .noneMatch(m -> m.contains("SYSTEM_ADMIN") || m.contains("ANY_ROLE"));
    }

    @Test
    void aResultExportWithNoValueOfItsOwnTakesTheOneStoredUnderTheEarlierExportSpot() {
        store(10, "{\"dataExport\":\"NONE\"}");
        store(11, "{\"dataExport\":\"EVERYONE\",\"resultExport\":null}");
        store(12, "{\"dataExport\":\"EVERYONE\",\"resultExport\":\"SYSTEM_ADMIN\"}");
        store(13, "{\"resultExport\":\"nonsense\",\"dataExport\":\"EVERYONE\"}");

        step.run();

        assertThat(floors.floor(10L, ChatSurface.RESULT_EXPORT)).isEqualTo(ChatUiFloor.NONE);
        assertThat(floors.floor(11L, ChatSurface.RESULT_EXPORT)).isEqualTo(ChatUiFloor.EVERYONE);
        assertThat(floors.floor(12L, ChatSurface.RESULT_EXPORT)).isEqualTo(ChatUiFloor.SYSTEM_ADMIN);
        assertThat(floors.floor(13L, ChatSurface.RESULT_EXPORT)).isEqualTo(ChatSurface.RESULT_EXPORT.defaultFloor());
    }

    @Test
    void aFloorAPersonAlreadySetIsKeptAndASecondStartChangesNothing() {
        floors.change("sam", 7L, ChatSurface.SQL_EDITOR, "EVERYONE");

        step.run();
        assertThat(floors.floor(7L, ChatSurface.SQL_EDITOR)).isEqualTo(ChatUiFloor.EVERYONE);

        jdbc.update("DELETE FROM quring_audit_log");
        step.run();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class)).isZero();
        assertThat(floors.floor(7L, ChatSurface.IMAGE_ATTACHMENT)).isEqualTo(ChatUiFloor.ANY_ROLE);
    }

    private void store(long universeId, String floorsJson) {
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, chat_surface_floors) VALUES (?, ?)", universeId,
                floorsJson);
    }

    private void clear() {
        jdbc.update("DELETE FROM quvi_universe_config");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'chatUi.%'");
        jdbc.update("DELETE FROM quring_audit_log");
    }
}
