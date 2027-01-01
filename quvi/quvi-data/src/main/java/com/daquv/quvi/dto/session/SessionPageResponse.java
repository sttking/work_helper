package com.daquv.quvi.dto.session;

import java.util.List;
import java.util.Map;

/** 대화 목록 한 쪽 — {@code nextCursor} 가 null 이면 마지막 쪽이다. */
public record SessionPageResponse(List<Map<String, Object>> result, boolean hasNextPage, String nextCursor) {
}
