package com.daquv.quviagent.llm.vllm;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.common.ModelRoots;
import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * vllm 뒤 모델 계열마다 추론 수준을 받는 요청 필드가 다르다 — 모델 이름으로 계열을 고르고, 모르는 이름은 DEFAULT.
 * 같은 설정이 계열마다 정반대로 읽힌다: Solar Open 은 low 가 끔이고, GLM-5.3 은 none 을 max 로 읽는다.
 * trap: 템플릿이 읽지 않는 키는 vLLM 이 조용히 버리지만 reasoning parser 는 그 키를 읽는다 — 템플릿과 parser 가 다르게
 * 읽으면 추론문이 content 로 새거나 답이 통째로 reasoning 으로 간다. 그래서 계열마다 템플릿이 읽는 키만, parser 와 같은 값으로 싣는다.
 * trap: 템플릿이 모르는 reasoning_effort 값은 400 이다(gpt-oss 의 none, Qwen3.8 의 high 등) — 계열이 받는 값으로만 바꿔 싣는다.
 */
enum VllmReasoningFamily {
    /** 이름에 thinking 이 붙은 늘 추론 체크포인트(Qwen3-…-Thinking-2507, Kimi-K2-Thinking, Kanana-2-…-thinking 등) — 끄는 키가 없고 enable_thinking=false 는 parser 를 어긋나게 해 추론문이 샌다. */
    ALWAYS_THINKING("(^|[-_/])thinking([-_.]|$)", true, (level, effort) -> Fields.NONE),
    /** reasoning_effort 만 읽고 끌 수 없다(low·medium·high 외 400). */
    GPT_OSS("gpt-oss", true, (level, effort) -> switch (level) {
        case OFF, LOW -> Fields.effort("low");
        case MEDIUM -> Fields.effort("medium");
        case HIGH -> Fields.effort("high");
        default -> Fields.NONE;
    }),
    /** 늘 추론한다. low·high 외(none·medium·생략 포함)는 max 로 읽는다. */
    GLM_5_3("glm-?5\\.3", true, (level, effort) -> switch (level) {
        case OFF, LOW -> Fields.effort("low");
        case MEDIUM, HIGH -> Fields.effort("high");
        default -> Fields.NONE;
    }),
    /** enable_thinking 으로 끄고, 켜면 effort high 외에는 max 로 읽는다. */
    GLM_5_2("glm-?5\\.2", false, (level, effort) -> switch (level) {
        case OFF -> Fields.thinking(false);
        case LOW, MEDIUM, HIGH -> Fields.thinking(true).withEffort("high");
        case ON -> Fields.thinking(true);
        default -> Fields.NONE;
    }),
    /** enable_thinking 으로 끄고, effort 는 low·medium·xhigh 만 받는다(high·minimal 은 400). */
    QWEN_3_8("qwen-?3\\.8", false, (level, effort) -> switch (level) {
        case OFF -> Fields.thinking(false);
        case LOW -> Fields.thinking(true).withEffort("low");
        case MEDIUM -> Fields.thinking(true).withEffort("medium");
        case HIGH -> Fields.thinking(true).withEffort("xhigh");
        case ON -> Fields.thinking(true);
        default -> Fields.NONE;
    }),
    /**
     * 모델 저장소의 encoder 가 reasoning_effort off·low·high·xhigh 만 받고(그 외 예외), 생략하면 high 로 추론한다. off 는 vLLM 이
     * top-level 로 받지 않아 템플릿 변수로 싣고, 나머지도 같은 자리에 둔다 — qwen4 parser 는 끔을 템플릿 변수에서만 읽는다.
     * trap: enable_thinking 을 effort 와 함께 실으면 어긋난 조합(false+low 등)을 encoder 가 거절한다.
     */
    QWEN_4("qwen-?4(?!\\d)", false, true, Map.of("temperature", 0.7, "top_p", 0.8, "top_k", 20, "presence_penalty", 1.5),
            (level, effort) -> switch (level) {
                case OFF -> Fields.kwargs(Map.of("reasoning_effort", "off"));
                case LOW -> Fields.kwargs(Map.of("reasoning_effort", "low"));
                case MEDIUM, ON -> Fields.kwargs(Map.of("reasoning_effort", "high"));
                case HIGH -> Fields.kwargs(Map.of("reasoning_effort", "xhigh"));
                default -> Fields.NONE;
            }),
    /** effort 로만 조절한다. V4.1 은 minimal·medium 이 400 이라 none·low·high·xhigh 만 쓴다. */
    DEEPSEEK_V4("deepseek-v4", false, true, (level, effort) -> switch (level) {
        case OFF -> Fields.effort("none");
        case LOW -> Fields.effort("low");
        case MEDIUM -> Fields.effort("high");
        case HIGH -> Fields.effort("xhigh");
        default -> Fields.NONE;
    }),
    /** effort low·high·max 만 받고(medium 400), none 은 vLLM 이 thinking 끔으로 옮긴다. */
    KIMI_K3("kimi-k3", false, true, (level, effort) -> switch (level) {
        case OFF -> Fields.effort("none");
        case LOW -> Fields.effort("low");
        case MEDIUM -> Fields.effort("high");
        case HIGH -> Fields.effort("max");
        default -> Fields.NONE;
    }),
    /** effort none·high 만 받는다(그 외 템플릿 예외). */
    MISTRAL_NONE_HIGH("mistral-small-4|mistral-medium-3\\.5", false, (level, effort) -> switch (level) {
        case OFF -> Fields.effort("none");
        case LOW, MEDIUM, HIGH, ON -> Fields.effort("high");
        default -> Fields.NONE;
    }),
    /** 템플릿 변수 reasoning_effort 로만 켜고 끈다 — low·minimal 이 끔, 생략·none 이 켬(high). */
    SOLAR_OPEN("solar-?open", false, true, (level, effort) -> switch (level) {
        case OFF -> Fields.effort("low");
        case LOW, MEDIUM, HIGH, ON -> Fields.effort("high");
        default -> Fields.NONE;
    }),
    /** Upstage API 의 Solar Pro 4 — reasoning_effort 가 없으면 추론하지 않는다. */
    SOLAR_PRO_4("solar-?pro-?4|solar-?4-?pro", false, (level, effort) -> switch (level) {
        case LOW -> Fields.effort("low");
        case MEDIUM -> Fields.effort("medium");
        case HIGH -> Fields.effort("high");
        case ON -> Fields.effort("medium");
        default -> Fields.NONE;
    }),
    /** thinking_mode enabled·disabled·adaptive — enable_thinking 과 effort 는 읽지 않는다. */
    MINIMAX_M3("minimax-?m3", false, (level, effort) -> switch (level) {
        case OFF -> Fields.kwargs(Map.of("thinking_mode", "disabled"));
        case LOW, MEDIUM, HIGH, ON -> Fields.kwargs(Map.of("thinking_mode", "enabled"));
        default -> Fields.NONE;
    }),
    /** 소형 Kanana-2 는 thinking_mode no_think·auto, 그 외 문자열은 추론 켬. */
    KANANA_2("kanana-?2", false, (level, effort) -> switch (level) {
        case OFF -> Fields.kwargs(Map.of("thinking_mode", "no_think"));
        case LOW, MEDIUM, HIGH, ON -> Fields.kwargs(Map.of("thinking_mode", "think"));
        default -> Fields.NONE;
    }),
    /** HyperCLOVA X SEED Think — skip_reasoning 으로 끄고 force_reasoning 으로 켠다(32B 는 force 를 읽지 않아 모델 기본 켬). */
    HYPERCLOVA_X("hyperclova|hcx", false, (level, effort) -> switch (level) {
        case OFF -> Fields.kwargs(Map.of("skip_reasoning", true));
        case LOW, MEDIUM, HIGH, ON -> Fields.kwargs(Map.of("skip_reasoning", false, "force_reasoning", true));
        default -> Fields.NONE;
    }),
    /** Nemotron Nano v2 — 시스템 프롬프트의 /no_think 로만 끈다(enable_thinking 은 읽지 않음). */
    NEMOTRON_NANO_V2("nemotron-nano-[0-9.]+b-v2", false, true, (level, effort) -> level == Level.OFF
            ? Fields.systemFlag("/no_think") : Fields.NONE),
    /** Hunyuan-A13B — 질문 앞의 /no_think 로만 끈다. 앞선 턴 질문에도 같이 붙여야 다음 요청의 앞머리가 바뀌지 않는다. */
    HUNYUAN_A13B("hunyuan-a13b", false, true, (level, effort) -> level == Level.OFF
            ? Fields.userFlag("/no_think") : Fields.NONE),
    /** Hunyuan Hy3 — 기본 끔(no_think), effort 는 low·high 만 받는다(none·medium 400). */
    HUNYUAN_HY3("(^|/)hy3([-_.]|$)", false, (level, effort) -> switch (level) {
        case LOW -> Fields.effort("low");
        case MEDIUM, HIGH, ON -> Fields.effort("high");
        default -> Fields.NONE;
    }),
    /** Hunyuan Hy4 — 기본 켬(high), effort 는 high·no_think 만 받고 no_think 는 top-level 로 보낼 수 없어 템플릿 변수로 싣는다. */
    HUNYUAN_HY4("(^|/)hy4([-_.]|$)", false, true, (level, effort) -> switch (level) {
        case OFF -> Fields.kwargs(Map.of("reasoning_effort", "no_think"));
        case LOW, MEDIUM, HIGH -> Fields.effort("high");
        default -> Fields.NONE;
    }),
    /** Command A Reasoning·Plus — 템플릿 변수 reasoning 으로 켜고 끈다. */
    COMMAND_A("command-a", false, (level, effort) -> switch (level) {
        case OFF -> Fields.kwargs(Map.of("reasoning", false));
        case LOW, MEDIUM, HIGH, ON -> Fields.kwargs(Map.of("reasoning", true));
        default -> Fields.NONE;
    }),
    /**
     * enable_thinking 을 읽는 계열(Qwen3·3.5·EXAONE 4·K-EXAONE·A.X K·Gemma 4·GLM-4.x·5·5.1·Granite 4.2·Nemotron 3 등)과,
     * 같은 뜻을 thinking 으로 읽는 계열(DeepSeek-V3.1·3.2, Kimi K2.5·2.6, Granite 3.2, Holo2) — 둘을 같은 값으로 함께 싣는다.
     */
    DEFAULT(null, false, (level, effort) -> defaultFields(level, effort, true)),
    /** vertex 게이트웨이가 계열별 키를 받는지 확인되지 않았다 — vertex 는 enable_thinking 만 싣던 기존 행을 유지한다. */
    VERTEX(null, false, (level, effort) -> defaultFields(level, effort, false));

