package com.daquv.quviagent.customcontext;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
class QuviTextPieceId implements Serializable {

    private String entityType;
    private String entityId;
    private String fieldName;
    private Integer seq;
}
