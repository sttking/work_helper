package com.daquv.quvi.dto.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;

import java.util.List;

/**
 * preview 의 결과 — 한 쪽에서 받은 레코드 수, 레코드 몇 개(싣지 않거나 암호화해 싣는 칸의 값은 가린 JSON), 찾은 모양.
 * {@code arrays} 는 자식 테이블이 될 레코드 배열의 경로다.
 */
public record PipelinePreviewView(String stream, int fetched, List<String> sample, List<Field> fields,
                                  List<String> arrays) {

    /**
     * 찾은 field 하나 — {@code path} 는 레코드(배열 안이면 그 원소) 안의 점 경로, {@code type} 은 값이 모두 맞는 중립 type 이다
     * (값이 없으면 TEXT). {@code arrayPath} 는 이 field 가 든 레코드 배열, 맨 위면 null.
     */
    public record Field(String path, NeutralType type, Integer length, Integer precision, Integer scale,
                        String arrayPath) {
    }
}
