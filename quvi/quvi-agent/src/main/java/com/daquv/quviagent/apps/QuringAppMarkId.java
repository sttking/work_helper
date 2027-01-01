package com.daquv.quviagent.apps;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringAppMarkId implements Serializable {

    private String userId;
    private String appId;
}
