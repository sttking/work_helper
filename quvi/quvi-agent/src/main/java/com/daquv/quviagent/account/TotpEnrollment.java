package com.daquv.quviagent.account;

/** 인증 앱에 넣을 새 비밀 — {@code uri} 는 앱이 읽는 otpauth 주소, {@code secret} 은 손으로 넣을 때의 글자다. */
public record TotpEnrollment(String secret, String uri) {
}
