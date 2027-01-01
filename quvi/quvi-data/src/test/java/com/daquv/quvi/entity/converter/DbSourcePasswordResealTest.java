package com.daquv.quvi.entity.converter;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.atrest.SecretCipher;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 비밀번호를 새로 치지 않고 DB Source 를 다시 저장하면, 옛 키로 봉인된 비밀번호가 지금 키로 옮겨 간다.
 *
 * <p>{@code @Isolated}: converter 가 들고 있는 cipher 는 JVM 전역이라, 키 교체 상태를 흉내 내려 바꿔 끼우는 동안
 * 다른 클래스가 그 cipher 를 쓰면 안 된다.
 *
 * Rule: SEC-I6
 */
@Isolated
class DbSourcePasswordResealTest extends BaseIntegrationTest {

    private static final byte[] OLD = "OLD-key-OLD-key-OLD-key-OLD-key!".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW = "NEW-key-NEW-key-NEW-key-NEW-key!".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER = "OTH-key-OTH-key-OTH-key-OTH-key!".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private DbSourceRepository repository;

    @Autowired
    private SecretCipher contextCipher;

    @Autowired
    private DbSourceService dbSourceService;

    @PersistenceContext
    private EntityManager em;

    @Test
    void keepingThePasswordOnEdit_movesAPreviousKeyValueToTheCurrentKey() {
        Long id = repository.save(newConnection("pw-under-old-key")).getId();
        em.flush();
        SecretCipher rotating = SecretCipher.withKeys(NEW, OLD);
        String underOld = SecretCipher.withKey(OLD).encrypt("pw-under-old-key");
        writeRaw(id, underOld);

        DbSecretConverter.setCipher(rotating);
        try {
            dbSourceService.updateConnection(null, id, newConnection("****"));
            em.flush();

            String stored = storedPassword(id);
            assertThat(stored).isNotEqualTo(underOld);
            assertThat(rotating.isCurrent(stored)).isTrue();
            assertThat(rotating.decrypt(stored)).isEqualTo("pw-under-old-key");
        } finally {
            DbSecretConverter.setCipher(contextCipher);
        }
    }

    @Test
    void keepingThePasswordOnEdit_leavesAValueThatCannotBeOpened() {
        Long id = repository.save(newConnection("pw")).getId();
        em.flush();
        String foreign = SecretCipher.withKey(OTHER).encrypt("pw");
        writeRaw(id, foreign);

        DbSecretConverter.setCipher(SecretCipher.withKeys(NEW, OLD));
        try {
            dbSourceService.updateConnection(null, id, newConnection("****"));
            em.flush();

            assertThat(storedPassword(id)).isEqualTo(foreign);
        } finally {
            DbSecretConverter.setCipher(contextCipher);
        }
    }

    private void writeRaw(Long id, String value) {
        em.createNativeQuery("UPDATE quvi_db_connections SET db_user_pw = :pw WHERE id = :id")
                .setParameter("pw", value)
                .setParameter("id", id)
                .executeUpdate();
        em.clear();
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
