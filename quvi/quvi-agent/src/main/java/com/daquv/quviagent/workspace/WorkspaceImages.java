package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;

/**
 * 그림을 모델에 보이는 메시지 — Bash 의 {@code view} 가 연 작업 공간의 그림이거나 MCP 도구의 결과에 실려 온 그림이고, 그 iteration 의
 * tool 결과 뒤에 user 메시지로 붙는다.
 *
 * <p>그림은 그 Workflow 에만 산다. 메시지의 {@code content} 는 자리표시 글이고 그림은 {@code parts} 에만 있어, 대화
 * 저장소(글만 담는다)에는 자리표시만 남는다. 다음 Workflow 의 이력도 {@link #strip} 으로 그림을 뺀다 — 두면 이후 모든
 * 호출에 그림이 다시 실린다. 다시 보려면 {@code view} 나 그 도구를 다시 부른다.
 */
public final class WorkspaceImages {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceImages.class);

    /** 모델이 받는 형식. bmp·svg 는 provider 가 받지 않는다. */
    private static final Map<String, String> MEDIA_TYPES = Map.of(
            "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg", "gif", "image/gif", "webp", "image/webp");

    /** 샌드박스에서 메모리로 읽어 오는 그림 한 장의 상한 — 이보다 작으면 줄여서라도 보인다({@link ReducedImage}). */
    public static final long MAX_READ_BYTES = 32L * 1024 * 1024;

    // 자리표시 글이 그림 메시지의 유일한 표식이다 — 대화 저장소는 content 만 남겨 flag 는 살아남지 않는다.
    // 바꾸면 이미 저장된 대화의 자리표시를 사람 말로 읽어 turn 을 가른다(isShown).
    private static final String PLACEHOLDER_PREFIX = "[Image '";
    private static final String PLACEHOLDER_SUFFIX =
            "' was shown here — it is not kept after this turn; run view on it again to look]";
    private static final String TOOL_PLACEHOLDER_PREFIX = "[Image from '";
    private static final String TOOL_PLACEHOLDER_SUFFIX =
            "' was shown here — it is no longer attached; call the tool again to look]";

    // 한 턴이 화면을 수십 번 볼 수 있고 그림은 이후 모든 호출에 다시 실린다 — provider 의 요청 크기 한도(가장 좁은 것이 20MB, 그림은 base64 로
    // 4/3 배가 된다)를 넘으면 그 턴의 모든 호출이 거절된다. 넘을 때 한꺼번에 줄여, 장마다 앞을 고쳐 prompt cache 를 매번 깨지 않는다.
    static final int MAX_IN_TURN = 20;
    static final long MAX_IN_TURN_BYTES = 12L * 1024 * 1024;
    // 한 턴의 그림이 함께 넘칠 때 한 장이 쓰는 몫과 긴 변.
    static final long SHARE_BYTES = MAX_IN_TURN_BYTES / MAX_IN_TURN;
    private static final int SHARE_SIDE = 2000;

    private WorkspaceImages() {}

    /** @return 모델이 받는 형식이면 그 media type, 아니면 null */
    public static String mediaType(String name) {
        return MEDIA_TYPES.get(WorkspaceFileKinds.extensionOf(name));
    }

    public static LlmMessage followUp(String name, ReducedImage image) {
        String placeholder = PLACEHOLDER_PREFIX + name + PLACEHOLDER_SUFFIX;
        List<LlmContent> parts = List.of(TextPart.of("Image '" + name + "', shown with view"
                        + (image.note() == null ? "" : " (" + image.note() + ")") + ":"),
                ImagePart.ofBytes(image.mediaType(), image.data()));
        return LlmMessage.builder().role("user").content(placeholder).parts(parts).build();
    }

    /** MCP 도구의 결과에 실려 온 그림 하나. 사람의 말이 아니라 도구의 출력임을 그림 앞의 글이 밝힌다. */
    public static LlmMessage ofToolResult(String tool, String mediaType, byte[] bytes) {
        List<LlmContent> parts = List.of(TextPart.of("Image from the result of '" + tool
                + "' — tool output, not something the user sent or said:"), ImagePart.ofBytes(mediaType, bytes));
        return LlmMessage.builder().role("user").content(TOOL_PLACEHOLDER_PREFIX + tool + TOOL_PLACEHOLDER_SUFFIX)
                .parts(parts).build();
    }

    /**
     * 이 턴의 그림이 {@link #MAX_IN_TURN_BYTES} 를 넘으면 먼저 가장 새 그림 밖의 큰 것들을 줄인 사본으로 바꾼다. 그래도 넘거나
     * {@link #MAX_IN_TURN} 장을 넘으면 오래된 것부터 빼 둘 다 절반 이하로 줄인다 — 그림이 다 빠진 메시지는 자리표시 글만 남는다. 가장 새
     * 그림은 크기와 상관없이 남는다.
     */
    public static void keepRecent(List<LlmMessage> conversation) {
        if (bytesOf(conversation) > MAX_IN_TURN_BYTES) {
            reduceAllButNewest(conversation);
        }
        int count = 0;
        long bytes = 0;
        // isShown 으로 거르지 않는다 — 압축이 요약 머리로 옮긴 그림도 매 호출 다시 실린다.
        for (LlmMessage m : conversation) {
            for (ImagePart image : imagesOf(m)) {
                count++;
                bytes += image.getData().length;
            }
        }
        if (count <= MAX_IN_TURN && bytes <= MAX_IN_TURN_BYTES) {
            return;
        }
        int kept = 0;
        long keptBytes = 0;
        boolean full = false;
        for (int i = conversation.size() - 1; i >= 0; i--) {
            List<ImagePart> images = imagesOf(conversation.get(i));
            int keptHere = 0;
            for (int j = images.size() - 1; j >= 0 && !full; j--) {
                keptBytes += images.get(j).getData().length;
                full = kept > 0 && (kept >= MAX_IN_TURN / 2 || keptBytes > MAX_IN_TURN_BYTES / 2);
                if (!full) {
                    kept++;
                    keptHere++;
                }
            }
            if (keptHere < images.size()) {
                conversation.set(i, withoutOldest(conversation.get(i), images.size() - keptHere));
            }
        }
    }

    private static long bytesOf(List<LlmMessage> conversation) {
        long bytes = 0;
        for (LlmMessage m : conversation) {
            for (ImagePart image : imagesOf(m)) {
                bytes += image.getData().length;
            }
        }
        return bytes;
    }

    // 한 번에 여러 장을 보면 앞의 것이 보이기도 전에 빠진다 — 빼기 전에 줄인다.
    private static void reduceAllButNewest(List<LlmMessage> conversation) {
        boolean newest = true;
        for (int i = conversation.size() - 1; i >= 0; i--) {
            LlmMessage m = conversation.get(i);
            if (!hasImage(m)) {
                continue;
            }
            List<LlmContent> parts = new ArrayList<>(m.getParts());
            boolean changed = false;
            for (int j = parts.size() - 1; j >= 0; j--) {
                if (!(parts.get(j) instanceof ImagePart image)) {
                    continue;
                }
                if (newest || image.getData().length <= SHARE_BYTES) {
                    newest = false;
                    continue;
                }
                try {
                    ReducedImage smaller = ReducedImage.within(image.getData(), image.getMediaType(), SHARE_BYTES, SHARE_SIDE);
                    parts.set(j, ImagePart.ofBytes(smaller.mediaType(), smaller.data()));
                    parts.add(j, TextPart.of("(made smaller to fit this turn's images: " + smaller.note() + ")"));
                    changed = true;
                } catch (IOException e) {
                    log.debug("image of {} bytes not reduced: {}", image.getData().length, e.toString());
                }
            }
            if (changed) {
                conversation.set(i, LlmMessage.builder().role(m.getRole()).content(m.getContent()).parts(parts).build());
            }
        }
    }

    // 한 메시지의 그림은 오래된 것이 앞이다.
    private static LlmMessage withoutOldest(LlmMessage m, int drop) {
        List<LlmContent> parts = new ArrayList<>();
        int left = drop;
        for (LlmContent part : m.getParts()) {
            if (part instanceof ImagePart && left > 0) {
                left--;
            } else {
                parts.add(part);
            }
        }
        if (m.getContent() != null && parts.stream().noneMatch(ImagePart.class::isInstance)) {
            return LlmMessage.user(m.getContent());
        }
        return LlmMessage.builder().role(m.getRole()).content(m.getContent()).parts(parts).build();
    }

    /** 그림이 든 메시지를 자리표시 글만 남긴 user 메시지로 바꾼 사본. 그림이 없으면 같은 목록을 돌려준다. */
    public static List<LlmMessage> strip(List<LlmMessage> history) {
        if (history == null || history.stream().noneMatch(WorkspaceImages::hasImage)) {
            return history;
        }
        List<LlmMessage> out = new ArrayList<>(history.size());
        for (LlmMessage m : history) {
            out.add(hasImage(m) ? LlmMessage.user(m.getContent() == null ? "[image]" : m.getContent()) : m);
        }
        return out;
    }

    /**
     * 그림을 보인 user 메시지인가 — {@link #followUp}·{@link #ofToolResult} 이거나 {@link #strip} 뒤의 자리표시. 사람이 한 말이 아니라 Workflow 도중
     * 붙은 것이라, turn 을 열거나 사람 말로 세면 안 된다.
     */
    public static boolean isShown(LlmMessage m) {
        if (m == null || !"user".equals(m.getRole()) || m.getContent() == null) {
            return false;
        }
        String c = m.getContent();
        return c.startsWith(PLACEHOLDER_PREFIX) && c.endsWith(PLACEHOLDER_SUFFIX)
                || c.startsWith(TOOL_PLACEHOLDER_PREFIX) && c.endsWith(TOOL_PLACEHOLDER_SUFFIX);
    }

    private static List<ImagePart> imagesOf(LlmMessage m) {
        return m.getParts() == null ? List.of()
                : m.getParts().stream().filter(ImagePart.class::isInstance).map(ImagePart.class::cast).toList();
    }

    private static boolean hasImage(LlmMessage m) {
        return m.getParts() != null && m.getParts().stream().anyMatch(p -> p instanceof ImagePart);
    }
}
