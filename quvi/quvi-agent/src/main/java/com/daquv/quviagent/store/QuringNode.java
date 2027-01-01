package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Workflow 의 한 단계. 입력·결과는 text store 에 있다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_node")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringNode {

    @Id
    @Column(name = "node_id", length = 36, nullable = false)
    private String nodeId;

    @Column(name = "workflow_id", length = 64, nullable = false)
    private String workflowId;

    @Column(name = "node_seq", nullable = false)
    private int nodeSeq;

    @Column(name = "source_id", length = 64, nullable = false)
    private String sourceId;

    @Column(name = "node_name", length = 32, nullable = false)
    @StoredCodes(value = {},
            unread = "모르는 Node 는 읽기에서 빠진다 — 이름은 DbSessionStore.readNode 와 DbWorkflowLog 가 정한다")
    private String nodeName;

    @Column(name = "node_status", length = 32, nullable = false)
    @StoredCodes(value = {},
            unread = "답하지도 승인되지도 않은 것으로 읽는다 — 값은 Node 의 종류마다 다르다")
    private String nodeStatus;

    @Column(name = "node_start", nullable = false)
    private LocalDateTime nodeStart;

    @Column(name = "node_end")
    private LocalDateTime nodeEnd;

    @Column(name = "visibility", length = 16)
    @StoredCodes(value = {"session", "requester"},
            unread = "요청자에게만 보인다")
    private String visibility;

    @Builder
    QuringNode(String nodeId, String workflowId, int nodeSeq, String sourceId, String nodeName, String nodeStatus,
                 String visibility, LocalDateTime nodeStart) {
        this.nodeId = nodeId;
        this.workflowId = workflowId;
        this.nodeSeq = nodeSeq;
        this.sourceId = sourceId;
        this.nodeName = nodeName;
        this.nodeStatus = nodeStatus;
        this.visibility = visibility;
        this.nodeStart = nodeStart;
    }
}
