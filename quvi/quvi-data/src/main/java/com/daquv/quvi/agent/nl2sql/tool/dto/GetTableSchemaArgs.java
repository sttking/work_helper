package com.daquv.quvi.agent.nl2sql.tool.dto;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * GetTableSchema tool arguments.
 *
 * <p>agent가 후보 테이블({@code SemanticTable.name}) 리스트를 지정해 schema(semantic columns + expressions)를
 * 요청한다. 질의(SQL_AGENT)와 SL 편집(운영자 agent) 양쪽이 이 도구를 쓴다.
 *
 * <p>응답에는 명시한 semantic table의 INCLUDED semantic column + 그 semantic column 을 참조하는 expression + 그 semantic table들 사이의
 * join이 함께 반환된다 — agent가 raw DDL을 모두 받지 않고 SL 큐레이션을 semantic table 단위로 on-demand
 * 조회하기 위한 selective view.
 *
 * <p>응답은 <b>함께 읽을 수 있는 묶음</b> 단위이고 {@code dialect} 는 table 이 아니라 묶음에 달린다.
 * agent 는 문장마다 그 문장이 참조한 묶음의 dialect 로 쓰며 — 프롬프트 단수 {@code {dialect}} 가
 * 은퇴한 이유 — 묶음을 가로지르는 문장은 쓰지 않는다. 묶음은 익명이라 어느 소스인지는 말하지 않는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GetTableSchemaArgs(List<String> tables) {

    /** 중복·blank 를 뺀 요청 목록 (순서 보존). */
    public List<String> requestedTables() {
        List<String> merged = new ArrayList<>();
        if (tables != null) {
            for (String t : tables) {
                if (t != null && !t.isBlank() && !merged.contains(t)) merged.add(t);
            }
        }
        return merged;
    }
}
