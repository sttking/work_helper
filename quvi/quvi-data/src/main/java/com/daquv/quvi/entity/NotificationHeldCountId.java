package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link NotificationHeldCount} 복합 PK (universe_id, recipient_id, reason). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationHeldCountId implements Serializable {
    private Long universeId;
    private String recipientId;
    private String reason;
}
