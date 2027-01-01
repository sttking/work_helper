package com.daquv.quviagent.db;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import liquibase.integration.spring.SpringLiquibase;

/**
 * The schema of the test contexts, applied by Liquibase once per test run. Every context has an empty in-memory H2 of its own, and
 * applying the whole chain to each one took most of its start. The first context runs the chain as a deployment does;
 * the ones after it get what that run left (tables, seeded rows, sequences, the tracking table), copied by H2's own SCRIPT.
 * The other test JVMs of the same Maven run wait for it and read it from {@code quring.test.schema-dir}, a directory the pom
 * names anew for every run, so a changed changelog is never met by an old copy. Without that property (an IDE), once per JVM.
 *
 * <p>Only an empty in-memory H2 is copied into: a test on a real DBMS ({@link DialectDb}) and a database a test filled before
 * its context run the chain. Tests of the chain itself call Liquibase directly and never pass here.
 */
@Component
class SchemaAppliedOnce implements BeanPostProcessor {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, List<String>> APPLIED = new ConcurrentHashMap<>();
    // The chains this JVM is running on an empty H2 - only their results are kept - with the lock the other JVMs wait on.
    private static final Map<String, Optional<FileChannel>> RUNNING = new ConcurrentHashMap<>();

    @Override
    public Object postProcessBeforeInitialization(Object bean, String name) {
        if (bean instanceof SpringLiquibase liquibase) {
            String changeLog = liquibase.getChangeLog();
            try (Connection conn = liquibase.getDataSource().getConnection(); Statement st = conn.createStatement()) {
                if (emptyInMemoryH2(conn, st)) {
                    List<String> script = APPLIED.get(changeLog);
                    if (script == null) {
                        script = fromAnotherJvm(changeLog);
                    }
                    if (script != null) {
                        APPLIED.put(changeLog, script);
                        for (String sql : script) {
                            st.execute(sql);
                        }
                        liquibase.setShouldRun(false);
                    }
                }
            } catch (SQLException | IOException e) {
                throw new IllegalStateException("could not copy the applied schema into a context's own database", e);
            }
        }
        return bean;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        if (bean instanceof SpringLiquibase liquibase && RUNNING.containsKey(liquibase.getChangeLog())) {
            String changeLog = liquibase.getChangeLog();
            try (Connection conn = liquibase.getDataSource().getConnection(); Statement st = conn.createStatement()) {
                List<String> script = strings(st, "SCRIPT");
                APPLIED.put(changeLog, script);
                Path file = shared(changeLog);
                if (file != null) {
                    JSON.writeValue(file.toFile(), script);
                }
                letGo(changeLog);
            } catch (SQLException | IOException e) {
                throw new IllegalStateException("could not read the schema Liquibase applied", e);
            }
        }
        return bean;
    }

    /** What another JVM of this run left, waiting for one that is at it; null when this JVM is the one to run the chain. */
    private static List<String> fromAnotherJvm(String changeLog) throws IOException {
        letGo(changeLog); // still held only when the chain failed in an earlier context of this JVM
        Path file = shared(changeLog);
        FileChannel lock = null;
        if (file != null) {
            Files.createDirectories(file.getParent());
            lock = FileChannel.open(Path.of(file + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            lock.lock();
            if (Files.exists(file)) {
                lock.close();
                return JSON.readValue(file.toFile(), new TypeReference<List<String>>() { });
            }
        }
        RUNNING.put(changeLog, Optional.ofNullable(lock));
        return null;
    }

    private static void letGo(String changeLog) throws IOException {
        Optional<FileChannel> lock = RUNNING.remove(changeLog);
        if (lock != null && lock.isPresent()) {
            lock.get().close();
        }
    }

    private static Path shared(String changeLog) {
        String dir = System.getProperty("quring.test.schema-dir", "");
        return dir.isEmpty() ? null : Path.of(dir, changeLog.replaceAll("[^A-Za-z0-9.-]", "_") + ".json");
    }

    private static boolean emptyInMemoryH2(Connection conn, Statement st) throws SQLException {
        return conn.getMetaData().getURL().startsWith("jdbc:h2:mem:")
                && strings(st, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'PUBLIC'").isEmpty();
    }

    private static List<String> strings(Statement st, String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        }
        return rows;
    }
}