    private final Pattern modelName;
    /** 수준과 무관하게 늘 추론한다 — 끔을 골라도 temperature 를 모델 권장값에 맡긴다. */
    private final boolean alwaysReasons;
    /** 아무것도 싣지 않으면(UNSET) 추론한다 — 모델 기본이 켬인 계열. trap: 켬(수준 없음)에도 아무것도 싣지 않는 계열은 모델 기본이 켬이어야 켜지므로 이 값도 true 여야 한다. */
    private final boolean reasonsUnset;
    /** 끔에서 쓸 모델 권장 sampling — 추론할 때와 값이 달라 서버의 generation_config 에 맡길 수 없다. 비면 제품 값 그대로. */
    private final Map<String, Object> samplingWhenOff;
    private final Rule rule;

    VllmReasoningFamily(String modelName, boolean alwaysReasons, Rule rule) {
        this(modelName, alwaysReasons, false, Map.of(), rule);
    }

    VllmReasoningFamily(String modelName, boolean alwaysReasons, boolean reasonsUnset, Rule rule) {
        this(modelName, alwaysReasons, reasonsUnset, Map.of(), rule);
    }

    VllmReasoningFamily(String modelName, boolean alwaysReasons, boolean reasonsUnset,
                        Map<String, Object> samplingWhenOff, Rule rule) {
        this.modelName = modelName != null ? Pattern.compile(modelName) : null;
        this.alwaysReasons = alwaysReasons;
        this.reasonsUnset = reasonsUnset;
        this.samplingWhenOff = samplingWhenOff;
        this.rule = rule;
    }

