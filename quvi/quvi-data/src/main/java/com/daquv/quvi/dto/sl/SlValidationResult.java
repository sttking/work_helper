package com.daquv.quvi.dto.sl;

import lombok.Builder;
import lombok.Getter;

import java.util.Comparator;
import java.util.List;

@Getter
@Builder(toBuilder = true)
public class SlValidationResult {

    private final int totalIssues;
    private final int errorCount;
    private final int warnCount;
    private final List<ValidationIssue> issues;

    public static SlValidationResult of(List<ValidationIssue> issues) {
        int errors = 0;
        int warns = 0;
        for (ValidationIssue issue : issues) {
            if (issue.getSeverity() == ValidationIssue.Severity.ERROR) {
                errors++;
            } else {
                warns++;
            }
        }
        return SlValidationResult.builder()
                .totalIssues(issues.size())
                .errorCount(errors)
                .warnCount(warns)
                .issues(issues)
                .build();
    }

    /** 수는 전부를 세고 목록은 ERROR 부터 {@code limit} 개까지만 싣는다. */
    public static SlValidationResult bounded(List<ValidationIssue> issues, int limit) {
        SlValidationResult all = of(issues);
        List<ValidationIssue> shown = issues.stream()
                .sorted(Comparator.comparing(i -> i.getSeverity() != ValidationIssue.Severity.ERROR))
                .limit(limit)
                .toList();
        return all.toBuilder().issues(shown).build();
    }
}
