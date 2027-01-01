package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_approval_rule")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalRule {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_approval_rule")
    @SequenceGenerator(name = "seq_quvi_approval_rule", sequenceName = "seq_quvi_approval_rule", allocationSize = 1)
    @Column(name = "approval_rule_id", nullable = false)
    private Long approvalRuleId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_cd", nullable = false, length = 30)
    private ApprovalAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", nullable = false, length = 20)
    private ApprovalSource source;

    @Enumerated(EnumType.STRING)
    @Column(name = "approver_kind_cd", nullable = false, length = 20)
    private ApproverKind approverKind;

    @Column(name = "custom_role_id")
    private Long customRoleId;

    @Column(name = "max_days", nullable = false)
    private int maxDays;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
