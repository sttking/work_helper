package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link DataEndpointShareTarget} 복합 PK (bookmark_id, user_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DataEndpointShareTargetId implements Serializable {
    private Long bookmarkId;
    private String userId;
}
