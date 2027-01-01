package com.daquv.quvi.service.sql;

/** DB Source 별 실행 경로를 붙드는 bean — {@link ConnectionPoolSweeper} 가 모두 찾아 대조한다. */
public interface ConnectionPoolHolder {

    ConnectionPoolCache<?> connectionPools();
}
