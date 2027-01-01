package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 질문 turn 이 아닌 조회 한 번 — 데이터 표면의 ExecuteSql 한 번, 결과 파일 한 번이 각각 한 줄이다. SQL 문장도 결과 행도 담지 않는다.
 *
 * <p>invariant: append-only. 고치는 것은 {@link #choiceId} 가 비어 있다가 선언으로 채워지는 한 번뿐이고, 그 쓰기는
 * InquiryPurposeInquiryRepository#declare 하나다(이미 채워진 줄은 건드리지 않는다).
 */
@Entity
@Table(name = "quvi_inquiry_purpose_inquiry")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InquiryPurposeInquiry {

    @Id
    @Column(name = "id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_inquiry_purpose_inquiry")
    @SequenceGenerator(name = "seq_quvi_inquiry_purpose_inquiry", sequenceName = "seq_quvi_inquiry_purpose_inquiry",
            allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false, updatable = false)
    private Long universeId;

    @Column(name = "user_id", length = 255, nullable = false, updatable = false)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 20, nullable = false, updatable = false)
    private InquiryPurposeInquiryKind kind;

    /** 결과 파일이면 그 결과의 turn. ExecuteSql 은 turn 이 없어 null 이다. */
    @Column(name = "workflow_id", length = 255, updatable = false)
    private String workflowId;

    @Column(name = "result_index", updatable = false)
    private Integer resultIndex;

    /** 결과 파일의 형식({@code csv}·{@code xlsx}). */
    @Column(name = "file_format", length = 10, updatable = false)
    private String fileFormat;

    /** 이 조회가 선 고른 기록(quvi_inquiry_purpose_choice). null = 선언 없이 받은 조회 — 선언하면 한 번 채워진다. */
    @Column(name = "choice_id")
    private Long choiceId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private LocalDateTime occurredAt;

    @Column(name = "channel", length = 30, updatable = false)
    private String channel;

    @Column(name = "client_ip", length = 45, updatable = false)
    private String clientIp;

    @Builder
    private InquiryPurposeInquiry(Long universeId, String userId, InquiryPurposeInquiryKind kind, String workflowId,
                                  Integer resultIndex, String fileFormat, Long choiceId, LocalDateTime occurredAt,
                                  String channel, String clientIp) {
        this.universeId = universeId;
        this.userId = userId;
        this.kind = kind;
        this.workflowId = workflowId;
        this.resultIndex = resultIndex;
        this.fileFormat = fileFormat;
        this.choiceId = choiceId;
        this.occurredAt = occurredAt;
        this.channel = channel;
        this.clientIp = clientIp;
    }
}
