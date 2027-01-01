package com.daquv.quviagent.relay;

import lombok.extern.slf4j.Slf4j;

/** 감사를 구조화한 한 줄 로그로 남긴다 — {@code key=value} 만, 글 값은 없다. */
@Slf4j
public final class LoggingAuditLog implements AuditLog {

    @Override
    public void record(AuditEntry e) {
        log.info("audit action={} session={} workflow={} actor={} tool={} confirmation={} code={} argBytes={} resultBytes={}"
                        + " tokenId={} callId={} basis={} blocked={}",
                e.action(), e.sessionId(), e.workflowId(), e.actor(), e.tool(), e.confirmationId(), e.code(),
                e.argBytes(), e.resultBytes(), e.tokenId(), e.callId(), e.basis(), e.blocked());
    }
}
