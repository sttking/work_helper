package com.daquv.quvi.dto.report;

/**
 * iframe template 안에서 dataset_N 식별자가 등장하는 한 위치.
 * 사용자 모달에 "이 chip 이 어디서 쓰이는지" 표시하는 용도.
 *
 * @param file 파일 경로 (예: {@code ui/render.js})
 * @param line 1-based 라인 번호
 * @param snippet 매치 라인의 trim 된 코드 — 너무 길면 매치 주변으로 truncate
 */
public record ChipUsageReference(String file, int line, String snippet) {}
