package com.daquv.quviagent.llm.auth;

/**
 * AWS IAM 자격증명. {@code sessionToken} 이 있으면 STS 임시 자격증명이다 — 만료되면 운영자가 화면에서 공급자의 자격을 바꾸고,
 * 다음 요청부터 새 값으로 서명한다.
 *
 * <p>{@code region}·{@code service} 는 비어 있어도 된다 — 비면 요청 host 에서 정한다({@link AwsSigV4Signer}).
 */
public record AwsSigV4Credential(String accessKeyId, String secretAccessKey, String sessionToken,
                                 String region, String service) implements RequestCredential {

    // record 기본 toString 은 secret 을 그대로 찍는다 — config 가 로그에 실려도 새지 않게 막는다.
    @Override
    public String toString() {
        return "AwsSigV4Credential[accessKeyId=" + accessKeyId + ", region=" + region + ", service=" + service
                + ", sessionToken=" + (sessionToken == null || sessionToken.isBlank() ? "none" : "***") + "]";
    }
}
