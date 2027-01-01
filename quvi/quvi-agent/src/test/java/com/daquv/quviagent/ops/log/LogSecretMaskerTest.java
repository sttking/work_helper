package com.daquv.quviagent.ops.log;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a value that looks like a secret never leaves in a log read: tokens, passwords and keys in a line come back as
 * {@code ***}, while the numbers an operator reads (token counts, durations, ids) stay readable.
 *
 * Rule: OBS-I12
 */
class LogSecretMaskerTest {

    @Test
    void masksTheSecretShapesALogLineCarries() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dBjftJeZ4CVPmB92K27uhbUJU1p1r";
        List<String> masked = LogSecretMasker.mask(List.of(
                "call failed Authorization: Bearer abcdef1234567890xyz",
                "request header authorization=Basic dXNlcjpwYXNzd29yZA==",
                "connect failed password=hunter2 host=db1",
                "config {\"apiKey\": \"sk-live-1234567890abcdefgh\", \"name\": \"x\"}",
                "refresh failed access_token=abc.def.ghi&state=1",
                "jdbc user:pw url postgres://admin:s3cret@db.internal:5432/app",
                "token " + jwt + " rejected",
                "license QVL1.abc123.def456 invalid",
                "client_secret: topsecretvalue"));

        assertThat(masked).allSatisfy(line -> assertThat(line)
                .doesNotContain("abcdef1234567890xyz").doesNotContain("dXNlcjpwYXNzd29yZA").doesNotContain("hunter2")
                .doesNotContain("sk-live-1234567890abcdefgh").doesNotContain("abc.def.ghi").doesNotContain("s3cret")
                .doesNotContain(jwt).doesNotContain("abc123.def456").doesNotContain("topsecretvalue")
                .contains("***"));
        // what surrounds the secret stays, so the line still says what failed
        assertThat(masked.get(2)).isEqualTo("connect failed password=*** host=db1");
        assertThat(masked.get(4)).isEqualTo("refresh failed access_token=***&state=1");
        assertThat(masked.get(5)).contains("postgres://admin:***@db.internal:5432/app");
    }

    @Test
    void masksACredentialAndTheSignInSecretsOfAnAddress() {
        assertThat(LogSecretMasker.mask("refused credential=abc123secret host=db1")).isEqualTo("refused credential=*** host=db1");
        assertThat(LogSecretMasker.mask("POST https://llm.host/v1/chat?key=AIzaSyA-1_2 failed"))
                .isEqualTo("POST https://llm.host/v1/chat?key=*** failed");
        assertThat(LogSecretMasker.mask("GET https://q.host/authorize?server=a&ticket=ENC%2BTICKET"))
                .isEqualTo("GET https://q.host/authorize?server=a&ticket=***");
        assertThat(LogSecretMasker.mask("GET /cb?code=Splx/Ob+e&state=1")).isEqualTo("GET /cb?code=***&state=1");
        assertThat(LogSecretMasker.mask("{\"url\":\"https://h/v1?a=1\\u0026key=AIzaSyA\"}"))
                .isEqualTo("{\"url\":\"https://h/v1?a=1\\u0026key=***\"}");
    }

    @Test
    void masksTheWholePasswordOfASignInAddress() {
        assertMasked("redis://:hunter2pw@host:6379/0", "redis://:***@host:6379/0");
        assertMasked("postgres://u:p@ss@host/db", "postgres://u:***@host/db");
        assertMasked("postgres://u:p/ss@host/db", "postgres://u:***@host/db");
        assertMasked("jdbc:oracle:thin:scott/tiger@//db:1521/x", "jdbc:oracle:thin:scott/***@//db:1521/x");
        assertMasked("jdbc:oracle:thin:scott/ti@ger@db:1521:x", "jdbc:oracle:thin:scott/***@db:1521:x");
        // the next address or value on the line is not part of the password
        assertMasked("{\"url\":\"amqp://u:pw@h\",\"mail\":\"a@b.c\"}", "{\"url\":\"amqp://u:***@h\",\"mail\":\"a@b.c\"}");
        assertMasked("GET https://u:pw@h/users/a@b.c", "GET https://u:***@h/users/a@b.c");
    }

    @Test
    void leavesAnAddressThatCarriesNoSignIn() {
        for (String line : List.of("GET http://npm.host:4873/@scope/pkg", "GET https://h/users/a@b.c",
                "jdbc:oracle:thin:@//db:1521/x", "ssh://git@host/repo")) {
            assertMasked(line, line);
        }
    }

    @Test
    void masksAnAuthorizationValueWhateverItsScheme() {
        assertMasked("Authorization: Token abcdef123456", "Authorization: ***");
        assertMasked("Authorization: Bearer abcdef123456 refused", "Authorization: *** refused");
        assertMasked("{Authorization=[ApiKey abcdef], Accept=[text/html]}", "{Authorization=***], Accept=[text/html]}");
        assertMasked("authorization=Token abcdef== host=db1", "authorization=*** host=db1");
        assertMasked("Authorization: Digest username=\"u\", nonce=\"n 1\", response=\"6629fae\"", "Authorization: ***");
        assertMasked("Authorization: AWS4-HMAC-SHA256 Credential=AK/2026/s3, SignedHeaders=host;x-amz-date, Signature=fe5f80",
                "Authorization: ***");
        // a value without a scheme ends where the next field of the line starts
        assertMasked("authorization=abcdef host=db1", "authorization=*** host=db1");
        // a secret named after the first word is masked under its own name
        assertMasked("authorization: denied password: hunter2", "authorization: *** password: ***");
        assertMasked("authorization=failed token : abcdef", "authorization=*** token : ***");
    }

    @Test
    void masksAHeaderNamedAsAKey() {
        assertMasked("X-Trigger-Key: abcdef", "X-Trigger-Key: ***");
        assertMasked("x-trigger-key=abcdef host=db1", "x-trigger-key=*** host=db1");
        assertMasked("{\"Ocp-Apim-Subscription-Key\":\"abc def\"}", "{\"Ocp-Apim-Subscription-Key\":\"***\"}");
        String line = "cache-key=orders index-key=3 primary-key: id";
        assertMasked(line, line);
    }

    @Test
    void masksALongLineOfRepeatedShapes() {
        for (String repeated : List.of("://a:b@", "Authorization: a b=c, ", "b=c, ", "jdbc:oracle:thin:a/b@")) {
            assertThat(LogSecretMasker.mask("Authorization: Digest " + repeated.repeat(5000) + " password=hunter2"))
                    .as(repeated).doesNotContain("hunter2");
        }
    }

    /** 가린 줄을 한 번 더 가려도 그대로여야 한다 — 보낸 쪽과 읽는 쪽이 각각 가린다. */
    private static void assertMasked(String line, String expected) {
        assertThat(LogSecretMasker.mask(line)).isEqualTo(expected);
        assertThat(LogSecretMasker.mask(expected)).isEqualTo(expected);
    }

    @Test
    void masksAQuotedValueUpToItsClosingQuote() {
        assertThat(LogSecretMasker.mask("login password=\"my secret pw\" host=db1")).isEqualTo("login password=\"***\" host=db1");
        assertThat(LogSecretMasker.mask("{'password': 'a, b}', 'name': 'x'}")).isEqualTo("{'password': '***', 'name': 'x'}");
        assertThat(LogSecretMasker.mask("{\"password\":\" a\\\"b c\",\"name\":\"x\"}"))
                .isEqualTo("{\"password\":\"***\",\"name\":\"x\"}");
        // a line cut before the closing quote
        assertThat(LogSecretMasker.mask("{\"password\":\"my secret p")).isEqualTo("{\"password\":\"***");
        // an empty value says the secret is missing
        assertThat(LogSecretMasker.mask("password=\"\" name=\"x\"")).isEqualTo("password=\"\" name=\"x\"");
        // a quote that closes the text around the name opens no value, so the next secret is still seen
        assertThat(LogSecretMasker.mask("note=\"no token:\" password=\"hunter2\"")).isEqualTo("note=\"no token:\" password=\"***\"");
    }

    @Test
    void masksTheNextSecretAfterAQuoteThatClosesTheTextOrFollowsABackslash() {
        // the quote after "token:" closes the text around the name, whatever character comes next
        for (String next : List.of(")", ".", ">", "\\n", "x", "")) {
            assertThat(LogSecretMasker.mask("(message=\"no token:\"" + next + " password=\"hunter2\" host=db1"))
                    .as(next).doesNotContain("hunter2").endsWith("password=\"***\" host=db1");
        }
        // a value that ends in an escaped backslash
        assertThat(LogSecretMasker.mask("password=\"a\\\\\" secret=\"hunter2\"")).isEqualTo("password=\"***\" secret=\"***\"");
        assertThat(LogSecretMasker.mask("{\"password\":\"a\\\\\",\"user\":\"bob\"}")).isEqualTo("{\"password\":\"***\",\"user\":\"bob\"}");
        // a value that ends like a name is still masked whole
        assertThat(LogSecretMasker.mask("password=\"my token=\" host=db1")).isEqualTo("password=\"***\" host=db1");
    }

    @Test
    void masksAValueInsideEscapedJson() {
        assertThat(LogSecretMasker.mask("body={\\\"password\\\":\\\"hunter2 x\\\",\\\"name\\\":\\\"a\\\"}"))
                .isEqualTo("body={\\\"password\\\":\\\"***\\\",\\\"name\\\":\\\"a\\\"}");
        assertThat(LogSecretMasker.mask("{\\\\\\\"apiKey\\\\\\\": \\\\\\\"k1\\\\\\\"}"))
                .isEqualTo("{\\\\\\\"apiKey\\\\\\\": \\\\\\\"***\\\\\\\"}");
        assertThat(LogSecretMasker.mask("\"msg=password=hunter2\\\"\"")).isEqualTo("\"msg=password=***\\\"\"");
    }

    @Test
    void leavesAKeyOrCodeThatIsNotAnAddressParameter() {
        String line = "lease taken over key=daily-sweep, refused code=NOT_FOUND ticket=42 GET /issues?state=OPEN&sort=created";

        assertThat(LogSecretMasker.mask(line)).isEqualTo(line);
    }

    @Test
    void maskingAMaskedLineChangesNothing() {
        String once = LogSecretMasker.mask("password=\"a b\" {\\\"token\\\":\\\"t\\\"} secret=s https://h/x?key=k");

        assertThat(LogSecretMasker.mask(once)).isEqualTo(once);
    }

    @Test
    void leavesTheNumbersAnOperatorReads() {
        String line = "2026-12-19 11:00:00.000 INFO  [t] [w] c.Loop - turn done inputTokens=1200 maxTokens=4096 tokens=33 elapsedMs=812 "
                + "workflow=workflow-8b1cc15d session=conv-1 user=owner-1";

        assertThat(LogSecretMasker.mask(line)).isEqualTo(line);
    }

    @Test
    void anEmptyOrNullLineIsReturnedAsIs() {
        assertThat(LogSecretMasker.mask((String) null)).isNull();
        assertThat(LogSecretMasker.mask("")).isEmpty();
    }
}
