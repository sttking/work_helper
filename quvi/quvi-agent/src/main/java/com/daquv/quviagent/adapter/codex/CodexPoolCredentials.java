package com.daquv.quviagent.adapter.codex;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.PoolCredentials;

/** Codex 의 풀 — 임대는 Codex 홈 디렉토리이고 thread 기록(rollout)은 그 밑 {@code sessions/} 에 있다. 장기 토큰은 쓰지 않는다. */
public final class CodexPoolCredentials extends PoolCredentials {

    public CodexPoolCredentials(Book book, Pins pins, Clock clock, Duration limitHold) {
        super(book, pins, clock, limitHold);
    }

    public CodexPoolCredentials(List<Account> accounts, Pins pins, Clock clock, Duration limitHold) {
        super(fixed(accounts), pins, clock, limitHold);
    }

    @Override
    protected Lease lease(Entry account) {
        return new CodexLease(account.dir());
    }

    @Override
    protected Path leaseDir(Lease lease) {
        return lease instanceof CodexLease codex ? codex.home() : null;
    }

    @Override
    protected void copyRecord(Path from, Path to, String recordId) {
        CodexRecordCopy.copy(from, to, recordId);
    }
}
