package com.daquv.quviagent.adapter.event;

public enum WorkflowStatus {
    COMPLETED, INTERRUPTED, FAILED;

    public String wireName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
