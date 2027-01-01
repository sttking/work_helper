package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.workspace.AttachmentCaps;

import lombok.extern.slf4j.Slf4j;

/**
 * 첨부의 상한(CW-I21) — 대화에서 저장한 값이 있으면 그것, 없으면 배포가 띄울 때 준 값({@code quvi.agent.attachments})이다. 상한의
 * 기본은 없음(0)이고, 서버를 지키는 둘(디스크에 남겨 둘 공간, zip 하나에서 푸는 파일 수)만 기본값이 있다.
 */
@Slf4j
@Service
public class AttachmentSettings implements AttachmentCaps {

    static final String PREFIX = "attachments.";
    private static final String BLOCKED = PREFIX + "blockedExtensions";
    // 막은 확장자가 없다는 값 — Oracle 은 빈 글을 NULL 로 보아 NOT NULL 인 칸에 받지 않는다. 읽으면 점이 걷혀 빈 목록이 된다.
    private static final String NONE_BLOCKED = ".";
    // quring_deployment_setting.setting_value 의 길이.
    private static final int VALUE_MAX = 255;

    /** 숫자인 상한 — 저장하는 이름은 {@code attachments.} 뒤에 붙는다. */
    public enum Limit {
        MAX_FILES("maxFiles"),
        MAX_FILE_BYTES("maxFileBytes"),
        MAX_TOTAL_BYTES("maxTotalBytes"),
        MAX_MEDIA_BYTES("maxMediaBytes"),
        MIN_FREE_BYTES("minFreeBytes"),
        MAX_ROOM_FILES("maxRoomFiles"),
        MAX_ZIP_ENTRIES("maxZipEntries"),
        MAX_ZIP_BYTES("maxZipBytes"),
        MAX_PREVIEW_BYTES("maxPreviewBytes");

        private final String key;

        Limit(String name) {
            this.key = PREFIX + name;
        }
    }

    /**
     * 0 은 그 상한이 없다는 뜻이다.
     *
     * @param maxFiles          대화 하나의 첨부 수
     * @param maxFileBytes      글·문서·그림 파일 하나
     * @param maxTotalBytes     글·문서 파일을 모두 더한 것
     * @param maxMediaBytes     동영상·소리 파일 하나
     * @param minFreeBytes      첨부를 받고도 디스크에 남아 있어야 하는 공간
     * @param maxRoomFiles      사람의 방의 말 하나에 붙는 파일 수
     * @param maxZipEntries     zip 하나에서 푸는 파일 수
     * @param maxZipBytes       zip 하나에서 푼 파일을 모두 더한 것
     * @param maxPreviewBytes   내려받지 않고 보여 주는 파일 하나
     * @param blockedExtensions 받지 않는 확장자 — 소문자, 점 없이, 가나다순
     */
    public record Current(long maxFiles, long maxFileBytes, long maxTotalBytes, long maxMediaBytes, long minFreeBytes,
                          long maxRoomFiles, long maxZipEntries, long maxZipBytes, long maxPreviewBytes,
                          List<String> blockedExtensions) {
    }

    private final DeploymentSettingRepository settings;
    private final Current defaults;

    public AttachmentSettings(DeploymentSettingRepository settings,
                              @Value("${quvi.agent.attachments.max-files:0}") long maxFiles,
                              @Value("${quvi.agent.attachments.max-file-bytes:0}") long maxFileBytes,
                              @Value("${quvi.agent.attachments.max-total-bytes:0}") long maxTotalBytes,
                              @Value("${quvi.agent.attachments.max-media-bytes:0}") long maxMediaBytes,
                              @Value("${quvi.agent.attachments.min-free-bytes:2147483648}") long minFreeBytes,
                              @Value("${quvi.agent.attachments.max-room-files:0}") long maxRoomFiles,
                              @Value("${quvi.agent.attachments.max-zip-entries:10000}") long maxZipEntries,
                              @Value("${quvi.agent.attachments.max-zip-bytes:0}") long maxZipBytes,
                              @Value("${quvi.agent.preview.max-file-bytes:0}") long maxPreviewBytes,
                              @Value("${quvi.agent.attachments.blocked-extensions:}") List<String> blockedExtensions) {
        this.settings = settings;
        this.defaults = new Current(Math.max(0, maxFiles), Math.max(0, maxFileBytes), Math.max(0, maxTotalBytes),
                Math.max(0, maxMediaBytes), Math.max(0, minFreeBytes), Math.max(0, maxRoomFiles),
                Math.max(0, maxZipEntries), Math.max(0, maxZipBytes), Math.max(0, maxPreviewBytes),
                extensions(blockedExtensions));
    }

