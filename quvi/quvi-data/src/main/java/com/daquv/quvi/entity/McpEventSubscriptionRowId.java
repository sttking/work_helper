package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link McpEventSubscriptionRow} 복합 PK (universe_id, subscription_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class McpEventSubscriptionRowId implements Serializable {
    private Long universeId;
    private String subscriptionId;
}
