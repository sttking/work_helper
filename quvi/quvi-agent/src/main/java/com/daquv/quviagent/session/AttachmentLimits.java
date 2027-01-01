package com.daquv.quviagent.session;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.contract.ServerCapabilities;
import com.daquv.quviagent.settings.AttachmentSettings;
import com.daquv.quviagent.workspace.ReducedImage;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;

/**
 * 사람이 대화에 첨부하는 파일의 상한 — 개수·크기와 배포가 막은 확장자(CW-I21). 막지 않은 것은 모르는 형식도 받는다. 값은
 * {@link AttachmentSettings} 의 것이고 0 이면 그 상한은 없다. 그림도 여느 파일이다 — 모델에 보일 때만 provider 의 한도에 맞춰
 * 줄인다({@link ReducedImage}).
 */
@Component
final class AttachmentLimits {

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "webp", "gif");

    private final Supplier<AttachmentSettings.Current> settings;

    @Autowired
    AttachmentLimits(AttachmentSettings settings) {
        this(settings::current);
    }

    AttachmentLimits(Supplier<AttachmentSettings.Current> settings) {
        this.settings = settings;
    }

    /** 첨부를 거절하는 사유 — 문장이 그대로 사람에게 간다. */
    static final class Refused extends IllegalArgumentException {
        Refused(String message) {
            super(message);
        }
    }

    static boolean isImage(String name) {
        return IMAGE_EXTENSIONS.contains(extension(name));
    }

    /**
     * 화면이 올리기 전에 같은 상한으로 거르게 알린다 — 없는 상한은 싣지 않는다.
     *
     * @param room 지금 디스크에 더 둘 수 있는 가장 큰 파일
     */
    ServerCapabilities.AttachmentLimits wire(long room) {
        AttachmentSettings.Current now = settings.get();
        return new ServerCapabilities.AttachmentLimits(limit(now.maxFiles()), limit(now.maxFileBytes()),
                limit(now.maxTotalBytes()), limit(now.maxMediaBytes()), limit(now.maxRoomFiles()),
                room == Long.MAX_VALUE ? null : room,
                now.blockedExtensions().isEmpty() ? null : now.blockedExtensions());
    }

    /** {@code name} 하나의 크기 상한. 0 이면 없다. */
    long perFile(String name) {
        return perFile(settings.get(), name);
    }

    private static long perFile(AttachmentSettings.Current now, String name) {
        return WorkspaceFileKinds.isMedia(name) ? now.maxMediaBytes() : now.maxFileBytes();
    }

    /** 사람의 방의 말 하나에 붙는 파일 수. 0 이면 끝이 없다. */
    long roomFiles() {
        return settings.get().maxRoomFiles();
    }

    /** 사람의 방에 올리는 파일 하나 — 크기만 본다. 받는 것은 모델이 아니라 사람이다. */
    void checkRoomFile(String name, long size) {
        checkSize(settings.get(), name, size);
    }

    /**
     * 파일 하나를 이 대화에 더해도 되는지 — 모두 이미 첨부된 것 위에 센다.
     *
     * @param attached 이 대화에 이미 올라온 첨부(작업 공간 맨 위의 파일 중 뽑아 낸 글을 뺀 것)
     * @param images   이 사람에게 그림 첨부가 열렸는가 — 모델이 그림을 받는지와는 다르다
     * @throws Refused 거절 사유(파일 이름이 든다)
     */
    void check(List<Workspace.Entry> attached, String name, long size, boolean images) {
        AttachmentSettings.Current now = settings.get();
        if (isImage(name) && !images || now.blockedExtensions().contains(extension(name))) {
            throw new Refused("Unsupported format: " + name);
        }
        if (over(attached.size() + 1, now.maxFiles())) {
            throw new Refused("Attachments are limited to " + now.maxFiles() + " per conversation. Remove some, or attach in "
                    + "a new conversation. If you need material you keep using, ask your administrator.");
        }
        checkSize(now, name, size);
        if (!isDocument(name)) {
            return;
        }
        long total = size;
        for (Workspace.Entry e : attached) {
            if (isDocument(e.name())) {
                total += e.sizeBytes();
            }
        }
        if (over(total, now.maxTotalBytes())) {
            throw new Refused("The attachments are over the total size limit (" + now.maxTotalBytes() + " bytes): " + name
                    + ". Remove some attachments, or attach in a new conversation. If you need material you keep "
                    + "using, ask your administrator.");
        }
    }

    private static void checkSize(AttachmentSettings.Current now, String name, long size) {
        long max = perFile(now, name);
        if (over(size, max)) {
            throw new Refused("The file is over the size limit for one file (" + max + " bytes): " + name
                    + ". If you need a larger file, ask your administrator.");
        }
    }

    // 합계는 글·문서만 센다 — 그림과 동영상·소리는 저마다 한 파일의 상한만 있다.
    private static boolean isDocument(String name) {
        return !isImage(name) && !WorkspaceFileKinds.isMedia(name);
    }

    private static boolean over(long value, long max) {
        return max > 0 && value > max;
    }

    private static Long limit(long max) {
        return max > 0 ? max : null;
    }

    private static String extension(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
