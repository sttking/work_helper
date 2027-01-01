package com.daquv.quvi.chat.entity;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 사용자가 답변에 남긴 신고의 신고자 쪽 상태. 운영자가 다루는 것은 이 행이 가리키는 Issue(kind VOC)이고,
 * 운영자와 신고자가 주고받은 말은 그 Issue 의 타임라인에 있다. 신고자가 낸 발화 내용·신고 사유는 text store 의
 * {@code VOC} 아래 있다.
 *
 * <p>차례({@link #status()})는 운영자가 마지막으로 말한 시각({@code answeredAt})과 신고자가 마지막으로
 * 말한 시각({@code repliedAt})의 선후로만 가른다.
 *
 * <p>함정: 이 행은 {@code quvi.chat.enabled} 가 켜져 있을 때 온 답만 안다 — 꺼진 사이에도 운영자는 Issue 에서 답한다.
 * 그래서 신고자에게 읽히는 차례는 신고 Issue 의 대화로 가른다({@code ChatVocService}).
 *
 * <p>{@code workflowId} 는 실행 한 건을 가리키지만 FK 는 없다(참조무결성은 app 소유).
 */
@Entity(name = "QuviChatVoc")
@Table(name = "quvi_chat_voc")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatVoc {

    @Id
    @Column(name = "voc_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_chat_voc")
    @SequenceGenerator(name = "seq_quvi_chat_voc", sequenceName = "seq_quvi_chat_voc",
            allocationSize = 1)
    private Long vocId;

    @Column(name = "user_id", length = 100)
    private String userId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "workflow_id", length = 255)
    private String workflowId;

    @Column(name = "session_id", length = 255)
    private String sessionId;

    /** 운영자 쪽의 이 신고 — kind VOC 인 Issue. 비었으면 아직 옮기지 않은 옛 신고다. */
    @Column(name = "issue_id")
    private Long issueId;

    @Column(name = "registered_at", nullable = false)
    private LocalDateTime registeredAt;

    @Column(name = "answered_at")
    private LocalDateTime answeredAt;

    @Column(name = "replied_at")
    private LocalDateTime repliedAt;

    /**
     * 신고자가 아직 안 본 답변. 답변할 때 서고 신고자가 그 신고를 열거나 답글을 달면 내려간다 — 답변
     * 완료는 영구 상태라 그것만으로는 새로 달린 답변을 가를 수 없다.
     */
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "answer_unread", nullable = false)
    private Boolean answerUnread = Boolean.FALSE;

    @Builder
    public ChatVoc(String userId, Long universeId, String workflowId, String sessionId, LocalDateTime registeredAt) {
        this.userId = userId;
        this.universeId = universeId;
        this.workflowId = workflowId;
        this.sessionId = sessionId;
        this.registeredAt = registeredAt;
    }

    // 신고자의 답글과 같은 시각이면 답변된 것으로 읽힌다(replied <= answered) — 운영자가 뒤에 말한 쪽은
    // 같아도 옳다. 새 답변이 오면 신고자가 본 것은 옛 답변이라 새 답변 표시가 다시 선다.
    public void markAnswered(LocalDateTime now) {
        this.answeredAt = (repliedAt != null && now.isBefore(repliedAt)) ? repliedAt : now;
        this.answerUnread = Boolean.TRUE;
    }

    public void linkIssue(Long issueId) {
        this.issueId = issueId;
    }

    /**
     * 계약: {@code shownAnsweredAt} 은 신고자에게 보여 준 답변의 시각이다 — 그보다 뒤에 달린 답변이 있으면 표시는
     * 그대로 선다. 연 화면을 읽은 뒤 열람 표시가 오기 전에 답변이 끼어들 수 있어서다. {@code null} 이면 무엇을
     * 보여 줬는지 모르는 옛 호출이라 그대로 내린다.
     */
    public void markAnswerSeen(LocalDateTime shownAnsweredAt) {
        if (shownAnsweredAt != null && answeredAt != null && answeredAt.isAfter(shownAnsweredAt)) {
            return;
        }
        this.answerUnread = Boolean.FALSE;
    }

    /** 신고자가 이 행이 모르는 답을 열어 봤다 — 신고 Issue 의 대화에는 있으나 답할 때 표시를 세우는 듣는 쪽이 없었다. */
    public void markMissedAnswerSeen(LocalDateTime answerAt) {
        markAnswered(answerAt);
        this.answerUnread = Boolean.FALSE;
    }

    public boolean isAnswerUnread() {
        return Boolean.TRUE.equals(answerUnread);
    }

    /** 운영자 차례로 돌아온 이유가 답변 뒤의 답글이다 — 새 신고와 달리 이미 한 번 답한 건이다. */
    public boolean replyArrived() {
        return answeredAt != null && status() == ChatVocStatus.WAITING_OPERATOR;
    }

    /**
     * 함정: 초 단위로 저장하는 DB(MySQL {@code TIMESTAMP} 기본 정밀도)에서는 답변과 같은 초에 온
     * 답글이 같은 값이 되어 여전히 답변된 것으로 읽힌다 — 답글이 운영자 큐로 돌아오지 않는다. 그래서
     * 답변의 다음 초보다 이르게 찍지 않는다. 실제 작성 시각은 스레드 항목이 따로 들고 있다.
     */
    public void markReplied(LocalDateTime now) {
        // 답글을 달았으면 답변을 본 것이다. 열람 표시(markAnswerSeen)는 따로 오는 요청이라 실패할 수
        // 있는데, 그러면 차례는 운영자로 넘어가 목록 칩은 사라지고 새 답변 건수에만 남아 둘이 어긋난다.
        this.answerUnread = Boolean.FALSE;
        if (answeredAt == null) {
            this.repliedAt = now;
            return;
        }
        LocalDateTime floor = answeredAt.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        this.repliedAt = now.isBefore(floor) ? floor : now;
    }

    public ChatVocStatus status() {
        boolean operatorSpokeLast = answeredAt != null
                && (repliedAt == null || !repliedAt.isAfter(answeredAt));
        return operatorSpokeLast ? ChatVocStatus.ANSWERED : ChatVocStatus.WAITING_OPERATOR;
    }
}
