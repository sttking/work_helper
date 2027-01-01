package com.daquv.quvi.config.bootstrap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Oracle 시퀀스 보정이 INCREMENT 를 gap 으로 올린 뒤 NEXTVAL 이 실패해도,
 * 시퀀스의 INCREMENT 는 원래 값으로 돌아가 있다(DDL 은 자동 커밋이라 되돌리지 않으면 gap 으로 남는다).
 */
class SequenceSyncOracleIncrementRestoreTest {

    private static final String SEQ = "SEQ_RESTORE_TEST";
    private static final long ORIGINAL_INCREMENT = 50;

    private Connection h2;

    @BeforeEach
    void setUp() throws Exception {
        h2 = DriverManager.getConnection(
                "jdbc:h2:mem:sequence-sync-oracle-restore;DB_CLOSE_DELAY=-1;MODE=Oracle", "sa", "");
        try (Statement stmt = h2.createStatement()) {
            stmt.execute("DROP SEQUENCE IF EXISTS " + SEQ);
            stmt.execute("CREATE SEQUENCE " + SEQ + " START WITH 1 INCREMENT BY " + ORIGINAL_INCREMENT);
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        try (Statement stmt = h2.createStatement()) {
            stmt.execute("DROP SEQUENCE IF EXISTS " + SEQ);
        }
        h2.close();
    }

    @Test
    void nextvalFailureLeavesOriginalIncrement() throws Exception {
        Connection failingNextval = failNextval(h2);

        assertThatThrownBy(() -> SequenceSyncRunner.stepOracleSequenceByGap(
                failingNextval, SEQ, 9_000, ORIGINAL_INCREMENT))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("NEXTVAL");

        assertThat(incrementOf(SEQ)).isEqualTo(ORIGINAL_INCREMENT);
    }

    @Test
    void successfulStepAdvancesByGapAndRestoresIncrement() throws Exception {
        long before = nextval();

        SequenceSyncRunner.stepOracleSequenceByGap(h2, SEQ, 9_000, ORIGINAL_INCREMENT);

        assertThat(incrementOf(SEQ)).isEqualTo(ORIGINAL_INCREMENT);
        assertThat(nextval()).isEqualTo(before + 9_000 + ORIGINAL_INCREMENT);
    }

    private long nextval() throws Exception {
        try (Statement stmt = h2.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT " + SEQ + ".NEXTVAL FROM DUAL")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long incrementOf(String seq) throws Exception {
        try (Statement stmt = h2.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT INCREMENT FROM INFORMATION_SCHEMA.SEQUENCES WHERE SEQUENCE_NAME = '" + seq + "'")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /** NEXTVAL 조회만 실패시키고(연결 끊김 등) 나머지 문장은 실제 H2 로 보내는 연결. */
    private static Connection failNextval(Connection real) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = invoke(real, method, args);
                    if (!"createStatement".equals(method.getName())) {
                        return result;
                    }
                    Statement statement = (Statement) result;
                    return Proxy.newProxyInstance(
                            Statement.class.getClassLoader(), new Class<?>[]{Statement.class},
                            (p, m, a) -> {
                                if ("executeQuery".equals(m.getName()) && ((String) a[0]).contains("NEXTVAL")) {
                                    throw new SQLException("simulated failure on NEXTVAL");
                                }
                                return invoke(statement, m, a);
                            });
                });
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
