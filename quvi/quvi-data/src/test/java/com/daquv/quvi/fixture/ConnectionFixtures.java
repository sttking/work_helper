package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ConnectionType;

import static com.daquv.quvi.fixture.TestConstants.*;

/**
 * DbSource 테스트 픽스처
 */
public final class ConnectionFixtures {

    private ConnectionFixtures() {
    }

    public static DbSource createPostgresConnection() {
        return DbSource.builder()
                .id(DB_CONNECTION_ID)
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC)
                .host(DB_HOST)
                .port(DB_PORT)
                .databaseName(DB_NAME)
                .dbUserId(DB_USER)
                .dbUserPw(DB_PASSWORD)
                .status("ACTIVE")
                .build();
    }

    public static DbSource createNewPostgresConnection() {
        return DbSource.builder()
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC)
                .host(DB_HOST)
                .port(DB_PORT)
                .databaseName(DB_NAME)
                .dbUserId(DB_USER)
                .dbUserPw(DB_PASSWORD)
                .status("ACTIVE")
                .build();
    }

    public static DbSource createConnection(Long id, DbType dbType) {
        return DbSource.builder()
                .id(id)
                .dbType(dbType)
                .connectionType(ConnectionType.JDBC)
                .host(DB_HOST)
                .port(DB_PORT)
                .databaseName(DB_NAME)
                .dbUserId(DB_USER)
                .dbUserPw(DB_PASSWORD)
                .status("ACTIVE")
                .build();
    }

    public static DbSource createOracleConnection() {
        return DbSource.builder()
                .id(2L)
                .dbType(DbType.ORACLE)
                .connectionType(ConnectionType.JDBC)
                .host(DB_HOST)
                .port(1521)
                .databaseName(DB_NAME)
                .schemaName("ORCL")
                .dbUserId(DB_USER)
                .dbUserPw(DB_PASSWORD)
                .status("ACTIVE")
                .build();
    }

    public static DbSource createMysqlConnection() {
        return DbSource.builder()
                .id(3L)
                .dbType(DbType.MYSQL)
                .connectionType(ConnectionType.JDBC)
                .host(DB_HOST)
                .port(3306)
                .databaseName(DB_NAME)
                .dbUserId(DB_USER)
                .dbUserPw(DB_PASSWORD)
                .status("ACTIVE")
                .build();
    }

    public static DbSource createMssqlConnection() {
        return DbSource.builder()
                .id(4L)
                .dbType(DbType.MSSQL)
                .connectionType(ConnectionType.JDBC)
                .host(DB_HOST)
                .port(1433)
                .databaseName(DB_NAME)
                .dbUserId(DB_USER)
                .dbUserPw(DB_PASSWORD)
                .status("ACTIVE")
                .build();
    }

    /**
     * PROXY transport + POSTGRESQL dialect (기본 fallback). 새 schema 기준.
     */
    public static DbSource createProxyConnection() {
        return DbSource.builder()
                .id(5L)
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY)
                .host("http://api.example.com")
                .port(8080)
                .dbUserId("api-user")
                .dbUserPw("Bearer token123")
                .status("ACTIVE")
                .build();
    }

    /**
     * PROXY transport + 임의 dialect. 호출 시 dbType enum을 직접 받는다.
     */
    public static DbSource createProxyConnectionWithDbType(DbType dbType) {
        return DbSource.builder()
                .id(5L)
                .dbType(dbType)
                .connectionType(ConnectionType.PROXY)
                .host("http://api.example.com")
                .port(8080)
                .dbUserId("api-user")
                .dbUserPw("Bearer token123")
                .status("ACTIVE")
                .build();
    }
}
