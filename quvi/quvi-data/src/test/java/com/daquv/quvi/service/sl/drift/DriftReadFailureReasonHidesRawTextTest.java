package com.daquv.quvi.service.sl.drift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.introspection.InformationSchemaService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: invariant — Drift Watch 가 DB Source 의 table 목록을 읽지 못하면 Drift 탭에 나가는 읽기 사유는 정해진 문구와 오류 ID
 * 뿐이고, 드라이버·연결의 원문은 같은 ID 를 실은 ERROR log 줄에만 있다. 사람이 고칠 거절(4xx)의 문장은 그대로 남는다.
 *
 * Rule: SS-I9
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class DriftReadFailureReasonHidesRawTextTest {

    private static final String RAW = "FATAL: password authentication failed for user \"svc\" at 10.0.0.5:5432";
    private static final Pattern ERROR_ID = Pattern.compile("\\(오류 ID: ([0-9a-f-]{36})\\)$");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 3, 0);
    private static final UniverseSourceDto SOURCE =
            UniverseSourceDto.builder().universeSourceId(51L).dbConnectionId(11L).connectionType("JDBC").build();

    private final DriftDetector detector = new DriftDetector(mock(InformationSchemaService.class));

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attach() {
        logger = (Logger) LoggerFactory.getLogger(DriftDetector.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    @Test
    void theShownReasonIsTheFixedWordingWithTheIdOfTheErrorLineHoldingTheRawText() {
        DriftRead read = readFailingWith(new IllegalStateException(RAW));

        assertThat(read.getResult()).isEqualTo(DriftReadResult.FAILED);
        assertThat(read.getReason()).doesNotContain("10.0.0.5").doesNotContain("svc");
        Matcher id = ERROR_ID.matcher(read.getReason());
        assertThat(id.find()).as("사유는 찾을 log 줄을 가리켜야 한다: %s", read.getReason()).isTrue();
        assertThat(appender.list)
                .as("원문을 남긴 ERROR 줄이 사유와 같은 ID 를 싣는다")
                .anySatisfy(line -> {
                    assertThat(line.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(line.getFormattedMessage()).contains(id.group(1));
                    assertThat(line.getThrowableProxy().getMessage()).isEqualTo(RAW);
                });
    }

    @Test
    void aRefusalThePersonCanActOnKeepsItsSentence() {
        String sentence = "DB Source 를 찾을 수 없습니다";

        DriftRead read = readFailingWith(new BusinessException(HttpStatus.NOT_FOUND, sentence));

        assertThat(read.getReason()).isEqualTo(sentence);
    }

    private DriftRead readFailingWith(RuntimeException failure) {
        DriftDetector.Catalog catalog = new DriftDetector.Catalog() {
            @Override
            public List<DbTableMetadataDto> tables(String schema) {
                throw failure;
            }

            @Override
            public List<DbColumnMetadataDto> columns(String tableName, String schema) {
                throw failure;
            }
        };
        SemanticTable orders = SemanticTable.builder().versionId(1L).universeSourceId(51L).name("orders")
                .tableName("orders").build();
        return detector.observe(SOURCE, catalog, List.of(orders), Map.of(), m -> Optional.empty(), NOW).read();
    }
}
