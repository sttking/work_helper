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

/** MCP Server 의 도구 하나에 붙인 Tool Screen. 만든 뒤의 변화는 {@link QuringToolScreenRepository} 의 UPDATE 로만 쓴다. */
@Entity
@Table(name = "quring_tool_screen")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringToolScreen extends InsertedRow<String> {

    @Id
    @Column(name = "screen_id", length = 36, nullable = false)
    private String screenId;

    @Column(name = "server_nm", length = 64, nullable = false)
    private String serverName;

    @Column(name = "tool_nm", length = 255, nullable = false)
    private String toolName;

    @Column(name = "version_no", nullable = false)
    private Long versionNo;

    // 지금 그리는 HTML 의 번호. 지웠으면 null.
    @Column(name = "drawn_version_no")
    private Long drawnVersionNo;

    @Column(name = "failed_at")
    private LocalDateTime failedAt;

    @Override
    public String getId() {
        return screenId;
    }

    @Builder
    QuringToolScreen(String screenId, String serverName, String toolName, Long versionNo, Long drawnVersionNo) {
        this.screenId = screenId;
        this.serverName = serverName;
        this.toolName = toolName;
        this.versionNo = versionNo;
        this.drawnVersionNo = drawnVersionNo;
    }
}
