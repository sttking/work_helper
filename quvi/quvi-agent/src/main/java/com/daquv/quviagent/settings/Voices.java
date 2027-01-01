package com.daquv.quviagent.settings;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 사람이 고를 수 있는 목소리 — 음성 모델이 가진 이름과, 그것이 어떻게 들리는지. 화면의 목록은 {@code voice/voices.ts} 다. */
final class Voices {

    // 이름, 듣기에 여자인지 남자인지, 그 모델의 문서가 적은 한 마디.
    private static final String ALL = """
            Achernar woman soft
            Achird man friendly
            Algenib man gravelly
            Algieba man smooth
            Alnilam man firm
            Aoede woman breezy
            Autonoe woman bright
            Callirrhoe woman easy-going
            Charon man informative
            Despina woman smooth
            Enceladus man breathy
            Erinome woman clear
            Fenrir man excitable
            Gacrux woman mature
            Iapetus man clear
            Kore woman firm
            Laomedeia woman upbeat
            Leda woman youthful
            Orus man firm
            Puck man upbeat
            Pulcherrima woman forward
            Rasalgethi man informative
            Sadachbia man lively
            Sadaltager man knowledgeable
            Schedar man even
            Sulafat woman warm
            Umbriel man easy-going
            Vindemiatrix woman gentle
            Zephyr woman bright
            Zubenelgenubi man casual
            """;

    /** 이름 → "woman, firm". */
    static final Map<String, String> BY_NAME = Collections.unmodifiableMap(ALL.lines().map(line -> line.split(" "))
            .collect(Collectors.toMap(v -> v[0], v -> v[1] + ", " + v[2], (a, b) -> a, TreeMap::new)));

    private Voices() {
    }
}
