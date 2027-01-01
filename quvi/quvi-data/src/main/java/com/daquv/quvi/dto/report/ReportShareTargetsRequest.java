package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportShareTargetsRequest {
    /** 받는 사람 계정 전부(더하기가 아니라 바꾸기). 비우면 개인으로 돌아간다. */
    private List<String> userIds;
}
