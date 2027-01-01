package com.daquv.quvi.agent.common.prompt;

public class PromptTemplate {
    private String userPrompt;
    private String systemPrompt; // nullable

    public PromptTemplate(String userPrompt) {
        this.userPrompt = userPrompt;
    }

    public static PromptTemplate from(String userPrompt) {
        return new PromptTemplate(userPrompt);
    }

    // 기본 치환 메서드
    public String replace(String placeholder, String value) {
        return userPrompt.replace(placeholder, value);
    }

    /**
     * 시스템 프롬프트 설정
     * build() 시 userPrompt 앞에 prepend 됩니다.
     */
    public PromptTemplate withSystemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt;
        return this;
    }

    /**
     * userPrompt와 systemPrompt 모두에 플레이스홀더 치환을 적용합니다.
     *
     * @param replacements 플레이스홀더-값 쌍 (예: "{key1}", value1, ...). ⚠️ 홀수 개면 마지막 하나는
     *                     조용히 버려지고, null 값은 빈 문자열로 치환된다.
     */
    public PromptTemplate substituteAll(String... replacements) {
        for (int i = 0; i < replacements.length; i += 2) {
            if (i + 1 < replacements.length) {
                String placeholder = replacements[i];
                String value = replacements[i + 1] != null ? replacements[i + 1] : "";
                if (userPrompt != null) {
                    userPrompt = userPrompt.replace(placeholder, value);
                }
                if (systemPrompt != null) {
                    systemPrompt = systemPrompt.replace(placeholder, value);
                }
            }
        }
        return this;
    }

    public String getSystemPrompt() {
        return systemPrompt != null ? systemPrompt : "";
    }

    public String getUserPrompt() {
        return userPrompt != null ? userPrompt : "";
    }

    /**
     * 완성된 프롬프트 생성
     * systemPrompt + userPrompt 순서로 결합합니다.
     * Simple node 에서 단일 프롬프트로 사용합니다.
     */
    public String build() {
        StringBuilder fullPrompt = new StringBuilder();

        // 시스템 프롬프트 (있으면 앞에 추가)
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            fullPrompt.append(systemPrompt).append("\n\n");
        }

        // main 프롬프트 (userPrompt)
        if (userPrompt != null && !userPrompt.isEmpty()) {
            fullPrompt.append(userPrompt);
        }

        return fullPrompt.toString();
    }
}