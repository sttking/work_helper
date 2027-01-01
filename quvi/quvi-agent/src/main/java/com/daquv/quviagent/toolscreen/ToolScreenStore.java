package com.daquv.quviagent.toolscreen;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.store.LongTexts;

/**
 * Tool Screen 을 두는 곳 — 서버와 도구마다 하나, 변경마다 번호 하나. 최근 {@value #KEEP} 개의 변경만 둔다.
 *
 * <p>권한을 보지 않고 Audit Log 도 남기지 않는다 — 사람의 일은 {@link ToolScreens} 를 지난다.
 */
@Component
public class ToolScreenStore {

    static final int KEEP = 20;
    static final String TEXT = "tool_screen";
    static final String HTML = "html";
    static final String OUTPUT_SCHEMA = "outputSchema";
    private static final int RETRIES = 3;

    enum Kind {
        SET, DELETE, RESTORE;

        String stored() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** 지금 그리는 Tool Screen 의 자리. */
    public record Attached(String server, String tool, long version) {
    }

    public record Drawn(String server, String tool, long version, String html) {
    }

    /** @param drawn 지금 그리는 번호. 지웠으면 null. @param failedAt 지금 그리는 것이 마지막으로 그리지 못한 때(UTC). 없으면 null */
    record Row(String screenId, String server, String tool, long version, Long drawn, LocalDateTime failedAt) {
    }

    /** @param changedAt UTC 벽시계. @param hasHtml 되돌릴 수 있는 번호인가 — 지운 기록에는 HTML 이 없다 */
    record Change(long version, String kind, String by, LocalDateTime changedAt, String reason, boolean hasHtml) {
    }

    private final QuringToolScreenRepository screens;
    private final QuringToolScreenVersionRepository versions;
    private final LongTexts texts;
    private final TransactionTemplate tx;

    ToolScreenStore(QuringToolScreenRepository screens, QuringToolScreenVersionRepository versions, LongTexts texts,
                    PlatformTransactionManager transactions) {
        this.screens = screens;
        this.versions = versions;
        this.texts = texts;
        this.tx = new TransactionTemplate(transactions);
    }

    /** 지금 그리는 것 전부. */
    public List<Attached> attached() {
        return screens.findByDrawnVersionNoIsNotNull().stream()
                .map(s -> new Attached(s.getServerName(), s.getToolName(), s.getDrawnVersionNo())).toList();
    }

    public Optional<Attached> attached(String server, String tool) {
        return screens.findByServerNameAndToolName(server, tool).filter(s -> s.getDrawnVersionNo() != null)
                .map(s -> new Attached(server, tool, s.getDrawnVersionNo()));
    }

    public Optional<Drawn> drawn(String server, String tool) {
        return tx.execute(status -> screens.findByServerNameAndToolName(server, tool)
                .filter(s -> s.getDrawnVersionNo() != null)
                .flatMap(s -> Optional.ofNullable(texts.read(TEXT, key(s.getScreenId(), s.getDrawnVersionNo()), HTML))
                        .map(html -> new Drawn(server, tool, s.getDrawnVersionNo(), html))));
    }

    /** 그 서버의 도구들이 지금 쓰는 Tool Screen 의 수. */
    public int count(String server) {
        return (int) screens.countByServerNameAndDrawnVersionNoIsNotNull(server);
    }

    /** 그 서버의 것을 이력까지 모두 지운다 — 부르는 쪽의 트랜잭션 안에서. */
    public void purge(String server) {
        for (QuringToolScreen s : screens.findByServerName(server)) {
            versions.findByScreenIdOrderByVersionNoDesc(s.getScreenId())
                    .forEach(v -> texts.delete(TEXT, key(s.getScreenId(), v.getVersionNo())));
            versions.deleteByScreen(s.getScreenId());
        }
        screens.deleteByServer(server);
    }

    /** 그 번호가 아직 그리는 것일 때만 적는다 — 이미 고친 화면에 지난 화면의 실패가 남지 않는다. */
    public void failed(String server, String tool, long version) {
        tx.executeWithoutResult(status -> screens.failed(server, tool, version, now()));
    }

    List<Row> rows() {
        return screens.findAllByOrderByServerNameAscToolNameAsc().stream().map(ToolScreenStore::row).toList();
    }

    Optional<Row> row(String server, String tool) {
        return screens.findByServerNameAndToolName(server, tool).map(ToolScreenStore::row);
    }

