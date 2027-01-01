package com.daquv.quvi.dto.agent.content;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * Agent 응답 본문의 한 조각 — flat domain 필드(sql/finalAnswer/…)를 대체하는 확장 가능한 part.
 *
 * <p>안정 envelope({@code AgentResponse})은 클라이언트가 의존하는 계약이고, 세부는 여기 part 로
 * 내려가 additive 하게 진화한다(추가/변경이 클라 무파손). web_quvi UI ContentItem 의 {@code data_type}
 * 컨벤션과 1:1 정렬되도록 discriminator 는 {@code data_type}, 각 impl 은 snake_case 직렬화.</p>
 *
 * <p><b>Forward-compat 불변식</b>: 모르는 {@code data_type} 은 {@link DataPart} 로 역직렬화된다
 * ({@code defaultImpl}) — 클라이언트는 모르는 part 를 무시하면 되고, 새 part 추가가 기존 소비자를
 * 깨지 않는다.</p>
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "data_type", visible = true, defaultImpl = DataPart.class)
@JsonSubTypes({
        @JsonSubTypes.Type(value = TextPart.class, name = "text"),
        @JsonSubTypes.Type(value = TablePart.class, name = "table"),
        @JsonSubTypes.Type(value = DataPart.class, name = "data")
})
public sealed interface ContentPart permits TextPart, TablePart, DataPart {

    /** 직렬화 discriminator 값 (text/table/… 또는 미등록 kind). */
    String getDataType();
}
