package com.daquv.quvi.dto.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDate;

/**
 * 누름 하나의 본문 — replay·reset 의 {@code stream}, backfill 의 기간 {@code from}~{@code to}(KST 날짜, 둘 다 포함). 그 누름이
 * 쓰지 않는 칸은 비운다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PipelinePressRequest(String stream, LocalDate from, LocalDate to) {
}
