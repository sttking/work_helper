package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 코멘트 조회가 막히면 연결·스키마마다 WARN 은 한 줄이다. 기본 로그 레벨에서 코멘트가 통째로 비는
 * 까닭이 남되, 표마다 되풀이되는 같은 실패가 WARN 을 덮지 않는다. 코멘트가 막혀도 컬럼 목록은 그대로 돌아오고, 그 컬럼은
 * "코멘트 없음" 이 아니라 못 읽은 것으로 표시된다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡는다.
 */
@Isolated
class CommentFailureWarnOnceTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(AbstractJdbcIntrospectionStrategy.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void repeatedColumnCommentFailuresWarnOncePerConnectionAndSchema() throws Exception {
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        Connection connection = commentQueryDeniedConnection();
        DbSource source = DbSource.builder().id(1L).dbType(DbType.MYSQL).databaseName("db").build();
        when(resolver.introspect(eq(source), any())).thenAnswer(inv -> {
            ConnectionCallback<Object> cb = inv.getArgument(1);
            return cb.doInConnection(connection);
        });
        InformationSchemaIntrospectionStrategy strategy = new InformationSchemaIntrospectionStrategy(resolver);

        for (String table : List.of("t1", "t2", "t3")) {
            List<DbColumnMetadataDto> cols = strategy.listColumns(source, table, "s1");
            assertThat(cols).extracting(DbColumnMetadataDto::getColumnName).containsExactly("c1");
            assertThat(cols).allMatch(DbColumnMetadataDto::isCommentUnread);
        }
        strategy.listColumns(source, "t1", "s2");

        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .hasSize(2)
                .anySatisfy(m -> assertThat(m).contains("schema=s1").contains("permission denied"))
                .anySatisfy(m -> assertThat(m).contains("schema=s2"));
        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.DEBUG).hasSize(2);
    }

    // 컬럼 조회는 한 행을 돌려주고, 코멘트 조회(COLUMN_COMMENT)는 권한 부족으로 실패하는 연결.
    private static Connection commentQueryDeniedConnection() throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("COLUMN_COMMENT")) {
                throw new SQLException("permission denied");
            }
            ResultSet rs = mock(ResultSet.class);
            when(rs.next()).thenReturn(true, false);
            when(rs.getString("column_name")).thenReturn("c1");
            when(rs.getString("data_type")).thenReturn("int");
            PreparedStatement ps = mock(PreparedStatement.class);
            when(ps.executeQuery()).thenReturn(rs);
            return ps;
        });
        return connection;
    }
}