    static VllmReasoningFamily of(LlmConfig llmConfig) {
        if (!"vllm".equalsIgnoreCase(llmConfig.getModelType())) {
            return VERTEX;
        }
        // 서빙 이름이 계열을 감추면(--served-model-name llm 등) 목록 조회가 알려준 원 모델 경로로 한 번 더 본다
        return byName(llmConfig.getModelName())
                .or(() -> ModelRoots.lookup(llmConfig).flatMap(VllmReasoningFamily::byName))
                .orElse(DEFAULT);
    }

    private static Optional<VllmReasoningFamily> byName(String modelName) {
        if (modelName == null) {
            return Optional.empty();
        }
        String name = modelName.toLowerCase(Locale.ROOT);
        for (VllmReasoningFamily family : values()) {
            if (family.modelName != null && family.modelName.matcher(name).find()) {
                return Optional.of(family);
            }
        }
        return Optional.empty();
    }

    /** effort 가 null 이면 thinkingBudget 으로 읽는다: 0 = 끔, 양수 = 켬(수준은 모델 기본), 음수 = 아무것도 싣지 않음. */
    void apply(Map<String, Object> body, EffortLevel effort, int thinkingBudget) {
        Fields fields = rule.fields(Level.of(effort, thinkingBudget), effort);
        if (fields.reasoningEffort() != null) {
            body.put("reasoning_effort", fields.reasoningEffort());
        }
        if (!fields.chatTemplateKwargs().isEmpty()) {
            body.put("chat_template_kwargs", fields.chatTemplateKwargs());
        }
        if (fields.systemFlag() != null) {
            prefixSystem(body, fields.systemFlag());
        }
        if (fields.userFlag() != null) {
            prefixUsers(body, fields.userFlag());
        }
    }

    /** 수준을 바꾸면 요청이 달라지는가 — 어느 수준에도 실을 칸이 없는 계열은 수준을 읽지 않는다. */
    boolean readsEffort() {
        return this != ALWAYS_THINKING;
    }

