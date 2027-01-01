package com.daquv.quvi.config;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration;
import org.springframework.boot.autoconfigure.liquibase.LiquibaseProperties;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.sql.DataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Locks two claims: a Liquibase lock held by a live instance is never cleared, only one older than the bound; and
 * every {@code spring.liquibase.*} key a deployment sets reaches the migration, not only the ones this class reads.
 */
class LiquibaseLockReleaseConfigTest {

    private JdbcDataSource dataSource;
    private final LiquibaseProperties properties = new LiquibaseProperties();

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:liquibase_lock_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE DATABASECHANGELOGLOCK (ID INT PRIMARY KEY, LOCKED BOOLEAN NOT NULL,"
                    + " LOCKGRANTED TIMESTAMP, LOCKEDBY VARCHAR(255))");
        }
    }

    @Test
    void keepsRecentLockAndReleasesOldLock() throws Exception {
        insertLock(1, Instant.now().minus(Duration.ofMinutes(5)));
        insertLock(2, Instant.now().minus(Duration.ofMinutes(90)));

        LiquibaseLockReleaseConfig.releaseStaleLock(dataSource, properties, 30);

        assertThat(isLocked(1)).isTrue();
        assertThat(isLocked(2)).isFalse();
    }

    @Test
    @Timeout(60)
    void releasesStaleLockBeforeBootMigrationAndKeepsEveryBoundKey() throws Exception {
        insertLock(1, Instant.now().minus(Duration.ofMinutes(90)));

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class,
                        LiquibaseAutoConfiguration.class))
                .withUserConfiguration(LiquibaseLockReleaseConfig.class)
                .withBean(DataSource.class, () -> dataSource)
                .withPropertyValues(
                        "spring.liquibase.change-log=classpath:liquibase-empty-changelog.xml",
                        "spring.liquibase.liquibase-schema=PUBLIC",
                        "spring.liquibase.tag=release_tag")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    SpringLiquibase liquibase = context.getBean(SpringLiquibase.class);
                    assertThat(liquibase.getLiquibaseSchema()).isEqualTo("PUBLIC");
                    assertThat(liquibase.getTag()).isEqualTo("release_tag");
                });
        assertThat(isLocked(1)).isFalse();
    }

    // Liquibase stamps LOCKGRANTED with the DB clock (SYSTIMESTAMP, NOW(), GETDATE()) while the Oracle/MySQL/MSSQL
    // drivers convert Timestamps in the JVM zone, so a DB host in another zone must neither make a fresh lock look
    // stale nor a dead one look fresh.
    @ParameterizedTest
    @ValueSource(ints = {-9, 9})
    void agesLockByDatabaseClockWhenDriverConvertsInAnotherZone(int dbHoursAheadOfJvm) throws Exception {
        insertLockByDatabaseClock(1, 5);
        insertLockByDatabaseClock(2, 90);

        DataSource driver = convertingInZoneOffBy(DataSource.class, dataSource, Duration.ofHours(dbHoursAheadOfJvm));
        LiquibaseLockReleaseConfig.releaseStaleLock(driver, properties, 30);

        assertThat(isLocked(1)).isTrue();
        assertThat(isLocked(2)).isFalse();
    }

    // H2 converts Timestamps in the zone its clock runs in; shifting every Timestamp that crosses JDBC makes it
    // behave like a driver converting in a zone dbAhead behind the DB clock's.
    private static <T> T convertingInZoneOffBy(Class<T> type, Object target, Duration dbAhead) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("setTimestamp") && args[1] instanceof Timestamp t) {
                args[1] = Timestamp.from(t.toInstant().minus(dbAhead));
            }
            Object result;
            try {
                result = method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            if (result instanceof Timestamp t) {
                return Timestamp.from(t.toInstant().plus(dbAhead));
            }
            Class<?> returned = method.getReturnType();
            boolean jdbcHop = returned == Connection.class || returned == PreparedStatement.class
                    || returned == ResultSet.class;
            return jdbcHop && result != null ? convertingInZoneOffBy(returned, result, dbAhead) : result;
        };
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private void insertLockByDatabaseClock(int id, int minutesAgo) throws Exception {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO DATABASECHANGELOGLOCK VALUES"
                     + " (?, TRUE, DATEADD(MINUTE, ?, LOCALTIMESTAMP), 'host')")) {
            ps.setInt(1, id);
            ps.setInt(2, -minutesAgo);
            ps.executeUpdate();
        }
    }

    private void insertLock(int id, Instant granted) throws Exception {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO DATABASECHANGELOGLOCK VALUES (?, TRUE, ?, 'host')")) {
            ps.setInt(1, id);
            ps.setTimestamp(2, Timestamp.from(granted));
            ps.executeUpdate();
        }
    }

    private boolean isLocked(int id) throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT LOCKED FROM DATABASECHANGELOGLOCK WHERE ID = " + id)) {
            rs.next();
            return rs.getBoolean(1);
        }
    }
}
