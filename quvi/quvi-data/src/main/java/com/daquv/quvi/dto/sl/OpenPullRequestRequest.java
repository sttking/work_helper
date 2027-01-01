package com.daquv.quvi.dto.sl;

import lombok.Data;

import java.util.List;

@Data
public class OpenPullRequestRequest {
    private String title;
    private String description;
    private List<String> selectedEntries;
}
