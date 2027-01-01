package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 사람이 그 Universe 에서 MCP 채널로 마지막에 쓰던 Branch — 사람·Universe 마다 한 행. 계정 삭제와 Universe 해체가 함께 지운다.
 */
@Entity
@Table(name = "quvi_mcp_branch_pointer")
@IdClass(McpBranchPointerId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class McpBranchPointer {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;
}
