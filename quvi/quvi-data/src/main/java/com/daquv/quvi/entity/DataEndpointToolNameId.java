package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link DataEndpointToolName} 복합 PK (user_id, tool_name). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DataEndpointToolNameId implements Serializable {
    private String userId;
    private String toolName;
}
