package com.daquv.quviagent.coordination;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringInstanceId implements Serializable {

    private String instanceId;
    private String bootId;
}
