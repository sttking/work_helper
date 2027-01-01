package com.daquv.quvi.dto.common;

/** 상태 경로의 응답. 인증 없이 열려 있어 상태와 제품 version 외에는 싣지 않는다. */
public record ProbeResponse(String status, String version) {
}
