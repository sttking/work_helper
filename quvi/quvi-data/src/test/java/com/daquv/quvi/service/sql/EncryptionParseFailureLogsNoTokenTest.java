package com.daquv.quvi.service.sql;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 암호화 표시가 문장을 읽지 못해 거부해도 그 문장의 어느 토큰도 텍스트 로그에 남지 않는다. 파서는 멈춘
 * 자리의 토큰을 메시지에 되풀이하고 그 토큰은 조건 값일 수 있으므로, 실패 줄에는 예외 종류와 길이만 남고 메시지는 호출자에게
 * 돌아가는 거부 사유로만 간다.
 *
 * Rule: DM-I6
 */
@Isolated
class EncryptionParseFailureLogsNoTokenTest {

    /** 조건 값 뒤에 붙어 문장을 깨는 낱말 — 파서는 멈춘 자리의 이 조각을 메시지에 되풀이한다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String MALFORMED = "SELECT acct FROM account WHERE acct = '110-234' " + FRAGMENT + " " + FRAGMENT;

    private final List<Logger> loggers = new ArrayList<>();
    private final List<Level> levelsBefore = new ArrayList<>();
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        for (Class<?> type : List.of(EncWrapper.class, PhysicalSqlGateway.class)) {
            Logger logger = (Logger) LoggerFactory.getLogger(type);
            loggers.add(logger);
            levelsBefore.add(logger.getLevel());
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
        }
    }

    @AfterEach
    void tearDown() {
        for (int i = 0; i < loggers.size(); i++) {
            loggers.get(i).detachAppender(appender);
            loggers.get(i).setLevel(levelsBefore.get(i));
        }
    }

    @Test
    void encryptionMarkingOfMalformedStatementLogsNoToken() {
        EncWrapper.Result result = EncWrapper.wrap(MALFORMED, "postgres", encManifest());

        assertThat(result.isRejected()).isTrue();
        // 거부 사유가 조각을 싣지 않게 되면 아래 단언은 아무것도 지키지 않는다 — 그때는 문장을 바꾼다.
        assertThat(result.rejection()).as("호출자에게 돌아가는 거부 사유는 파서 메시지를 그대로 싣는다").contains(FRAGMENT);
        assertFailureLoggedWithoutFragment();
    }

    @Test
    void physicalSqlRefusedByEncryptionMarkingLogsNoToken() {
        PhysicalSqlGateway.Shaped shaped = gateway().shaped(MALFORMED, proxyConnection(), "u-1",
                SqlExecutionOption.EXECUTE, "test", null);

        assertThat(shaped.rejected()).isTrue();
        assertThat(shaped.rejectReason()).contains(FRAGMENT);
        assertThat(lines()).anyMatch(line -> line.contains("암호화 컬럼 처리 거부"));
        assertFailureLoggedWithoutFragment();
    }

    private static Map<String, Object> encManifest() {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", "acct");
        element.put("column", "acct");
        element.put("enc_key", "PA");
        return Map.of("semantic_tables", List.of(Map.of(
                "name", "account", "node_relation", Map.of("alias", "account"),
                "columns", List.of(element))));
    }

    private static DbSource proxyConnection() {
        return DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
    }

    @SuppressWarnings("unchecked")
    private static PhysicalSqlGateway gateway() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);

        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.manifest()).thenReturn(encManifest());
        when(shaper.encryptionKeys(any())).thenReturn(EncWrapper.Keys.of(encManifest()));
        AccessShapingService shaping = spy(AccessShapingFixtures.sameSource());
        doReturn(Optional.of(shaper)).when(shaping).shaperForConnection(any(), any());
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);
        return new PhysicalSqlGateway(factory, provider);
    }

    private void assertFailureLoggedWithoutFragment() {
        assertThat(lines()).as("읽지 못한 문장의 실패 줄").anyMatch(line -> line.contains("sqlLength="));
        assertThat(lines()).noneMatch(line -> line.contains(FRAGMENT));
    }

    // 실패 줄의 본문과, 붙은 예외가 있으면 그 메시지 사슬까지 — 스택 트레이스도 로그 파일에 그대로 찍힌다.
    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            lines.add(event.getFormattedMessage());
            for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                lines.add(String.valueOf(t.getMessage()));
            }
        }
        return lines;
    }
}
