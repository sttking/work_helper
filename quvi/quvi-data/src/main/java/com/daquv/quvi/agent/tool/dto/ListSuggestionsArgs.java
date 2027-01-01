package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ListSuggestions 인자. view 를 비우면 list, status 를 비우면 미판정만. limit·offset 은 list 에서는 행, batches 에서는 Batch 머리를
 * 센다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListSuggestionsArgs(String view, String status, String kind, String action, String source, String q,
                                  String sort, String batch, Boolean loose, Integer limit, Integer offset,
                                  String id) {}
