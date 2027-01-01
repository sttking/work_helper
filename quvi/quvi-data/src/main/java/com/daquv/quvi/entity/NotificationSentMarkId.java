package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link NotificationSentMark} 복합 PK (universe_id, recipient_id, fingerprint). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationSentMarkId implements Serializable {
    private Long universeId;
    private String recipientId;
    private String fingerprint;
}
