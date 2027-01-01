package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 한 process(instance id + boot id) 앞으로 보낸 신호 한 건 — 받는 쪽이 꺼낼 때 지운다. 받는 process 가 죽으면 그 우편도 함께 지워진다.
 *
 * <p>{@code message_id} 의 사전순이 보낸 쪽 기준 도착순이다. 본문이 칸보다 길면 {@code payload} 는 비고 text_store 에 둔다.
 */
@Entity
@Table(name = "quvi_instance_message")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InstanceMessage {

    public static final int PAYLOAD_MAX_BYTES = 4000;

    @Id
    @Column(name = "message_id", length = 40, nullable = false)
    private String messageId;

    @Column(name = "instance_id", length = 255, nullable = false)
    private String instanceId;

    @Column(name = "boot_id", length = 36, nullable = false)
    private String bootId;

    @Column(name = "kind", length = 30, nullable = false)
    private String kind;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "payload", length = PAYLOAD_MAX_BYTES)
    private String payload;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "payload_in_text_store", nullable = false)
    private Boolean payloadInTextStore;
}
