package com.daquv.quvi.service.sql;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import com.daquv.quvi.client.egress.EndpointHealth;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * 이중화 후보 하나에 묶인 풀의 접속 획득을 지켜본다 — 연결 단계에서 실패하면 그 후보를 제외로, 성공하면 복귀로 알린다. 풀을 쓰는
 * 모든 경로가 이것을 지나므로 호출부마다 관찰을 심지 않는다.
 */
final class EndpointHealthDataSource extends DelegatingDataSource {

    private final DbSourceEndpoints.Target target;

    EndpointHealthDataSource(DataSource delegate, DbSourceEndpoints.Target target) {
        super(delegate);
        this.target = target;
    }

    @Override
    public Connection getConnection() throws SQLException {
        try {
            Connection connection = super.getConnection();
            EndpointHealth.shared().reportSuccess(target.probeKey());
            return connection;
        } catch (SQLException e) {
            DbSourceEndpoints.observeFailure(target, e);
            throw e;
        }
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        try {
            Connection connection = super.getConnection(username, password);
            EndpointHealth.shared().reportSuccess(target.probeKey());
            return connection;
        } catch (SQLException e) {
            DbSourceEndpoints.observeFailure(target, e);
            throw e;
        }
    }
}
