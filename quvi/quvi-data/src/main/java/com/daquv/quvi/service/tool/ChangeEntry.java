package com.daquv.quvi.service.tool;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Add/Edit tool 응답의 changes[] 항목.
 * add 케이스는 {@code before}가 null (생략됨), edit 케이스는 before/after 둘 다 존재.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChangeEntry(String field, String before, String after) {

    public static ChangeEntry added(String field, String after) {
        return new ChangeEntry(field, null, after != null ? after : "");
    }

    public static ChangeEntry edited(String field, String before, String after) {
        return new ChangeEntry(field, before != null ? before : "", after != null ? after : "");
    }
}
