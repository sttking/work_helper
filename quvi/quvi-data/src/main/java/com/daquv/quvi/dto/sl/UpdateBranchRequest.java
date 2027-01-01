package com.daquv.quvi.dto.sl;

import lombok.Data;

@Data
public class UpdateBranchRequest {
    private String branchName;
    private String message; // 이 Branch 에서 무엇을 바꿨는지 — 목록에 그대로 표시된다
}
