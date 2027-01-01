package com.daquv.quvi.config;

import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.datatype.DataTypeFactory;
import liquibase.exception.DatabaseException;
import liquibase.integration.spring.SpringLiquibase;
import liquibase.sqlgenerator.core.CreateDatabaseChangeLogLockTableGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.liquibase.LiquibaseProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Locale;

@Slf4j
@Configuration
public class LiquibaseLockReleaseConfig {

    // why — Boot's own SpringLiquibase is kept and only hooked: a hand-built one has to copy every spring.liquibase.*
    // key by hand, and a key it forgets is accepted and then ignored (liquibase-schema, tag, url ...).
    // static: a BeanPostProcessor bean must not pull this configuration class in early.
    @Bean
    public static BeanPostProcessor staleLockReleasingLiquibasePostProcessor(
            ObjectProvider<LiquibaseProperties> properties,
            @Value("${quvi.liquibase.stale-lock-minutes:30}") long staleLockMinutes) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                // before afterPropertiesSet, which is where SpringLiquibase takes the lock and migrates
                if (bean instanceof SpringLiquibase liquibase) {
                    LiquibaseProperties props = properties.getObject();
                    if (props.isEnabled()) {
                        releaseStaleLock(liquibase.getDataSource(), props, staleLockMinutes);
                    }
                }
                return bean;
            }
        };
    }

    // A lock younger than the bound may belong to another instance that is migrating right now
    // (active/active start-up), so only a lock older than the bound counts as left by a killed process.
    static void releaseStaleLock(DataSource dataSource, LiquibaseProperties properties, long staleMinutes) {
        String lockTable = properties.getDatabaseChangeLogLockTable();
        // Liquibase keeps its own tables in liquibase-schema when it is set, else in default-schema
        String schema = properties.getLiquibaseSchema() != null && !properties.getLiquibaseSchema().isBlank()
                ? properties.getLiquibaseSchema()
                : properties.getDefaultSchema();

        try (Connection conn = dataSource.getConnection()) {
            if (!tableExists(conn, schema, lockTable)) {
                log.debug("[LiquibaseLockRelease] Lock table '{}' does not exist yet - skipping", lockTable);
                return;
            }

            String qualifiedTable = (schema != null && !schema.isBlank())
                    ? schema + "." + lockTable
                    : lockTable;

            // The cutoff comes from the DB clock that wrote LOCKGRANTED, not the JVM clock: a DB host in another time
            // zone would otherwise make a fresh lock look hours old (released mid-migration) or a dead one never stale.
            String dbNow = lockGrantedClock(conn);
            // LOCKED is boolean on PostgreSQL/H2 and number on Oracle - a bound boolean fits both
            Timestamp cutoff = null;
            try (PreparedStatement select = conn.prepareStatement(
                    "SELECT LOCKEDBY, LOCKGRANTED, " + dbNow + " FROM " + qualifiedTable + " WHERE LOCKED = ?")) {
                select.setBoolean(1, true);
                try (ResultSet rs = select.executeQuery()) {
                    while (rs.next()) {
                        if (cutoff == null) {
                            cutoff = Timestamp.from(rs.getTimestamp(3).toInstant()
                                    .minus(Duration.ofMinutes(staleMinutes)));
                        }
                        Timestamp granted = rs.getTimestamp(2);
                        if (granted != null && granted.before(cutoff)) {
                            log.warn("[LiquibaseLockRelease] Releasing lock in '{}' held by '{}' since {}",
                                    qualifiedTable, rs.getString(1), granted);
                        }
                    }
                }
            }
            if (cutoff == null) {
                log.debug("[LiquibaseLockRelease] No stale locks found in '{}'", qualifiedTable);
                return;
            }

            String where = " WHERE LOCKED = ? AND LOCKGRANTED < ?";
            try (PreparedStatement update = conn.prepareStatement(
                    "UPDATE " + qualifiedTable
                            + " SET LOCKED = ?, LOCKGRANTED = NULL, LOCKEDBY = NULL" + where)) {
                update.setBoolean(1, false);
                update.setBoolean(2, true);
                update.setTimestamp(3, cutoff);
                int updated = update.executeUpdate();
                if (updated > 0) {
                    log.warn("[LiquibaseLockRelease] Released {} stale lock(s) older than {} min from '{}'",
                            updated, staleMinutes, qualifiedTable);
                } else {
                    log.debug("[LiquibaseLockRelease] No stale locks found in '{}'", qualifiedTable);
                }
            }
        } catch (Exception e) {
            log.warn("[LiquibaseLockRelease] Failed to check/release lock in '{}': {}", lockTable, e.toString());
        }
    }

    // Liquibase stamps LOCKGRANTED with this DB function into a column of this type; reading the clock cast to the
    // same type puts it and LOCKGRANTED in one time zone (Oracle SYSTIMESTAMP carries a zone, the column does not),
    // and the cutoff bound back as that type converts the same way.
    private static String lockGrantedClock(Connection conn) throws SQLException, DatabaseException {
        boolean autoCommit = conn.getAutoCommit();
        try {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(conn));
            return new LockTableColumns().lockGrantedClock(database);
        } finally {
            // attaching a Liquibase Database switches the connection's auto-commit, and the release must commit
            conn.setAutoCommit(autoCommit);
        }
    }

    private static final class LockTableColumns extends CreateDatabaseChangeLogLockTableGenerator {
        String lockGrantedClock(Database database) {
            String type = DataTypeFactory.getInstance()
                    .fromDescription(getDateTimeTypeString(database), database)
                    .toDatabaseDataType(database)
                    .toSql();
            return "CAST(" + database.getCurrentDateTimeFunction() + " AS " + type + ")";
        }
    }

    private static boolean tableExists(Connection conn, String schema, String tableName) throws Exception {
        DatabaseMetaData meta = conn.getMetaData();

        try (ResultSet rs = meta.getTables(null, schema, tableName, new String[]{"TABLE"})) {
            if (rs.next()) {
                return true;
            }
        }

        // Oracle stores metadata in uppercase
        try (ResultSet rs = meta.getTables(null,
                schema != null ? schema.toUpperCase(Locale.ROOT) : null,
                tableName.toUpperCase(Locale.ROOT),
                new String[]{"TABLE"})) {
            return rs.next();
        }
    }
}
