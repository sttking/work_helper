package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadIssuesArgs(String view, Long issueId, String state, String kind, String form, String assignee,
                             String createdBy, String due, String q, String sort, String turn, Integer page,
                             Integer size, Integer offset, List<String> values, String column, String recipient,
                             String from, String to, List<Long> issueIds, Integer skip, Boolean withOpenVoc) {}
