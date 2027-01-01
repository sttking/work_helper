package com.daquv.quvi.service.sl.drift;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** DB Source 한 곳의 마지막 읽기. {@code reason} 은 화면이 그대로 보이는 실패 문구다 — 드라이버 원문이 아니라 정해진 문구와 오류 ID 다. */
@Getter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class DriftRead {
    private LocalDateTime at;
    private DriftReadResult result;
    private int tablesRead;
    private String reason;
}
