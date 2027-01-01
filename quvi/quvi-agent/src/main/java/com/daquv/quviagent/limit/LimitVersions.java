package com.daquv.quviagent.limit;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Organization Limit 의 이력(BND-I3) — 한도를 바꾸는 것은 모두 {@link #change} 를 지난다: 바꾸는 쓰기와 그 뒤의 내용 한 판이 함께 저장되거나
 * 함께 없던 일이 된다. 내용이 그대로면 판이 없다.
 */
@Component
public class LimitVersions {

    static final String TEXTS = "limit_version";
    private static final String CONTENT = "content";

    /** 한도 하나의 한 판 — {@code content} 는 바꾼 뒤의 내용 전체이고, 목록에서는 null 이다. */
    public record Version(long no, String limit, String target, String changedBy, Instant changedAt, JsonNode content) {
    }

    /**
     * 한 순간의 한도 전부.
     *
     * @param no          그 순간의 번호 — 아직 판이 없었으면 0
     * @param standing    한도마다 그때의 판
     * @param notRecorded 그때까지 판이 없던 한도의 첫 판 — 그 앞의 내용은 남아 있지 않다
     */
    public record State(long no, List<Version> standing, List<Version> notRecorded) {
    }

    private final QuringLimitVersionRepository versions;
    private final LongTexts texts;
    private final TransactionTemplate tx;

    LimitVersions(QuringLimitVersionRepository versions, LongTexts texts, PlatformTransactionManager txm) {
        this.versions = versions;
        this.texts = texts;
        this.tx = new TransactionTemplate(txm);
    }

    /**
     * 한도 하나를 바꾼다. 이미 열린 트랜잭션이 있으면 그 안이다.
     *
     * @param now   그 한도의 지금 내용 — 쓰기 앞뒤로 한 번씩 읽는다. 이름·id·수와 관리자가 한도로 적은 글만 담는다(BND-I7)
     * @param write 쓰기. 거절했으면 그 까닭, 썼으면 null
     * @return {@code write} 의 답 그대로 — 거절이면 아무것도 저장되지 않는다
     */
    public String change(LimitKind kind, String target, String actor, Supplier<?> now, Supplier<String> write) {
        return tx.execute(status -> {
            // 내용을 읽기 전에 정한다 — 읽은 뒤에 정하면 그 사이 저장된 다른 바꿈이 빠진 내용이 다음 번호로 남는다.
            long no = versions.latest() + 1;
            String before = json(now.get());
            String refused = write.get();
            if (refused != null) {
                status.setRollbackOnly();
                return refused;
            }
            String after = json(now.get());
            if (!after.equals(before)) {
                versions.saveAndFlush(new QuringLimitVersion(no, kind.word(), target, actor,
                        LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)));
                texts.write(TEXTS, String.valueOf(no), CONTENT, after);
            }
            return null;
        });
    }

    /** 지금의 번호 — 아직 바꾼 적이 없으면 0. */
    @Transactional(readOnly = true)
    public long current() {
        return versions.latest();
    }

    /** 최근의 판 — 새것부터, 내용 없이. */
    @Transactional(readOnly = true)
    public List<Version> recent(int count) {
        return versions.findAllByOrderByVersionNoDesc(PageRequest.of(0, count)).stream().map(v -> version(v, null)).toList();
    }

    /** @return 그런 번호가 아직 없으면 null */
    @Transactional(readOnly = true)
    public State at(long no) {
        return no < 1 || no > versions.latest() ? null : state(no);
    }

    @Transactional(readOnly = true)
    public State at(Instant time) {
        return state(versions.latestAt(LocalDateTime.ofInstant(time, ZoneOffset.UTC)));
    }

    private State state(long no) {
        List<QuringLimitVersion> standing = versions.standingAt(no);
        Map<String, String> contents = texts.readMany(TEXTS,
                standing.stream().map(v -> String.valueOf(v.getVersionNo())).toList(), CONTENT);
        return new State(no, standing.stream().map(v -> version(v, contents.get(String.valueOf(v.getVersionNo())))).toList(),
                versions.firstAfter(no).stream().map(v -> version(v, null)).toList());
    }

    private static Version version(QuringLimitVersion v, String content) {
        try {
            return new Version(v.getVersionNo(), v.getLimitKind(), v.getTarget(), v.getChangedBy(),
                    v.getChangedAt().toInstant(ZoneOffset.UTC), content == null ? null : JsonMappers.DEFAULT.readTree(content));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the content of limit version " + v.getVersionNo() + " is not JSON", e);
        }
    }

    private static String json(Object content) {
        try {
            return JsonMappers.SORTED.writeValueAsString(content);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a limit's content cannot be written", e);
        }
    }
}