    /** 최근 것이 앞이다. */
    List<Change> changes(String screenId) {
        return versions.findByScreenIdOrderByVersionNoDesc(screenId).stream()
                .map(v -> new Change(v.getVersionNo(), v.getChangeKind(), v.getChangedBy(), v.getChangedAt(),
                        v.getReason(), !Kind.DELETE.stored().equals(v.getChangeKind()))).toList();
    }

    String html(String screenId, long version) {
        return texts.read(TEXT, key(screenId, version), HTML);
    }

    /** @return 그 번호를 붙일 때 도구가 밝힌 {@code outputSchema}. 밝히지 않았으면 null */
    String outputSchema(String screenId, long version) {
        return texts.read(TEXT, key(screenId, version), OUTPUT_SCHEMA);
    }

    /** @return 새 번호 */
    long set(String server, String tool, String html, String outputSchema, String by, String reason) {
        return retrying(() -> append(server, tool, Kind.SET, html, outputSchema, by, reason));
    }

    /** @return 지울 것이 있었는가 */
    boolean delete(String server, String tool, String by, String reason) {
        return retrying(() -> {
            QuringToolScreen s = screens.findByServerNameAndToolName(server, tool).orElse(null);
            if (s == null || s.getDrawnVersionNo() == null) {
                return false;
            }
            append(server, tool, Kind.DELETE, null, null, by, reason);
            return true;
        });
    }

    /** @return 새 번호. 그 번호가 없거나 HTML 이 없는 기록이면 비어 있다 */
    Optional<Long> restore(String server, String tool, long version, String by, String reason) {
        return retrying(() -> {
            QuringToolScreen s = screens.findByServerNameAndToolName(server, tool).orElse(null);
            if (s == null || versions.findByScreenIdAndVersionNo(s.getScreenId(), version).isEmpty()) {
                return Optional.<Long>empty();
            }
            String html = html(s.getScreenId(), version);
            return html == null ? Optional.<Long>empty() : Optional.of(append(server, tool, Kind.RESTORE, html,
                    outputSchema(s.getScreenId(), version), by, reason));
        });
    }

    private long append(String server, String tool, Kind kind, String html, String outputSchema, String by,
                        String reason) {
        QuringToolScreen s = screens.findByServerNameAndToolName(server, tool).orElse(null);
        String id = s == null ? UUID.randomUUID().toString() : s.getScreenId();
        long number = s == null ? 1 : s.getVersionNo() + 1;
        if (s == null) {
            screens.saveAndFlush(QuringToolScreen.builder().screenId(id).serverName(server).toolName(tool)
                    .versionNo(number).drawnVersionNo(number).build());
        }
        versions.saveAndFlush(QuringToolScreenVersion.builder().screenId(id).versionNo(number)
                .changeKind(kind.stored()).changedBy(by).changedAt(now()).reason(reason).build());
        if (html != null) {
            texts.write(TEXT, key(id, number), HTML, html);
            if (outputSchema != null) {
                texts.write(TEXT, key(id, number), OUTPUT_SCHEMA, outputSchema);
            }
        }
        if (kind == Kind.DELETE) {
            screens.takeDown(id, number);
        } else {
            screens.move(id, number, number);
        }
        for (QuringToolScreenVersion old : versions.findByScreenIdOrderByVersionNoDesc(id)) {
            if (old.getVersionNo() <= number - KEEP) {
                texts.delete(TEXT, key(id, old.getVersionNo()));
                versions.deleteOne(id, old.getVersionNo());
            }
        }
        return number;
    }

    // 같은 도구를 둘이 한꺼번에 고치면 번호가 겹친다 — 다시 읽어 다음 번호로 쓴다.
    private <T> T retrying(Supplier<T> write) {
        for (int attempt = 1; ; attempt++) {
            try {
                return tx.execute(status -> write.get());
            } catch (DataIntegrityViolationException e) {
                if (attempt == RETRIES) {
                    throw e;
                }
            }
        }
    }

    private static Row row(QuringToolScreen s) {
        return new Row(s.getScreenId(), s.getServerName(), s.getToolName(), s.getVersionNo(), s.getDrawnVersionNo(),
                s.getFailedAt());
    }

    private static String key(String screenId, long version) {
        return screenId + ":" + version;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(Clock.systemUTC()).withNano(0);
    }
}
