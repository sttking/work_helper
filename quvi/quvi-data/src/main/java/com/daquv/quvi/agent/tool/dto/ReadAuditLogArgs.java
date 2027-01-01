package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadAuditLogArgs(String view, String actor, String actionKind, String target, String from, String to,
                               Boolean allowed, String actionPrefix, String channel, String tokenId, String requestId,
                               Integer page, Integer limit, Integer offset) {}
