package com.daquv.quvi.agent.common.tool;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SkillArgs(String skill) {}
