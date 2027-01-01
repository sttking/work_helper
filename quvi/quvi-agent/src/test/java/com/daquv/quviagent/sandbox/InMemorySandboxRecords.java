package com.daquv.quviagent.sandbox;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class InMemorySandboxRecords implements SandboxRecords {

    final Map<String, SandboxRecord> rows = new LinkedHashMap<>();

    @Override
    public synchronized Optional<SandboxRecord> find(String sessionId) {
        return Optional.ofNullable(rows.get(sessionId));
    }

    @Override
    public synchronized void save(SandboxRecord record) {
        rows.put(record.sessionId(), record);
    }

    @Override
    public synchronized void delete(String sessionId) {
        rows.remove(sessionId);
    }

    @Override
    public synchronized boolean use(String sessionId, String instanceId, Instant now) {
        SandboxRecord r = rows.get(sessionId);
        if (r == null || r.state() != SandboxRecord.State.RUNNING || instanceId != null && !instanceId.equals(r.instanceId())) {
            return false;
        }
        rows.put(sessionId, r.withState(SandboxRecord.State.RUNNING, now, null));
        return true;
    }

    @Override
    public synchronized boolean stopIdle(String sessionId, Instant before, Instant now) {
        SandboxRecord r = rows.get(sessionId);
        if (r == null || r.state() != SandboxRecord.State.RUNNING || !r.lastUsedAt().isBefore(before)) {
            return false;
        }
        rows.put(sessionId, r.withState(SandboxRecord.State.STOPPED, r.lastUsedAt(), now));
        return true;
    }

    @Override
    public synchronized boolean running(String sessionId, String containerName, String image, Instant now) {
        SandboxRecord r = rows.get(sessionId);
        if (r == null) {
            return false;
        }
        rows.put(sessionId, new SandboxRecord(sessionId, r.instanceId(), containerName, image,
                r.state() == SandboxRecord.State.DISCARDING ? r.state() : SandboxRecord.State.RUNNING, now, null));
        return true;
    }

    @Override
    public boolean turnElsewhere(String sessionId, String instanceId) {
        return false;
    }

    @Override
    public synchronized List<SandboxRecord> idle(Instant before, String instanceId) {
        return rows.values().stream().filter(r -> r.state() == SandboxRecord.State.RUNNING
                && r.lastUsedAt().isBefore(before) && (instanceId == null || instanceId.equals(r.instanceId()))).toList();
    }

    @Override
    public synchronized List<SandboxRecord> stoppedBefore(Instant before, String instanceId) {
        return rows.values().stream().filter(r -> r.state() == SandboxRecord.State.STOPPED
                && r.stoppedAt().isBefore(before) && (instanceId == null || instanceId.equals(r.instanceId()))).toList();
    }

    @Override
    public synchronized List<SandboxRecord> discarding(String instanceId) {
        return rows.values().stream().filter(r -> r.state() == SandboxRecord.State.DISCARDING
                && (instanceId == null || instanceId.equals(r.instanceId()))).toList();
    }
}
