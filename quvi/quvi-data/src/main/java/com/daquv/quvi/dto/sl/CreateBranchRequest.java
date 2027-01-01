package com.daquv.quvi.dto.sl;

import lombok.Data;

@Data
public class CreateBranchRequest {
    private String branchName;
    private String message;
    private Long sourceVersionId; // null이면 현재 main에서 분기, 지정하면 해당 커밋에서 분기
}
