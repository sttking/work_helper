package com.daquv.quviagent.store;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuringTextStoreId implements Serializable {

    private String entityType;
    private String entityId;
    private String fieldName;
    private int seq;
}
