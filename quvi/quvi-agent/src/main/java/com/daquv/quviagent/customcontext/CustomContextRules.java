package com.daquv.quviagent.customcontext;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.daquv.quviagent.runtime.tool.ProductSkills;

/**
 * 등록·수정의 검사 하나 — 모든 창구(화면·가져오기·Approval Request)가 이것을 부르므로 상한·필수값이 창구마다 갈리지 않는다. 수치와
 * 이름 정규화는 quvi-data 의 custom context 그대로다.
 */
final class CustomContextRules {

    static final int MAX_PERSON_BODY_LENGTH = 2000;
    static final int MAX_ORGANIZATION_BODY_LENGTH = 8000;
    // 공개 Agent Skills 규격의 description 상한 — 이보다 빡빡하면 다른 곳에서 쓰던 skill 을 옮겨 올 때 적용 조건을 줄여야 한다.
    static final int MAX_DESCRIPTION_LENGTH = 1024;
    // 컬럼 폭과 같은 바이트 수 — Oracle VARCHAR2 는 바이트로 세므로 글자 수로만 재면 4바이트 문자가 많은 적용 조건이 저장에서 터진다.
    static final int MAX_DESCRIPTION_BYTES = 4000;
    static final int MAX_NAME_BYTES = 200;

    private CustomContextRules() {
    }

    /**
     * 이름을 프롬프트에 그대로 실을 수 있는 꼴로 — 한글·공백은 남긴다(발동 판정의 라벨이다). 지우는 것은 목록의 "한 줄 한 항목" 을 깨는
     * 제어문자와 프롬프트의 태그·치환 토큰을 깨는 꺾쇠·중괄호·따옴표·역슬래시뿐이다.
     */
    static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        return name.replaceAll("[\\p{Cntrl}\"'<>{}\\\\]", " ").replaceAll("\\s+", " ").trim();
    }

    /** 만들 때 같은 이름으로 보는 둘은 같은 키를 갖는다 — 모델이 돌려준 이름으로 찾는 방식(앞뒤 공백·대소문자 무시)과 같다. */
    static String nameKey(String name) {
        return normalizeName(name).toLowerCase(Locale.ROOT);
    }

    static void requireName(String name) {
        if (name == null || name.isBlank()) {
            throw CustomContextRejected.invalid("customContext.nameRequired", "a name is required");
        }
        if (exceedsBytes(name, MAX_NAME_BYTES)) {
            throw CustomContextRejected.invalid("customContext.nameTooLong",
                    "a name is at most " + MAX_NAME_BYTES + " UTF-8 bytes");
        }
    }

    static void requireBody(Ownership ownership, String body) {
        if (body == null || body.isBlank()) {
            throw CustomContextRejected.invalid("customContext.bodyRequired", "a body is required");
        }
        if (body.length() > ownership.maxBodyLength()) {
            throw CustomContextRejected.invalid("customContext.bodyTooLong",
                    "a body is at most " + ownership.maxBodyLength() + " characters");
        }
    }

    /** skill 만 — 이 문장만으로 적용 여부가 정해지므로 없는 skill 은 영영 불리지 않는다. */
    static void requireCondition(CustomContextKind kind, String description) {
        if (kind != CustomContextKind.SKILL) {
            return;
        }
        if (description == null || description.isBlank()) {
            throw CustomContextRejected.invalid("customContext.conditionRequired",
                    "a skill needs its application condition; it alone decides whether the skill loads");
        }
        if (description.codePointCount(0, description.length()) > MAX_DESCRIPTION_LENGTH) {
            throw CustomContextRejected.invalid("customContext.conditionTooLong",
                    "an application condition is at most " + MAX_DESCRIPTION_LENGTH + " characters");
        }
        if (exceedsBytes(description, MAX_DESCRIPTION_BYTES)) {
            throw CustomContextRejected.invalid("customContext.conditionTooLong",
                    "an application condition is at most " + MAX_DESCRIPTION_BYTES + " UTF-8 bytes");
        }
    }

    // 제품 skill 과 이름이 겹친 custom skill 은 목록에 실리지 않는다 — 받아 두면 켜진 채로 안 실린다.
    static void requireNotProductSkillName(CustomContextKind kind, String name) {
        if (kind == CustomContextKind.SKILL && isProductSkillName(name)) {
            throw CustomContextRejected.invalid("customContext.productSkillName",
                    "a Product skill has this name: " + name + " — a custom skill of the same name does not load");
        }
    }

    static boolean isProductSkillName(String name) {
        String key = nameKey(name);
        return ProductSkills.ALL.stream().anyMatch(p -> nameKey(p.name()).equals(key));
    }

    /** 등록 검사 전부 — 이름은 정규화한 값을 넘긴다. */
    static void requireRegistrable(Ownership ownership, CustomContextKind kind, String name, String description,
                                   String body) {
        requireName(name);
        requireBody(ownership, body);
        requireCondition(kind, description);
        requireNotProductSkillName(kind, name);
    }

    private static boolean exceedsBytes(String text, int maxBytes) {
        return text.getBytes(StandardCharsets.UTF_8).length > maxBytes;
    }
}
