package com.daquv.quvi.chat.entity;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class ChatTextStoreId implements Serializable {

    private String entityType;
    private String entityId;
    private String fieldName;
    private Integer seq;
}
