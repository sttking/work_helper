package com.daquv.quviagent.usage;

import java.io.Serializable;
import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringAccountUsageId implements Serializable {

    private String orchestrator;
    private String accountName;
    private String windowName;
    private LocalDateTime bucketStart;
}
