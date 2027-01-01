package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link VersionItemLatest} 복합 PK (version_chain, item_hash). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VersionItemLatestId implements Serializable {
    private String versionChain;
    private String itemHash;
}
