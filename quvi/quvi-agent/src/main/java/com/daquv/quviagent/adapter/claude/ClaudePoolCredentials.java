package com.daquv.quviagent.adapter.claude;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.PoolCredentials;

/** Claude 의 풀 — 임대는 설정 디렉토리(와 계정에 장기 토큰이 있으면 그 토큰)이고 대화 기록은 {@code projects/} 밑에 있다. */
public final class ClaudePoolCredentials extends PoolCredentials {

    public ClaudePoolCredentials(Book book, Pins pins, Clock clock, Duration limitHold) {
        super(book, pins, clock, limitHold);
    }

    /** 설정으로 정한 계정들 — 한도 표시는 이 프로세스의 메모리뿐이다. 모두 로그인되어 있다고 본다. */
    public ClaudePoolCredentials(List<Account> accounts, Pins pins, Clock clock, Duration limitHold) {
        super(fixed(accounts), pins, clock, limitHold);
    }

    @Override
    protected Lease lease(Entry account) {
        return new ClaudeLease.ConfigDir(account.dir(), account.token());
    }

    @Override
    protected Path leaseDir(Lease lease) {
        return lease instanceof ClaudeLease.ConfigDir dir ? dir.dir() : null;
    }

    @Override
    protected void copyRecord(Path from, Path to, String recordId) {
        ClaudeRecordCopy.copy(from, to, recordId);
    }
}
