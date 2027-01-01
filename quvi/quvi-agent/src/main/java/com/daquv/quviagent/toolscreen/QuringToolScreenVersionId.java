package com.daquv.quviagent.toolscreen;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringToolScreenVersionId implements Serializable {

    private String screenId;
    private Long versionNo;
}
