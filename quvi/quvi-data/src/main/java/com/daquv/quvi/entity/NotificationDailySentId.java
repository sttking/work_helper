package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDate;

/** {@link NotificationDailySent} 복합 PK (universe_id, recipient_id, sent_day). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationDailySentId implements Serializable {
    private Long universeId;
    private String recipientId;
    private LocalDate sentDay;
}
