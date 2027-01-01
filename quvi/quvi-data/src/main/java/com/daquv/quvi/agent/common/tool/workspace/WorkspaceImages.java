package com.daquv.quvi.agent.common.tool.workspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ImagePart;
import com.daquv.quvi.dto.tool.MessageContent;
import com.daquv.quvi.dto.tool.TextPart;
import com.daquv.quvi.service.workspace.WorkspaceFileKinds;

/**
 * 작업 공간의 그림을 모델에 보이는 메시지 — Bash 의 {@code view} 가 열면 그 iteration 의 tool 결과 뒤에 user 메시지로 붙는다.
 *
 * <p>그림은 그 turn 에만 산다. 메시지의 {@code content} 는 자리표시 글이고 그림은 {@code parts} 에만 있어, 대화
 * 저장소(글만 담는다)에는 자리표시만 남는다. 다음 turn 의 seed 도 {@link #strip} 으로 그림을 뺀다 — 두면 이후 모든
 * 호출에 그림이 다시 실린다. 다시 보려면 {@code view} 를 다시 부른다.
 */
public final class WorkspaceImages {

    /** 모델이 받는 형식. bmp·svg 는 provider 가 받지 않는다. */
    private static final Map<String, String> MEDIA_TYPES = Map.of(
            "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg", "gif", "image/gif", "webp", "image/webp");

    /** 그림 한 장의 상한 — 받는 provider 중 가장 좁은 한도(Anthropic 5MB)에 맞춘다. 넘으면 요청 전체가 거절된다. */
    public static final long MAX_BYTES = 5L * 1024 * 1024;

    // 자리표시 글이 그림 메시지의 유일한 표식이다 — 대화 저장소와 seed 는 content 만 남겨 flag 는 살아남지 않는다.
    // 바꾸면 이미 저장된 대화의 자리표시를 사람 말로 읽어 turn 을 가른다(isShown).
    private static final String PLACEHOLDER_PREFIX = "[Image '";
    private static final String PLACEHOLDER_SUFFIX =
            "' was shown here — it is not kept after this turn; run view on it again to look]";
    // ReadFile 이 열던 때의 자리표시 — 그때 저장된 대화가 남아 있어 계속 알아본다.
    private static final String LEGACY_PLACEHOLDER_SUFFIX =
            "' was shown here — it is not kept after this turn; ReadFile it again to look]";

    private WorkspaceImages() {}

    /** @return 모델이 받는 형식이면 그 media type, 아니면 null */
    public static String mediaType(String name) {
        return MEDIA_TYPES.get(WorkspaceFileKinds.extensionOf(name));
    }

    public static ConversationMessage followUp(String name, String mediaType, byte[] bytes) {
        return followUp(name, mediaType, bytes, "view");
    }

    /** @param shownWith 그림을 연 도구 — 모델이 어느 호출의 그림인지 읽는 머리말이다 */
    public static ConversationMessage followUp(String name, String mediaType, byte[] bytes, String shownWith) {
        String placeholder = PLACEHOLDER_PREFIX + name + PLACEHOLDER_SUFFIX;
        List<MessageContent> parts = List.of(TextPart.of("Image '" + name + "', shown with " + shownWith + ":"),
                ImagePart.ofBytes(mediaType, bytes));
        return ConversationMessage.builder().role("user").content(placeholder).parts(parts).build();
    }

    /** 그림이 든 메시지를 자리표시 글만 남긴 user 메시지로 바꾼 사본. 그림이 없으면 같은 목록을 돌려준다. */
    public static List<ConversationMessage> strip(List<ConversationMessage> history) {
        if (history == null || history.stream().noneMatch(WorkspaceImages::hasImage)) {
            return history;
        }
        List<ConversationMessage> out = new ArrayList<>(history.size());
        for (ConversationMessage m : history) {
            out.add(hasImage(m) ? ConversationMessage.user(m.getContent() == null ? "[image]" : m.getContent()) : m);
        }
        return out;
    }

    /**
     * 그림을 보인 user 메시지인가 — {@link #followUp} 이거나 {@link #strip} 뒤의 자리표시. 사람이 한 말이 아니라 turn 도중
     * 붙은 것이라, turn 을 열거나 사람 말로 세면 안 된다.
     */
    public static boolean isShown(ConversationMessage m) {
        if (m == null || !"user".equals(m.getRole()) || m.getContent() == null) {
            return false;
        }
        String c = m.getContent();
        return c.startsWith(PLACEHOLDER_PREFIX) && (c.endsWith(PLACEHOLDER_SUFFIX) || c.endsWith(LEGACY_PLACEHOLDER_SUFFIX));
    }

    private static boolean hasImage(ConversationMessage m) {
        return m.getParts() != null && m.getParts().stream().anyMatch(p -> p instanceof ImagePart);
    }
}
