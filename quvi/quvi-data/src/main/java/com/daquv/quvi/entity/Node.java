package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "quvi_node")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Node {

    @Id
    @Column(name = "node_id", nullable = false)
    private String nodeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "workflow_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Workflow workflow;

    @Column(name = "node_name")
    private String nodeName;

    @Enumerated(EnumType.STRING)
    @Column(name = "node_status")
    private NodeStatus nodeStatus = NodeStatus.active;

    @Column(name = "node_start")
    private LocalDateTime nodeStart;

    @Column(name = "node_end")
    private LocalDateTime nodeEnd;

    @OneToMany(mappedBy = "node", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<Generation> generations = new ArrayList<>();

    @Builder
    public Node(String nodeId, Workflow workflow, LocalDateTime nodeStart,
                    LocalDateTime nodeEnd, String nodeName, NodeStatus nodeStatus, List<Generation> generations) {
        this.nodeId = nodeId;
        this.workflow = workflow;
        this.nodeStart = nodeStart;
        this.nodeEnd = nodeEnd;
        this.nodeName = nodeName;
        this.nodeStatus = nodeStatus != null ? nodeStatus : NodeStatus.active;
        this.generations = generations != null ? generations : new ArrayList<>();
    }

    public enum NodeStatus {
        active, completed, error
    }
}
