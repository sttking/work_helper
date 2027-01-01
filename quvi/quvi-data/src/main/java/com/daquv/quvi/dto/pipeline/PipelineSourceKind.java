package com.daquv.quvi.dto.pipeline;

/** HTTP·DB 는 원천을 부르고, FILE 은 사람이 올린 파일을 읽고, TABLE 은 정의에 적은 값 표를 읽는다. */
public enum PipelineSourceKind {
    HTTP, DB, FILE, TABLE
}
