package com.daquv.quvi.agent.common.tool.workspace;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Bash 인자 — 한 번에 도는 셸 스크립트 하나. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BashArgs(String command) {}
