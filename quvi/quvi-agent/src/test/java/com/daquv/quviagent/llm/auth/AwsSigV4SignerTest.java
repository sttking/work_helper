package com.daquv.quviagent.llm.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Purpose: boundary — quvi-data 가 직접 구현한 SigV4 서명이 AWS 가 받는 서명과 같다. 기대값은 AWS 공개 test suite
 * (botocore {@code tests/unit/auth/aws4_testsuite})와, Bedrock 모양의 요청을 botocore {@code SigV4Auth} 로 서명한
 * 결과다. 한 글자라도 다르면 Bedrock 은 403 이다.
 *
 * Rule: LLM-I19
 */
class AwsSigV4SignerTest {

    private static final String AKID = "AKIDEXAMPLE";
    private static final String SECRET = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY";
    private static final String STS_TOKEN = "AQoDYXdzEPT//////////wEXAMPLEtc764bNrC9SAPBSM22wDOk4x4HIZ8j4FZTwdQWLWsKWHGBuFqwAeMicRXmxfpSPfIeoIYRqTflfKD8YUuwthAx7mSEI/qkPpKPi/kMcGdQrmGdeehM4IC1NtBmUpp2wUE8phUZampKsburEDy0KPkyQDYwT7WZ0wq5VSXDvp75YU9HFvlRd8Tx6q6fE8YQcHNVXAkiY9q6d+xo0rKwT38xVqr7ZD0u0iPPkUL64lIZbqBAz+scqKmlzm8FDrypNC9Yjc8fPOLn9FX9KSYvKTr4rvx3iSIlTJabIQwj2ICCR/oLxBA==";

    private static final Instant SUITE_TIME = Instant.parse("2015-08-30T12:36:00Z");
    private static final Instant BOTOCORE_TIME = Instant.parse("2026-11-09T06:12:37Z");
    private static final String BEDROCK_BODY = "{\"model\":\"global.openai.gpt-5.6-sol\",\"input\":\"테스트\"}";

    private static Map<String, String> sign(String method, String url, String body, AwsSigV4Credential credential,
                                            Instant at) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        new AwsSigV4Signer(credential, Clock.fixed(at, ZoneOffset.UTC))
                .sign(method, URI.create(url), body.getBytes(StandardCharsets.UTF_8), headers);
        return headers;
    }

    private static AwsSigV4Credential suite() {
        return new AwsSigV4Credential(AKID, SECRET, "", "us-east-1", "service");
    }

    @Test
    void awsTestSuite_getVanilla() {
        assertThat(sign("GET", "https://example.amazonaws.com/", "", suite(), SUITE_TIME).get("Authorization"))
                .isEqualTo("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, "
                        + "SignedHeaders=host;x-amz-date, "
                        + "Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31");
    }

    @Test
    void awsTestSuite_postVanilla() {
        assertThat(sign("POST", "https://example.amazonaws.com/", "", suite(), SUITE_TIME).get("Authorization"))
                .endsWith("Signature=5da7c1a2acd57cee7505fc6676e4e544621c30862966e37dddb68e92efbe5d6b");
    }

    @Test
    void awsTestSuite_queryIsSortedByKey() {
        assertThat(sign("GET", "https://example.amazonaws.com/?Param2=value2&Param1=value1", "", suite(), SUITE_TIME)
                .get("Authorization"))
                .endsWith("Signature=b97d918cfa904a5beff61c982a1b6f458b799221646efd99d3219ec94cdf2500");
    }

    @Test
    void awsTestSuite_unreservedQueryCharactersStayUnencoded() {
        String unreserved = "-._~0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
        assertThat(sign("GET", "https://example.amazonaws.com/?" + unreserved + "=" + unreserved, "", suite(),
                SUITE_TIME).get("Authorization"))
                .endsWith("Signature=9c3e54bfcdf0b19771a7f523ee5669cdf59bc7cc0884027167c21bb143a40197");
    }

    @Test
    void bedrockRuntimeResponses_matchesBotocore() {
        Map<String, String> headers = sign("POST", "https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1/responses",
                BEDROCK_BODY, new AwsSigV4Credential(AKID, SECRET, "", "", ""), BOTOCORE_TIME);

        assertThat(headers)
                .containsEntry("X-Amz-Date", "20261109T061237Z")
                .containsEntry("Authorization", "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261109/us-east-1/bedrock/"
                        + "aws4_request, SignedHeaders=host;x-amz-date, "
                        + "Signature=6bfb397a6ea36b3d787cf6ba03bededdf5e03ddd13287a6a6c666c990fedbab1")
                .doesNotContainKey("X-Amz-Security-Token");
    }

    @Test
    void stsSessionToken_isCarriedAndSigned_matchesBotocore() {
        Map<String, String> headers = sign("POST", "https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1/responses",
                BEDROCK_BODY, new AwsSigV4Credential(AKID, SECRET, STS_TOKEN, "", ""), BOTOCORE_TIME);

        assertThat(headers)
                .containsEntry("X-Amz-Security-Token", STS_TOKEN)
                .containsEntry("Authorization", "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261109/us-east-1/bedrock/"
                        + "aws4_request, SignedHeaders=host;x-amz-date;x-amz-security-token, "
                        + "Signature=8b7f8cd610a213e58ee42006c88b2b8d53c7defcd701f3ee9bab79cb6a7aba24");
    }

    @Test
    void bedrockMantle_signsAsItsOwnService_matchesBotocore() {
        Map<String, String> headers = sign("POST", "https://bedrock-mantle.ap-northeast-2.api.aws/anthropic/v1/messages",
                BEDROCK_BODY, new AwsSigV4Credential(AKID, SECRET, "", "", ""), BOTOCORE_TIME);

        assertThat(headers.get("Authorization"))
                .isEqualTo("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261109/ap-northeast-2/bedrock-mantle/"
                        + "aws4_request, SignedHeaders=host;x-amz-date, "
                        + "Signature=86821409a1eac509eba31d7a7eaf5b1fae96561622b79ce747050714ebc0b9da");
    }

    @Test
    void operatorAuthorizationHeaderIsReplacedNotDuplicated() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("authorization", "Bearer stale-bedrock-api-key");
        new AwsSigV4Signer(new AwsSigV4Credential(AKID, SECRET, "", "", ""), Clock.fixed(BOTOCORE_TIME, ZoneOffset.UTC))
                .sign("POST", URI.create("https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1/responses"),
                        new byte[0], headers);

        assertThat(headers.keySet().stream().filter(k -> k.equalsIgnoreCase("Authorization"))).hasSize(1);
        assertThat(headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256 ");
    }

    @Test
    void regionAndServiceComeFromHost_includingVpcEndpoints() {
        URI vpce = URI.create("https://vpce-0abc-xyz.bedrock-runtime.ap-northeast-2.vpce.amazonaws.com/openai/v1/responses");
        assertThat(AwsSigV4Signer.regionOf(vpce)).isEqualTo("ap-northeast-2");
        assertThat(AwsSigV4Signer.serviceOf(vpce)).isEqualTo("bedrock");
        assertThat(AwsSigV4Signer.serviceOf(URI.create("https://bedrock-mantle.us-east-1.api.aws/v1/responses")))
                .isEqualTo("bedrock-mantle");
    }

    @Test
    void hostWithoutRegionNeedsExplicitRegion() {
        assertThatThrownBy(() -> AwsSigV4Signer.regionOf(URI.create("https://llm-gateway.corp.example/v1/responses")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("region");
    }
}
