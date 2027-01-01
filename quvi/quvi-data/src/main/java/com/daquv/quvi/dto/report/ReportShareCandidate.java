package com.daquv.quvi.dto.report;

/** 지정 공유에서 고를 수 있는 계정 하나. {@code name} 은 표시 이름이 없으면 null. */
public record ReportShareCandidate(String userId, String name) {
}
