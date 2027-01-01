package com.daquv.quviagent.usage;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringSessionModelUsageId implements Serializable {

    private String sessionId;
    private String orchestrator;
    private String modelName;
}
