package com.daquv.quviagent.relay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.workspace.ReducedImage;

import lombok.extern.slf4j.Slf4j;

/**
 * 도구 결과 하나의 그림 중 모델이 받을 수 있는 것과, 뺀 것을 알리는 글.
 *
 * <p>함정: 형식은 서버가 적은 이름이 아니라 바이트로 정한다 — 이름과 다른 바이트를 실으면 provider 가 그 그림이 아니라 요청 전체를
 * 거절하고, 그림이 대화에 남아 있는 동안 턴의 모든 호출이 같은 까닭으로 실패한다.
 *
 * @param note 빼거나 줄인 그림이 있으면 모델에게 알릴 글, 없으면 빈 글
 */
@Slf4j
public record ResultImages(List<McpCallResult.Image> shown, String note) {

    static final int MAX_PER_RESULT = 3;

    /** 그림을 보일 수 없는 대화의 모델에게 — 그림이 왔다는 사실은 결과 글의 표시로 이미 안다. */
    public static final String NOT_SHOWN = "[Images in this result were not shown: this conversation shows the model no "
            + "images. Work from the text, or ask the user.]";

    static ResultImages of(List<McpCallResult.Image> images) {
        List<McpCallResult.Image> shown = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (McpCallResult.Image image : images) {
            String type = typeOf(image.data());
            if (type == null || shown.size() >= MAX_PER_RESULT) {
                continue;
            }
            try {
                ReducedImage fitting = ReducedImage.of(image.data(), type);
                shown.add(new McpCallResult.Image(fitting.mediaType(), fitting.data()));
                if (fitting.note() != null) {
                    notes.add("[Image " + shown.size() + " of this result is shown as " + fitting.note() + ".]");
                }
            } catch (IOException e) {
                log.warn("a result image of {} bytes could not be reduced: {}", image.data().length, e.toString());
            }
        }
        int left = images.size() - shown.size();
        if (left > 0) {
            notes.add("[" + left + " image(s) of this result were not shown: at most " + MAX_PER_RESULT
                    + " a result, png, jpg, gif or webp, and one too large that could not be made smaller is left out.]");
        }
        return new ResultImages(List.copyOf(shown), String.join("\n", notes));
    }

    private static String typeOf(byte[] data) {
        if (starts(data, 0, "\u0089PNG\r\n")) {
            return "image/png";
        }
        if (starts(data, 0, "\u00ff\u00d8\u00ff")) {
            return "image/jpeg";
        }
        if (starts(data, 0, "GIF8")) {
            return "image/gif";
        }
        return starts(data, 0, "RIFF") && starts(data, 8, "WEBP") ? "image/webp" : null;
    }

    private static boolean starts(byte[] data, int at, String magic) {
        byte[] expected = magic.getBytes(StandardCharsets.ISO_8859_1);
        if (data.length < at + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (data[at + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
