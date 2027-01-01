package com.daquv.quvi.dto.issue;

import java.util.List;

public record IssuePageDto(List<IssueDto> content, long total, String sort) {
}
