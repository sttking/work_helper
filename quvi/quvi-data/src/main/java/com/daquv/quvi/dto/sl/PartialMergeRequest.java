package com.daquv.quvi.dto.sl;

import lombok.Data;

import java.util.List;

@Data
public class PartialMergeRequest {
    private List<String> selectedEntries; // "category:name" 형식 (e.g. "table:inventory", "column:inventory.col1")
}
