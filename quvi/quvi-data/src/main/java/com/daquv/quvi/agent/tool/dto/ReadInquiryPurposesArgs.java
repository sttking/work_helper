package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 계약: 날짜는 글로 받는다 — 역직렬화가 터지면 agent 가 무엇이 틀렸는지 못 받는다. {@code choiceIds} 도 같은 까닭으로 글 목록이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadInquiryPurposesArgs(String view, String from, String to, String userId, String code,
                                      List<String> choiceIds, Integer page, Integer size, Integer offset) {}
