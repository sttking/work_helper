package com.daquv.quviagent.customcontext;

import com.daquv.quviagent.storedvalue.StoredEnum;
import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** memory 는 그 소유의 턴마다 조건 없이 실리고, skill 은 이름·적용 조건만 목록에 서서 모델이 {@code Skill} 로 부를 때 본문이 온다. */
@StoredEnum
public enum CustomContextKind {
    MEMORY,
    SKILL,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 턴에 싣지 않는다. */
    @JsonEnumDefaultValue
    UNREAD
}
