package com.daquv.quviagent.apps;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringAppReportVersionId implements Serializable {

    private String appId;
    private Long versionNo;
}
