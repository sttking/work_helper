package com.daquv.quviagent.toolscreen;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Tool Screen 이 그릴 도구 호출 하나의 결과 — 내용은 긴 글 저장소에 있고 여기는 누구의 어느 호출인지만 둔다. */
@Entity
@Table(name = "quring_tool_result")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringToolResult extends InsertedRow<String> {

    @Id
    @Column(name = "result_id", length = 36, nullable = false)
    private String resultId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "workflow_id", length = 64, nullable = false)
    private String workflowId;

    @Column(name = "call_id", length = 255, nullable = false)
    private String callId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "server_nm", length = 64, nullable = false)
    private String serverName;

    @Column(name = "tool_nm", length = 255, nullable = false)
    private String toolName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Override
    public String getId() {
        return resultId;
    }

    @Builder
    QuringToolResult(String resultId, String sessionId, String workflowId, String callId, String userId,
                     String serverName, String toolName, LocalDateTime createdAt) {
        this.resultId = resultId;
        this.sessionId = sessionId;
        this.workflowId = workflowId;
        this.callId = callId;
        this.userId = userId;
        this.serverName = serverName;
        this.toolName = toolName;
        this.createdAt = createdAt;
    }
}
