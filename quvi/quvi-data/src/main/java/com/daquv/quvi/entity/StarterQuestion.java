package com.daquv.quvi.entity;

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

/**
 * 빈 채팅 화면이 대신 써 주는 첫 질문 — 고르면 입력칸에 채워질 뿐 <b>보내지 않는다</b>. 사람이 고쳐서
 * 보내거나 그대로 보낸다. 그대로 보내도 실행되는 질의라, 안내문이 아니라 그 Universe 의 데이터에 닿는 문장이어야 한다.
 *
 * <p>invariant: Universe 하나에 매인다. 무엇을 물어볼 만한지는 그 Universe 가 감싼 소스가 정한다.
 *
 * <p>{@code active} 는 삭제와 다른 축이다 — 잠시 내렸다 올리는 자리이므로 내리는 데 본문을 잃지
 * 않는다.
 */
@Entity
@Table(name = "quvi_starter_question")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StarterQuestion {

    /** Universe 하나가 들 수 있는 문항 수. 빈 화면 한 칸에 담기는 만큼이 상한이다. */
    public static final int MAX_PER_UNIVERSE = 10;

    /** 본문 길이 상한. 컬럼 폭이 아니라 <b>한 줄로 읽히는 길이</b>가 기준이다. */
    public static final int MAX_LENGTH = 200;

    /** 고정 문항 아래에 통과한 gold 를 뽑아 세울 수 있는 칸 수의 상한. 칩이 입력창 위를 덮지 않는 만큼이다. */
    public static final int MAX_GOLD_DRAW = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_starter_question")
    @SequenceGenerator(name = "seq_quvi_starter_question",
            sequenceName = "seq_quvi_starter_question", allocationSize = 1)
    @Column(name = "starter_question_id", nullable = false)
    private Long starterQuestionId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "question", nullable = false, length = 1000)
    private String question;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "active", nullable = false)
    private Boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public StarterQuestion(Long universeId, String question, int sortOrder) {
        this.universeId = universeId;
        this.question = question;
        this.sortOrder = sortOrder;
        this.active = Boolean.TRUE;
        this.createdAt = LocalDateTime.now();
    }

    public void edit(String question) {
        this.question = question;
    }

    public void moveTo(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isActive() {
        return Boolean.TRUE.equals(active);
    }
}
