package com.daquv.quvi.service.document;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 고객 DB 가 Document Query 의 읽기를 거부해도 그 거부 원문은 텍스트 로그에 남지 않는다. DB 오류는 문장
 * 조각과 조건 값을 되풀이하므로 정합·DOCUMENT_READ 의 실패 줄에는 원문 길이와 SQLState 만 남고, 원문은 문장 상태에만 가고
 * agent 에 돌아가는 거절에도 실리지 않는다.
 *
 * Rule: DM-I6
 */
@Isolated
class DocumentReadFailureLogsNoDbRefusalTextTest {

    private static final long UNIVERSE = 1L;
    private static final long QUERY = 9L;
    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "invalid input syntax: WHERE name = '" + FRAGMENT + "'";

    private final List<Logger> loggers = List.of(
            (Logger) LoggerFactory.getLogger(DocumentReconcileService.class),
            (Logger) LoggerFactory.getLogger(DocumentIndexService.class));
    private final List<Level> levelsBefore = new ArrayList<>();
    private ListAppender<ILoggingEvent> appender;
    private DocumentQuery query;
    private DocumentReadFailure refusal;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        for (Logger logger : loggers) {
            levelsBefore.add(logger.getLevel());
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
        }
        query = DocumentQuery.builder().id(QUERY).ref(QUERY).universeId(UNIVERSE).versionId(100L).name("thread")
                .keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build();
        refusal = new DocumentReadFailure(DocumentReadFailure.Kind.CUSTOMER_DB, RAW_ERROR,
                new SQLException(RAW_ERROR, "42601", 7));
    }

    @AfterEach
    void tearDown() {
        for (int i = 0; i < loggers.size(); i++) {
            loggers.get(i).detachAppender(appender);
            loggers.get(i).setLevel(levelsBefore.get(i));
        }
    }

    @Test
    void aRefusedEnumerationIsLoggedByLengthAndSqlStateButItsTextStaysInTheStatementStatus() throws Exception {
        DocumentQueryReader reader = mock(DocumentQueryReader.class);
        when(reader.locate(any(DocumentQuery.class))).thenThrow(refusal);
        DocumentQueryStatusService statusService = mock(DocumentQueryStatusService.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentReconcileService service = new DocumentReconcileService(mock(DocumentQueryRepository.class),
                mock(DocumentVersions.class), documentRepository, mock(DocumentEntryRepository.class), reader,
                statusService, new DocumentSet(documentRepository), 10, 1);

        service.reconcile(query);

        verify(statusService).record(QUERY, DocumentQuery.STATUS_FAILED, RAW_ERROR);
        assertThat(lines()).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length())
                        && line.contains("sqlState=42601") && line.contains("vendorCode=7"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void aRefusedDocumentReadIsLoggedByLengthAndSqlStateAndItsTextNeverReachesTheAgent() throws Exception {
        DocumentContentSource content = mock(DocumentContentSource.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(100L);
        DocumentEntries entries = new DocumentEntries(documentRepository, mock(DocumentEntryRepository.class), versions);
        DocumentIndexService service = new DocumentIndexService(documentRepository, entries,
                mock(DocumentReconcileService.class), content, mock(DocumentSqlRunner.class));
        Document document = Document.builder().universeId(UNIVERSE).name("thread#1.md")
                .sourceRef(new DocumentKey(UNIVERSE, QUERY, List.<Object>of(1)).toJson()).build();
        ReflectionTestUtils.setField(document, "documentId", 1L);
        when(documentRepository.findByUniverseIdAndRetiredAtIsNull(UNIVERSE)).thenReturn(List.of(document));
        when(content.fetch(document)).thenThrow(refusal);

        assertThatThrownBy(() -> service.read(UNIVERSE, null, "thread#1.md", 0, null, 100))
                .isInstanceOf(DocumentIndexService.DocumentReadRefusal.class)
                .hasMessageNotContaining(FRAGMENT);

        assertThat(lines()).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length())
                        && line.contains("sqlState=42601"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        return lines;
    }
}
