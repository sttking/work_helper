package com.daquv.quvi.service.workflow;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;

import lombok.RequiredArgsConstructor;

/**
 * 한 turn 의 실행 단계가 아닌 기록 — 조립 기록, Semantic Layer 검색 기록, turn 끝의 state 체크포인트. 실행 단계가 아니므로
 * Node 행으로 두지 않고 그 turn 의 Workflow 를 주인으로 한 text_store 칸({@code <종류>:<기록 시각>})에 둔다. 재개는 같은
 * workflowId 아래 칸을 하나 더 쓴다.
 *
 * <p>기록 시각은 칸 이름에 산다 — 본문은 종류마다 제 모양 그대로다(체크포인트는 재개가 그대로 되읽는 state map 이다). 본문은
 * at-rest 봉투에 담는다.
 */
@Service
@RequiredArgsConstructor
public class TurnRecords {

    /** 배포에 저장되는 칸 이름 앞부분이다 — 바꾸지 않는다. 앞부분과 시각을 합쳐 text_store 칸 폭(30)에 든다. */
    public enum Kind {
        ASSEMBLY("turnAssembly:"), RETRIEVAL("retrieval:"), FINAL_STATE("finalState:");

        private final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }

        public String prefix() {
            return prefix;
        }

        static Kind ofField(String field) {
            for (Kind kind : values()) {
                if (field.startsWith(kind.prefix)) {
                    return kind;
                }
            }
            return null;
        }
    }

    // 사전 순이 시각 순이다 — 칸 이름만으로 최신을 고른다.
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final TextStoreService textStoreService;
    private final StoredValueCipher storedValueCipher;

    public record Handle(String workflowId, String field, LocalDateTime recordedAt) {
    }

    public record Entry(Kind kind, String field, LocalDateTime recordedAt) {
    }

    /** @param text 본문. 못 읽으면({@code unreadable}) null */
    public record Body(Entry entry, String text, boolean unreadable) {
    }

    /** 그 시각에 쓴 기록을 하나 더 둔다. */
    public Handle append(String workflowId, Kind kind, LocalDateTime recordedAt, String text) {
        Handle handle = vacant(workflowId, kind, recordedAt);
        rewrite(handle, text);
        return handle;
    }

    /** 그 시각의 빈 칸 — 같은 종류·같은 ms 의 칸이 이미 있으면 1ms 씩 뒤로 민다. 쓰지는 않는다. */
    public Handle vacant(String workflowId, Kind kind, LocalDateTime recordedAt) {
        LocalDateTime at = recordedAt.truncatedTo(ChronoUnit.MILLIS);
        while (textStoreService.exists(TextStoreEntityType.WORKFLOW, workflowId, field(kind, at))) {
            at = at.plus(1, ChronoUnit.MILLIS);
        }
        return new Handle(workflowId, field(kind, at), at);
    }

    /** @param text 비우지 않는다 — 빈 글은 칸을 남기지 않아 기록이 없는 것이 된다 */
    public void rewrite(Handle handle, String text) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, handle.workflowId(), handle.field(),
                storedValueCipher.seal(text));
    }

    public static String field(Kind kind, LocalDateTime recordedAt) {
        return kind.prefix() + TIME.format(recordedAt);
    }

    /** 그 turn 의 모든 종류의 기록, 기록 시각 순. 본문은 읽지 않는다. */
    public List<Entry> entries(String workflowId) {
        List<Entry> out = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            out.addAll(entries(workflowId, kind));
        }
        out.sort(Comparator.comparing(Entry::recordedAt));
        return out;
    }

    /** 그 종류의 기록, 기록 시각 순. 이름을 못 읽는 칸은 뺀다. */
    public List<Entry> entries(String workflowId, Kind kind) {
        List<Entry> out = new ArrayList<>();
        for (String field : textStoreService.fieldNamesWithPrefix(TextStoreEntityType.WORKFLOW, workflowId, kind.prefix())) {
            Entry entry = entryOf(field);
            if (entry != null && entry.kind() == kind) {
                out.add(entry);
            }
        }
        out.sort(Comparator.comparing(Entry::recordedAt));
        return out;
    }

    /** 그 종류의 기록 본문, 기록 시각이 늦은 것부터. */
    public List<Body> newestFirst(String workflowId, Kind kind) {
        Map<String, String> stored = textStoreService.readByFieldPrefix(TextStoreEntityType.WORKFLOW, workflowId,
                kind.prefix());
        List<Body> out = new ArrayList<>();
        stored.forEach((field, sealed) -> {
            Entry entry = entryOf(field);
            if (entry != null && entry.kind() == kind) {
                out.add(open(entry, sealed));
            }
        });
        out.sort(Comparator.comparing((Body b) -> b.entry().recordedAt()).reversed());
        return out;
    }

    public Optional<Body> latest(String workflowId, Kind kind) {
        return newestFirst(workflowId, kind).stream().findFirst();
    }

    /** 한 칸의 본문. 그 turn 에 없는 칸이거나 기록 칸이 아니면 empty. */
    public Optional<Body> read(String workflowId, String field) {
        Entry entry = entryOf(field);
        if (entry == null) {
            return Optional.empty();
        }
        String sealed = textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, field);
        return sealed == null ? Optional.empty() : Optional.of(open(entry, sealed));
    }

    private Body open(Entry entry, String sealed) {
        if (sealed == null || sealed.isBlank()) {
            return new Body(entry, null, false);
        }
        String opened = storedValueCipher.open(sealed);
        return new Body(entry, opened, opened == null);
    }

    static Entry entryOf(String field) {
        Kind kind = field == null ? null : Kind.ofField(field);
        if (kind == null) {
            return null;
        }
        try {
            return new Entry(kind, field, LocalDateTime.parse(field.substring(kind.prefix().length()), TIME));
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
