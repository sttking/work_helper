package com.daquv.quviagent.store;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringSessionMemberId implements Serializable {

    private String sessionId;
    private String memberId;
}
