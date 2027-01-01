package com.daquv.quviagent.sandbox;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.daquv.quviagent.storedvalue.StoredValues;

/** {@link SandboxRecords} 를 agent 의 DB 에 둔다. 행 하나가 한 줄 문장으로 바뀌므로 트랜잭션은 저장소 호출 하나다. */
public final class DbSandboxRecords implements SandboxRecords {

    private final QuringSandboxRepository repository;
    private final long staleSeconds;

    /** @param staleSeconds heartbeat 가 이만큼 늦은 인스턴스는 죽은 것으로 본다 */
    DbSandboxRecords(QuringSandboxRepository repository, long staleSeconds) {
        this.repository = repository;
        this.staleSeconds = staleSeconds;
    }

    @Override
    public Optional<SandboxRecord> find(String sessionId) {
        return repository.findById(sessionId).map(DbSandboxRecords::toRecord);
    }

    @Override
    public void save(SandboxRecord r) {
        repository.save(new QuringSandbox(r.sessionId(), r.instanceId(), r.containerName(), r.image(),
                StoredValues.write(r.state()), utc(r.lastUsedAt()), r.stoppedAt() == null ? null : utc(r.stoppedAt())));
    }

    @Override
    public void delete(String sessionId) {
        repository.deleteById(sessionId);
    }

    @Override
    public List<SandboxRecord> idle(Instant lastUsedBefore, String instanceId) {
        return repository.idle(utc(lastUsedBefore), instanceId).stream().map(DbSandboxRecords::toRecord).toList();
    }

    @Override
    public List<SandboxRecord> stoppedBefore(Instant stoppedBefore, String instanceId) {
        return repository.stoppedBefore(utc(stoppedBefore), instanceId).stream().map(DbSandboxRecords::toRecord)
                .toList();
    }

    @Override
    public List<SandboxRecord> discarding(String instanceId) {
        return repository.discarding(instanceId).stream().map(DbSandboxRecords::toRecord).toList();
    }

    @Override
    public boolean use(String sessionId, String instanceId, Instant now) {
        return repository.use(sessionId, instanceId, utc(now)) > 0;
    }

    @Override
    public boolean stopIdle(String sessionId, Instant lastUsedBefore, Instant now) {
        return repository.stopIdle(sessionId, utc(lastUsedBefore), utc(now)) > 0;
    }

    @Override
    public boolean running(String sessionId, String containerName, String image, Instant now) {
        return repository.running(sessionId, containerName, image, utc(now)) > 0;
    }

    @Override
    public boolean turnElsewhere(String sessionId, String instanceId) {
        return repository.turnsElsewhere(sessionId, instanceId, staleSeconds) > 0;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static SandboxRecord toRecord(QuringSandbox s) {
        return new SandboxRecord(s.getSessionId(), s.getInstanceId(), s.getContainerName(), s.getImage(),
                StoredValues.read(SandboxRecord.State.class, s.getState()), s.getLastUsedAt().toInstant(ZoneOffset.UTC),
                s.getStoppedAt() == null ? null : s.getStoppedAt().toInstant(ZoneOffset.UTC));
    }
}
