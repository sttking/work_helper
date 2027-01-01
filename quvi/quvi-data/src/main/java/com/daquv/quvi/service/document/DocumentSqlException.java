package com.daquv.quvi.service.document;

/** agent 가 쓴 문서 함수 문장을 DuckDB 가 받아들이지 않았다 — 메시지가 그대로 agent 에게 돌아가 다음 시도에서 고친다. */
public class DocumentSqlException extends RuntimeException {

    public DocumentSqlException(String message, Throwable cause) {
        super(message, cause);
    }
}