    /** 이 요청으로 모델이 추론하는가 — UNSET(아무것도 싣지 않음)은 기본이 켬인 계열 말고는 모른다로 본다. vertex 는 묻지 않는다. */
    boolean reasons(EffortLevel effort, int thinkingBudget) {
        if (this == VERTEX) {
            return false;
        }
        Level level = Level.of(effort, thinkingBudget);
        return alwaysReasons || (level != Level.OFF && (level != Level.UNSET || reasonsUnset));
    }

    /** 출력이 추론으로 시작하는가 — 늘 추론하거나 수준이 켬이면 참, 끔이면 거짓, 수준이 없고 기본도 모르면 모른다. */
    Optional<Boolean> startsInReasoning(EffortLevel effort, int thinkingBudget) {
        if (this == VERTEX) {
            return Optional.empty();
        }
        Level level = Level.of(effort, thinkingBudget);
        if (alwaysReasons) {
            return Optional.of(true);
        }
        if (level == Level.OFF) {
            return Optional.of(false);
        }
        if (level == Level.UNSET) {
            return reasonsUnset ? Optional.of(true) : Optional.empty();
        }
        return Optional.of(true);
    }

    /** 이 요청이 추론을 끌 때 대신 쓸 sampling. 끄지 않거나 따로 권장값이 없는 계열이면 비어 있다. */
    Map<String, Object> samplingWhenOff(EffortLevel effort, int thinkingBudget) {
        return Level.of(effort, thinkingBudget) == Level.OFF ? samplingWhenOff : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static void prefixSystem(Map<String, Object> body, String flag) {
        List<Map<String, Object>> messages = (List<Map<String, Object>>) body.get("messages");
        for (Map<String, Object> m : messages) {
            if ("system".equals(m.get("role")) && m.get("content") instanceof String text) {
                m.put("content", flag + "\n" + text);
                return;
            }
        }
        Map<String, Object> system = new HashMap<>();
        system.put("role", "system");
        system.put("content", flag);
        messages.add(0, system);
    }

    @SuppressWarnings("unchecked")
    private static void prefixUsers(Map<String, Object> body, String flag) {
        for (Map<String, Object> m : (List<Map<String, Object>>) body.get("messages")) {
            if ("user".equals(m.get("role")) && m.get("content") instanceof String text) {
                m.put("content", flag + " " + text);
            }
        }
    }

    private static Fields defaultFields(Level level, EffortLevel effort, boolean withThinkingKey) {
        Boolean on = switch (level) {
            case OFF -> false;
            case LOW, MEDIUM, HIGH, ON -> true;
            case UNSET -> null;
        };
        Fields fields = on == null ? Fields.NONE
                : withThinkingKey ? Fields.thinking(on) : Fields.kwargs(Map.of("enable_thinking", on));
        // 고른 effort 는 템플릿 변수로 읽는 모델에 닿도록 그대로 싣는다(none 포함)
        return effort != null ? fields.withEffort(effort.toGptEffort()) : fields;
    }

    enum Level {
        OFF, LOW, MEDIUM, HIGH, ON, UNSET;

        static Level of(EffortLevel effort, int thinkingBudget) {
            if (effort != null) {
                return switch (effort) {
                    case NONE -> OFF;
                    case LOW -> LOW;
                    case MEDIUM -> MEDIUM;
                    case HIGH -> HIGH;
                };
            }
            return thinkingBudget > 0 ? ON : thinkingBudget == 0 ? OFF : UNSET;
        }
    }

    @FunctionalInterface
    private interface Rule {
        Fields fields(Level level, EffortLevel effort);
    }

    private record Fields(String reasoningEffort, Map<String, Object> chatTemplateKwargs, String systemFlag, String userFlag) {
        static final Fields NONE = new Fields(null, Map.of(), null, null);

        static Fields effort(String value) {
            return new Fields(value, Map.of(), null, null);
        }

        static Fields kwargs(Map<String, Object> kwargs) {
            return new Fields(null, kwargs, null, null);
        }

        static Fields systemFlag(String flag) {
            return new Fields(null, Map.of(), flag, null);
        }

        static Fields userFlag(String flag) {
            return new Fields(null, Map.of(), null, flag);
        }

        /** enable_thinking 과 thinking 을 같은 값으로 — 템플릿이 읽는 쪽과 parser 가 읽는 쪽이 어긋나지 않게 */
        static Fields thinking(boolean on) {
            Map<String, Object> kwargs = new LinkedHashMap<>();
            kwargs.put("enable_thinking", on);
            kwargs.put("thinking", on);
            return new Fields(null, kwargs, null, null);
        }

        Fields withEffort(String value) {
            return new Fields(value, chatTemplateKwargs, systemFlag, userFlag);
        }
    }
}
