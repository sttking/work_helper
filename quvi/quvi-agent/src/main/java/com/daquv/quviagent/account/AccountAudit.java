package com.daquv.quviagent.account;

import java.time.Instant;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/** 로그인·토큰의 감사 한 줄 — 행위자·문(또는 대상)·결과 이름뿐이고 비밀번호·코드·토큰은 싣지 않는다. */
@Component
public class AccountAudit {

    private final AuditLog log;

    AccountAudit(AuditLog log) {
        this.log = log;
    }

    public void record(String actor, AuditEntry.Action action, String target, String code) {
        log.record(new AuditEntry(Instant.now(), null, null, actor, action, target, null, code, null, null));
    }
}
