package com.daquv.quviagent.issuer;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 토큰 엔드포인트의 답(RFC 6749 §5.1). 트랩: {@code toString} 은 값을 가린다 — web 층이 DEBUG 에서 본문을 그것으로 찍는다. */
record TokenResponse(@JsonProperty("access_token") String accessToken,
                     @JsonProperty("token_type") String tokenType,
                     @JsonProperty("expires_in") long expiresIn,
                     @JsonProperty("refresh_token") String refreshToken) {

    @Override
    public String toString() {
        return "TokenResponse[hidden]";
    }
}
