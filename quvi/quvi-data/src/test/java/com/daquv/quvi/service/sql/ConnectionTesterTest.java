package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.repository.DbSourceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 편집분 transient 테스트의 비밀번호 병합 규칙(behavior-level). 저장된 비밀번호는
 * 같은 접속 대상일 때만 채우고, 보내지 않은 연결 방식은 저장된 값으로 채운다. 직결 드라이버가 없는 조합은 저장과 같은 문구로 거절한다.
 *
 * <p>편집 화면은 비밀번호를 {@code "****"} 로 마스킹하므로, 사용자가 pw 를 다시 입력하지 않은 경우
 * ConnectionTester 가 저장된(복호화된) pw 로 실제 접속을 시도해야 한다. 관찰 대상은 실행 경로가
 * 받은 pw 가 아니라 "어떤 pw 로 붙어야 성공/실패하는가" 라는 결과(outcome) — executor 는 올바른
 * pw 일 때만 성공하도록 스텁하고, {@code result.ok()} 로 검증한다({@code verify(mock)} 미사용).</p>
 */
@ExtendWith(MockitoExtension.class)
class ConnectionTesterTest {

    @Mock
    private DbSourceRepository dbConnectionRepository;
    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock
    private BigQueryService bigQueryService;
    @Mock
    private ProxyService proxyService;

    @InjectMocks
    private ConnectionTester connectionTester;

    private DbSource storedWithPw(String pw) {
        return DbSource.builder()
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC)
                .host("stored-host").port(5432).databaseName("db").dbUserId("u")
                .dbUserPw(pw)
                .build();
    }

    private DbSource editedWithPw(String pw) {
        return DbSource.builder()
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC)
                .host("stored-host").port(5432).databaseName("db").dbUserId("u")
                .dbUserPw(pw)
                .build();
    }

    /** JDBC executor 가 특정 pw 일 때만 성공(SELECT 1 통과)하도록 스텁 — 그 외에는 접속 실패. */
    private void executorAcceptsOnlyPassword(String acceptedPw) {
        doAnswer(inv -> {
            DbSource c = inv.getArgument(0);
            if (!acceptedPw.equals(c.getDbUserPw())) {
                throw new RuntimeException("authentication failed for pw");
            }
            return null;
        }).when(jdbcTemplateResolver).testConnection(any());
    }

    @Test
    void maskedPasswordUsesStoredDecryptedPassword() {
        // Given - 저장된 DbSource 의 실제 pw 는 STORED_PW, 편집분은 pw 미입력("****")
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(storedWithPw("STORED_PW")));
        executorAcceptsOnlyPassword("STORED_PW");

        // When - 마스킹 pw 로 편집분 테스트
        ConnectivityTestResult result = connectionTester.test(editedWithPw("****"), 7L, "user1");

        // Then - 저장된 pw 로 붙어 성공
        assertThat(result.ok()).isTrue();
    }

    @Test
    void retypedPasswordUsesNewValueNotStored() {
        // Given - 저장된 pw 는 STORED_PW 이지만 사용자가 NEW_PW 를 새로 입력
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(storedWithPw("STORED_PW")));
        executorAcceptsOnlyPassword("NEW_PW");

        // When
        ConnectivityTestResult result = connectionTester.test(editedWithPw("NEW_PW"), 7L, "user1");

        // Then - 새로 입력한 pw 로 붙어 성공 (저장값으로 덮어쓰지 않음)
        assertThat(result.ok()).isTrue();
    }

    @Test
    void maskedPasswordToAnotherHostIsRefusedWithoutUsingStored() {
        // Given - 편집분이 host 를 바꾸고 pw 는 미입력("****")
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(storedWithPw("STORED_PW")));
        DbSource edited = editedWithPw("****");
        edited.setHost("elsewhere");

        // When
        ConnectivityTestResult result = connectionTester.test(edited, 7L, "user1");

        // Then - 저장된 pw 를 새 host 로 보내지 않고, 다시 입력하라고 답한다
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).isEqualTo(DbSourceService.RETYPE_PASSWORD);
        assertThat(edited.getDbUserPw()).isEqualTo("****");
    }

    @Test
    void maskedPasswordWithoutTheTransportKeepsTheStoredTransportAndPassword() {
        // Given - 저장된 DB Source 는 위임 연결, 편집분은 연결 방식을 보내지 않고 비밀번호도 미입력("****")
        DbSource stored = storedWithPw("STORED_PW");
        stored.setConnectionType(ConnectionType.PROXY);
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(stored));
        DbSource edited = editedWithPw("****");
        edited.setConnectionType(null);

        // When
        ConnectivityTestResult result = connectionTester.test(edited, 7L, "user1");

        // Then - 비밀번호를 다시 묻지 않고, 저장된 위임 연결로 테스트한다
        assertThat(result.ok()).isTrue();
        assertThat(edited.getConnectionType()).isEqualTo(ConnectionType.PROXY);
        assertThat(edited.getDbUserPw()).isEqualTo("STORED_PW");
    }

    @Test
    void movingAFileBasedSourceToAnotherFileNeedsNoPassword() {
        // Given - 파일 기반 DB Source 는 자격증명 칸이 비어 있고, 편집분은 경로만 바꿨다
        DbSource stored = DbSource.builder()
                .dbType(DbType.DUCKDB).connectionType(ConnectionType.JDBC)
                .databaseName("/srv/data/sales.duckdb")
                .build();
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(stored));
        DbSource edited = DbSource.builder()
                .dbType(DbType.DUCKDB).connectionType(ConnectionType.JDBC)
                .databaseName("/srv/data/sales_2026.duckdb").dbUserPw("****")
                .build();

        // When
        ConnectivityTestResult result = connectionTester.test(edited, 7L, "user1");

        // Then - 비밀번호를 다시 묻지 않고 새 경로로 테스트한다
        assertThat(result.ok()).isTrue();
        assertThat(edited.getDbUserPw()).isNull();
    }

    @Test
    void directConnectionWithoutDriverIsRefusedBeforeConnecting() {
        DbSource draft = DbSource.builder()
                .dbType(DbType.TIBERO)
                .connectionType(ConnectionType.JDBC)
                .host("h").port(8629).databaseName("db").dbUserId("u").dbUserPw("pw")
                .build();

        ConnectivityTestResult result = connectionTester.test(draft, null, "user1");

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("TIBERO", "tibero6-jdbc.jar", "PROXY");
    }
}
