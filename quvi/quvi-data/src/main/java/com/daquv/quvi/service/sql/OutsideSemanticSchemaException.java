package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;

/**
 * 관문이 semantic schema 밖 참조로 거부한 문장 — 예외로 거부를 올리는 표면이 그 등급({@link SemanticSchemaRefusal#code})을 잃지 않게 싣는다.
 * 실행 전 거절로 읽힌다 — 보고서 갱신은 그 사유를 일시적 실패가 아니라 고칠 사유로 보인다.
 */
public class OutsideSemanticSchemaException extends RefusedBeforeExecutionException {

    private final transient SemanticSchemaRefusal refusal;

    public OutsideSemanticSchemaException(SemanticSchemaRefusal refusal) {
        super(ExceptionMessage.INVALID_INPUT, refusal.message());
        this.refusal = refusal;
    }

    public SemanticSchemaRefusal refusal() {
        return refusal;
    }
}