    @Transactional(readOnly = true)
    public Current current() {
        Map<String, String> stored = settings.findBySettingKeyIn(keys()).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        String blocked = stored.get(BLOCKED);
        return new Current(value(stored, Limit.MAX_FILES, defaults.maxFiles()),
                value(stored, Limit.MAX_FILE_BYTES, defaults.maxFileBytes()),
                value(stored, Limit.MAX_TOTAL_BYTES, defaults.maxTotalBytes()),
                value(stored, Limit.MAX_MEDIA_BYTES, defaults.maxMediaBytes()),
                value(stored, Limit.MIN_FREE_BYTES, defaults.minFreeBytes()),
                value(stored, Limit.MAX_ROOM_FILES, defaults.maxRoomFiles()),
                value(stored, Limit.MAX_ZIP_ENTRIES, defaults.maxZipEntries()),
                value(stored, Limit.MAX_ZIP_BYTES, defaults.maxZipBytes()),
                value(stored, Limit.MAX_PREVIEW_BYTES, defaults.maxPreviewBytes()),
                blocked == null ? defaults.blockedExtensions() : extensions(List.of(blocked.split(","))));
    }

    @Override
    @Transactional(readOnly = true)
    public long maxFileBytes() {
        return current().maxFileBytes();
    }

    @Override
    @Transactional(readOnly = true)
    public long maxMediaBytes() {
        return current().maxMediaBytes();
    }

    @Override
    @Transactional(readOnly = true)
    public long minFreeBytes() {
        return current().minFreeBytes();
    }

    @Override
    @Transactional(readOnly = true)
    public long maxZipEntries() {
        return current().maxZipEntries();
    }

    @Override
    @Transactional(readOnly = true)
    public long maxZipBytes() {
        return current().maxZipBytes();
    }

    @Override
    @Transactional(readOnly = true)
    public long maxPreviewBytes() {
        return current().maxPreviewBytes();
    }

    /**
     * @param limits  바꿀 것만
     * @param blocked 받지 않을 확장자, null 이면 그대로 둔다
     * @throws SettingRejectedException 음수이거나 확장자 목록이 너무 길다 — 아무것도 바뀌지 않는다
     */
    @Transactional
    public Current change(String actor, Map<Limit, Long> limits, List<String> blocked) {
        Map<String, String> next = new LinkedHashMap<>();
        limits.forEach((limit, value) -> {
            if (value < 0) {
                throw new SettingRejectedException("a limit is 0 (none) or more");
            }
            next.put(limit.key, value.toString());
        });
        if (blocked != null) {
            String joined = String.join(",", extensions(blocked));
            if (joined.length() > VALUE_MAX) {
                throw new SettingRejectedException("the refused extensions hold at most " + VALUE_MAX + " characters together");
            }
            next.put(BLOCKED, joined.isEmpty() ? NONE_BLOCKED : joined);
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        next.forEach((key, value) -> {
            DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
            if (row == null) {
                row = DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at)
                        .build();
            } else {
                row.change(value, actor, at);
            }
            settings.save(row);
        });
        return current();
    }

    // 운영자는 "exe" 로도 ".EXE" 로도 적는다.
    private static List<String> extensions(List<String> written) {
        return List.copyOf(written.stream().map(e -> e.strip().toLowerCase(Locale.ROOT))
                .map(e -> e.startsWith(".") ? e.substring(1) : e).filter(e -> !e.isEmpty())
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    private static List<String> keys() {
        List<String> keys = new ArrayList<>();
        for (Limit limit : Limit.values()) {
            keys.add(limit.key);
        }
        keys.add(BLOCKED);
        return keys;
    }

    private static long value(Map<String, String> stored, Limit limit, long otherwise) {
        String value = stored.get(limit.key);
        if (value == null) {
            return otherwise;
        }
        try {
            return Math.max(0, Long.parseLong(value.strip()));
        } catch (NumberFormatException e) {
            log.warn("[attachments] 저장된 {} 를 읽지 못해 배포의 값을 쓴다", limit.key);
            return otherwise;
        }
    }
}
