package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ImportTables 의 인자 — source 마다 쓰는 칸만 읽는다(db: dbSourceId·schema·database·tables, tables 가 없으면 목록의
 * query·limit 까지. ddl: dbSourceId·schema·database·file).
 *
 * @param sessionId 카드가 읽을 작업 공간 — 첫 호출이 그 대화의 것으로 채운다. agent 가 준 값은 읽지 않는다
 * @param sha256    첫 호출이 읽은 파일의 지문 — 누를 때 파일이 바뀌었으면 쓰지 않는다. agent 가 준 값은 읽지 않는다
 * @param preview   db 에서 tables 와 함께 주면 카드 없이 바뀔 것만 읽는다
 * @param confirm   확인 카드의 [적용] 만 실행으로 읽는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportTablesArgs(String source, Long dbSourceId, String schema, String database, List<String> tables,
                               String query, Integer limit, String file, String sessionId, String sha256,
                               Boolean preview, Boolean confirm) {}
