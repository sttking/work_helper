package com.daquv.quvi.service.pipeline;

/** 실행을 FAILED 로 끝내는 사유 — 메시지가 운영자에게 보이는 실패 이유다(DP-C2). */
public class PipelineRunFailure extends RuntimeException {

    public PipelineRunFailure(String reason) {
        super(reason);
    }

    public PipelineRunFailure(String reason, Throwable cause) {
        super(reason, cause);
    }
}
