package com.daquv.quviagent.settings;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 파일 말고 대화가 쓸 수 있는 사람의 PC 의 것(PCU-I1). 허용의 id 가 {@code <id>-…} 로 종류를 말하고, 배포의 스위치는 {@code pcUse.<id>} 다 — 고른 적이
 * 없으면 켜짐이다(PCU-C1). 앱의 {@code core/pcUse.ts} 가 같은 이름을 쓴다.
 */
@Getter
@RequiredArgsConstructor
public enum PcThing {
    CAMERA("camera", "a camera", "take a picture and turn it", true),
    MICROPHONE("microphone", "a microphone", "listen", false),
    SPEAKER("speaker", "a speaker", "play sound", false),
    SCREEN("screen", "the screen", "look at it", true),
    MOUSE("mouse", "the mouse", "move, click, drag and scroll", true),
    KEYBOARD("keyboard", "the keyboard", "type and press keys", true),
    SHELL("shell", "the command line", "run commands and fetch files", true);

    private final String id;
    /** 허용 목록에서 부르는 이름과 하는 일. */
    private final String called;
    private final String does;
    /** 쓰는 도구가 있는가 — 있을 때만 설정에 스위치가 선다. */
    private final boolean built;

    public String key() {
        return "pcUse." + id;
    }

    public static List<PcThing> offered() {
        return Arrays.stream(values()).filter(PcThing::isBuilt).toList();
    }

    /** 이 허용의 종류 — PC 파일의 자리이면 비어 있다. */
    public static Optional<PcThing> ofGrant(String grantId) {
        return Arrays.stream(values()).filter(t -> grantId.startsWith(t.id + "-")).findFirst();
    }
}
