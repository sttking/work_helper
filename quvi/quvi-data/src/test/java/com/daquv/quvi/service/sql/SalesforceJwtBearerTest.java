package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.SalesforceStub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static com.daquv.quvi.fixture.SalesforceStub.field;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — quvi-data ↔ Salesforce OAuth 2.0 JWT bearer. 사용자 이름이 있는 DB Source 는 DB Source 키 폴더의 PKCS#8 개인
 * 키로 RS256 서명한 assertion(iss = consumer key, sub = 사용자, aud = production 로그인 서버, exp = 3분 뒤)을 보내 token 을 받고,
 * 그 token 으로 질의한다. 키 폴더 밖의 파일과 PKCS#1 키는 받지 않는다.
 */
class SalesforceJwtBearerTest {

    private static final String USER = "integration@example.com";
    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");

    @TempDir
    Path keyDir;

    private final SalesforceStub stub = new SalesforceStub().describe("Account", field("Id", "id"), field("Name", "string"));

    @AfterEach
    void stop() {
        stub.close();
    }

    private SalesforceService service() {
        return new SalesforceService(new EgressHttpClient(5_000L), 30, slot -> DbSourceKeyFiles.read(slot, keyDir),
                Clock.fixed(NOW, ZoneOffset.UTC), 20_000);
    }

    private DbSource jwtSource(String keyFile) {
        DbSource source = stub.dbSource(51L);
        source.setDatabaseName(USER);
        source.setDbUserPw(keyFile);
        return source;
    }

    private KeyPair keyInFolder(String name) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Files.writeString(keyDir.resolve(name), pem);
        return pair;
    }

    @Test
    @DisplayName("키 폴더의 개인 키로 서명한 assertion 으로 token 을 받아 질의한다")
    void signedAssertionGetsAToken() throws Exception {
        KeyPair pair = keyInFolder("salesforce.pem");
        stub.acceptJwt(USER, pair.getPublic())
                .query("SELECT Id, Name FROM Account", 1, "{\"Id\":\"001A\",\"Name\":\"Acme\"}");

        SqlResult result = service().execute(jwtSource("salesforce.pem"), "SELECT Id, Name FROM Account");

        assertThat(result.rows()).hasSize(1);
        assertThat(stub.lastClaims()).contains("\"iss\":\"" + SalesforceStub.CLIENT_ID + "\"",
                "\"sub\":\"" + USER + "\"", "\"aud\":\"https://login.salesforce.com\"",
                "\"exp\":" + (NOW.getEpochSecond() + 180));
    }

    @Test
    @DisplayName("다른 키로 서명하면 Salesforce 의 거절이 연결 실패로 온다")
    void wrongKeyIsRefused() throws Exception {
        keyInFolder("salesforce.pem");
        KeyPair other = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        stub.acceptJwt(USER, other.getPublic());

        assertThatThrownBy(() -> service().testConnection(jwtSource("salesforce.pem")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("invalid_grant");
    }

    @Test
    @DisplayName("키 폴더 밖의 파일과 PKCS#1 키는 읽지 않는다")
    void keyOutsideFolderOrPkcs1IsRefused() throws Exception {
        Files.writeString(keyDir.resolve("rsa.pem"), "-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----\n");

        assertThatThrownBy(() -> service().testConnection(jwtSource("../etc/passwd")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("키 폴더");
        assertThatThrownBy(() -> service().testConnection(jwtSource("rsa.pem")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("PKCS#8");
    }

    @Test
    @DisplayName("sandbox instance 는 test 로그인 서버가 audience 다")
    void sandboxUsesTheTestLoginAudience() {
        assertThat(SalesforceJwt.audience("https://example--uat.sandbox.my.salesforce.com"))
                .isEqualTo("https://test.salesforce.com");
        assertThat(SalesforceJwt.audience("https://example.my.salesforce.com"))
                .isEqualTo("https://login.salesforce.com");
    }
}
