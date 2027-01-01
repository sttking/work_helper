package com.daquv.quviagent.limit;

import java.util.function.Supplier;

/** A stand-in for tests without a database: the write runs and no version is kept. */
public final class UnkeptLimits extends LimitVersions {

    public UnkeptLimits() {
        super(null, null, null);
    }

    @Override
    public String change(LimitKind kind, String target, String actor, Supplier<?> now, Supplier<String> write) {
        return write.get();
    }

    @Override
    public long current() {
        return 0;
    }
}
