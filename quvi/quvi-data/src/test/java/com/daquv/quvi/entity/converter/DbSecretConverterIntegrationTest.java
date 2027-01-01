package com.daquv.quvi.entity.converter;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.atrest.SecretCipher;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — db_user_pw 는 at-rest 암호문으로 저장되고 평문은 컬럼에 남지 않는다
 * + 점진 전환(legacy 평문 행은 read tolerance 로 손상 없이 읽힌다)
 * + marker 가 있는데 복호에 실패하면 회전/손상이므로 fail-loud 다(silent 평문 fallback 금지)
 * + 열 수 없는 marker 값은 불러오기·다른 칸 저장·새 비밀번호 저장을 막지 않고, 비밀번호를 소비처에 넘기는 읽기만 실패한다
 * + 운영자가 평문 행을 그대로 다시 저장하면(비밀번호 칸은 가려진 채) 그 행이 암호문으로 바뀐다 — 전환의 유일한 길이다.
 *
 * <p>DB-거주 비밀의 app-level 암호화(SecretCipher/converter)가 T1·T3·T4 를 막는다는 표준 결정을
 * 실행 가능한 형태로 잠근다. 소비처는 평문을 받고, DB 에는 평문이 절대 남지 않아야 한다.
 *
 * Rule: SEC-A3, SEC-C1, SEC-C2, SEC-I1, SEC-I6
 */
class DbSecretConverterIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private DbSourceRepository repository;

    @Autowired
    private SecretCipher secretCipher;

    @Autowired
    private DbSourceService dbConnectionService;

    @PersistenceContext
    private EntityManager em;

    private static final String PLAINTEXT = "secret-pw-123";

    @Test
    void dbUserPw_storedAsCiphertext_butConsumedAsPlaintext() {
        // Given — 평문 비번으로 connection 저장 (converter 가 INSERT 시 암호화)
        Long id = repository.save(newConnection(PLAINTEXT)).getId();
        em.flush();

        // When — 원시 컬럼값을 converter 우회로 직접 읽음
        String rawStored = (String) em.createNativeQuery(
                        "SELECT db_user_pw FROM quvi_db_connections WHERE id = :id")
                .setParameter("id", id)
                .getSingleResult();

        // Then — 저장된 값은 평문이 아니고(암호문), 같은 키로 복호하면 원문
        assertThat(rawStored).isNotEqualTo(PLAINTEXT);
        assertThat(secretCipher.decrypt(rawStored)).isEqualTo(PLAINTEXT);

        // And — 엔티티 재로딩 시 소비처(JdbcTemplateResolver 등)는 평문을 받는다
        em.clear();
        DbSource reloaded = repository.findById(id).orElseThrow();
        assertThat(reloaded.getDbUserPw()).isEqualTo(PLAINTEXT);
    }

    @Test
    void legacyPlaintextRow_isReadTolerated() {
        // Given — 암호화 도입 전 평문 행을 모사 (converter 우회 raw write)
        Long id = repository.save(newConnection(PLAINTEXT)).getId();
        em.flush();
        em.createNativeQuery("UPDATE quvi_db_connections SET db_user_pw = :pw WHERE id = :id")
                .setParameter("pw", "legacy-plaintext")
                .setParameter("id", id)
                .executeUpdate();

        // When — 재로딩 (복호 실패 → 원문 그대로)
        em.clear();
        DbSource reloaded = repository.findById(id).orElseThrow();

        // Then — 평문이 손상 없이 읽힌다 (점진 전환)
        assertThat(reloaded.getDbUserPw()).isEqualTo("legacy-plaintext");
    }

    @Test
    void reSavingALegacyPlaintextRowUnchanged_sealsIt() {
        Long id = repository.save(newConnection(PLAINTEXT)).getId();
        em.flush();
        em.createNativeQuery("UPDATE quvi_db_connections SET db_user_pw = :pw WHERE id = :id")
                .setParameter("pw", "legacy-plaintext")
                .setParameter("id", id)
                .executeUpdate();
        em.clear();

        // 화면은 비밀번호를 가린 채 보낸다 — 저장된 값을 그대로 쓴다. 다른 칸도 바뀌지 않았다.
        DbSource unchanged = newConnection("****");
        dbConnectionService.updateConnection(null, id, unchanged);
        em.flush();

        String rawStored = (String) em.createNativeQuery("SELECT db_user_pw FROM quvi_db_connections WHERE id = :id")
                .setParameter("id", id)
                .getSingleResult();
        assertThat(SecretCipher.isMarked(rawStored)).as("다시 저장한 평문 행은 봉인된다").isTrue();
        assertThat(secretCipher.decrypt(rawStored)).isEqualTo("legacy-plaintext");
    }

    @Test
    void markedCiphertext_undecryptable_failsLoud() {
        // Given — 다른 키로 암호화한 marker 붙은 값(= 마스터 키 회전 후 old-key 암호문 모사)을 raw 로 심는다.
        SecretCipher otherKeyCipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "ANOTHER-32byte-key-ANOTHER-32byt".getBytes(StandardCharsets.UTF_8)), false);
        String foreignCiphertext = otherKeyCipher.encrypt(PLAINTEXT); // "QVS2:..." — marker 있으나 그 키 id 의 키가 없어 복호 불가

        Long id = repository.save(newConnection(PLAINTEXT)).getId();
        em.flush();
        em.createNativeQuery("UPDATE quvi_db_connections SET db_user_pw = :pw WHERE id = :id")
                .setParameter("pw", foreignCiphertext)
                .setParameter("id", id)
                .executeUpdate();
        em.clear();

        // When / Then — marker 있는데 복호 실패 → silent 평문 fallback 이 아니라 예외(fail-loud).
        //   (구 동작은 foreignCiphertext 를 '평문 비번'으로 그대로 반환했다 = 암호문 누출.)
        //   불러오는 것은 성공하고, 비밀번호를 소비처에 넘기는 getter 에서 던진다.
        assertThatThrownBy(() -> repository.findById(id).orElseThrow().getDbUserPw())
                .describedAs("marker 있는 암호문이 현 키로 복호 안 되면 fail-loud 여야 한다")
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void undecryptableValue_doesNotBlockLoadOrSavingOtherFieldsOrRetypingThePassword() {
        Long id = savedWithUndecryptablePassword();

        DbSource loaded = repository.findById(id).orElseThrow();
        assertThat(loaded.dbUserPwAsStored()).isEqualTo(foreignCiphertext);
        assertThatThrownBy(loaded::getDbUserPw).isInstanceOf(IllegalStateException.class);

        // 다른 칸만 고친다 — 비밀번호 칸은 가려진 채 오고, 저장된 값은 그대로 남는다.
        DbSource edited = newConnection("****");
        edited.setSchemaName("other_schema");
        dbConnectionService.updateConnection(null, id, edited);
        em.flush();
        assertThat(storedPassword(id)).isEqualTo(foreignCiphertext);

        // 새 비밀번호를 친다 — 지금 키로 봉인되고 다시 읽힌다.
        em.clear();
        dbConnectionService.updateConnection(null, id, newConnection("typed-again"));
        em.flush();
        em.clear();
        assertThat(storedPassword(id)).isNotEqualTo(foreignCiphertext);
        assertThat(repository.findById(id).orElseThrow().getDbUserPw()).isEqualTo("typed-again");
    }

    private String foreignCiphertext;

    private Long savedWithUndecryptablePassword() {
        SecretCipher otherKeyCipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "ANOTHER-32byte-key-ANOTHER-32byt".getBytes(StandardCharsets.UTF_8)), false);
        foreignCiphertext = otherKeyCipher.encrypt(PLAINTEXT);
        Long id = repository.save(newConnection(PLAINTEXT)).getId();
        em.flush();
        em.createNativeQuery("UPDATE quvi_db_connections SET db_user_pw = :pw WHERE id = :id")
                .setParameter("pw", foreignCiphertext)
                .setParameter("id", id)
                .executeUpdate();
        em.clear();
        return id;
    }

    private String storedPassword(Long id) {
        return (String) em.createNativeQuery("SELECT db_user_pw FROM quvi_db_connections WHERE id = :id")
                .setParameter("id", id)
                .getSingleResult();
    }

    private static DbSource newConnection(String pw) {
        return DbSource.builder()
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC)
                .host("localhost")
                .port(5432)
                .databaseName("testdb")
                .dbUserId("user")
                .dbUserPw(pw)
                .status("ACTIVE")
                .build();
    }
}
