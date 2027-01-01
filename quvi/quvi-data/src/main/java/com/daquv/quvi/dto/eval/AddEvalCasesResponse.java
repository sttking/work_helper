package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AddEvalCasesResponse {
    private Boolean success;
    private String message;
    private Integer addedCount;
    private Integer updatedCount;
    private String error;
    private List<ParsedRowResult> details;
    // 화면이 방금 만든 케이스로 갈 자리 — 저장 뒤 건수로 짐작하면 그 사이 남의 추가·삭제가 다른 케이스를 가리킨다.
    private List<AddedCase> addedCases;

    @Getter
    @AllArgsConstructor
    public static class ParsedRowResult {
        private final int index;
        private final String inputQuestion;
        private final String errorMessage;
    }

    @Getter
    @AllArgsConstructor
    public static class AddedCase {
        private final Integer id;
        private final Integer displayNo;
    }
}
