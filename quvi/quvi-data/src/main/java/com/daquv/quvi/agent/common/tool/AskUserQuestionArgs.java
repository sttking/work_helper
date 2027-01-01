package com.daquv.quvi.agent.common.tool;

import java.util.List;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AskUserQuestionArgs(List<UserQuestion> questions) {}
