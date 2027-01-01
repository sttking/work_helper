package com.daquv.quvi.service.pipeline;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.function.Predicate;

/** 시험 받침 — 고른 문장에서만 오류를 내는 연결. 그 밖은 감싼 연결이 그대로 한다. */
final class FailingConnection {

    private FailingConnection() {
    }

    /** {@code createStatement()} 로 낸 문장 중 {@code when} 에 맞는 것이 {@code sqlState} 의 오류로 실패한다. */
    static Connection failing(Connection real, Predicate<String> when, String sqlState) {
        return (Connection) Proxy.newProxyInstance(FailingConnection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    Object out = invoke(real, method, args);
                    if (method.getName().equals("createStatement") && out instanceof Statement st) {
                        return statement(st, when, sqlState);
                    }
                    return out;
                });
    }

    private static Statement statement(Statement real, Predicate<String> when, String sqlState) {
        return (Statement) Proxy.newProxyInstance(FailingConnection.class.getClassLoader(),
                new Class<?>[]{Statement.class}, (proxy, method, args) -> {
                    if (args != null && args.length > 0 && args[0] instanceof String sql
                            && method.getName().startsWith("execute") && when.test(sql)) {
                        throw new SQLException("시험이 낸 오류: " + sql, sqlState);
                    }
                    return invoke(real, method, args);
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
