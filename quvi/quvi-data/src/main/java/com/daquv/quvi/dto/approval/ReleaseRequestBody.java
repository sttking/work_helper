package com.daquv.quvi.dto.approval;

public record ReleaseRequestBody(String workflowId, Integer itemIndex, String reason, Integer days) {
}
