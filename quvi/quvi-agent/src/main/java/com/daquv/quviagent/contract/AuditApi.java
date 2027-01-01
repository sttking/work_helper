package com.daquv.quviagent.contract;

import java.util.List;
import java.util.Map;

/**
 * Bodies of quring's Audit Log read at {@code /api/admin/audit-log} (lines) and {@code /api/admin/audit-log/counts}.
 * A line holds names, codes and sizes only: quring records no tool argument, result or secret, so none can be read
 * back here.
 */
public final class AuditApi {

    private AuditApi() {
    }

    /**
     * One line. {@code by} is the line's Actor — whoever did it, a person's account id or a part of the product such as
     * {@code audit-log-retention}; never the reader. {@code at} is epoch milliseconds. {@code action} is the recorded
     * action and {@code kind} its Action kind, classified when read. {@code target} is what it was done to: a tool, a door,
     * a permission, a Custom Role or an app. {@code reason} is a code, never words. {@code tokenId} and
     * {@code callId} are on the lines of a call sent to quvi-data: the {@code jti} of the token it carried (the result
     * line only) and the id it carried as {@code X-Request-Id} — quvi-data's lines for that call hold them as their token
     * ID and request ID. {@code basis} is the ground on which an act ran or was stopped, or a person was asked —
     * {@code limit}, {@code app}, {@code product}, {@code person}, {@code allowance} or {@code rule}; null on every other line.
     * {@code limitVersion} is the number of the organization's limits in force then, on the lines that have a basis; 0 is before
     * any change was recorded.
     */
    @WireRecord
    public record AuditLine(String id, long at, String by, String action, String kind, String target, boolean allowed,
                            String reason, String sessionId, String workflowId, String confirmationId, Integer argBytes,
                            Integer resultBytes, String tokenId, String callId, String basis, Long limitVersion) {

        public AuditLine(String id, long at, String by, String action, String kind, String target, boolean allowed,
                         String reason, String sessionId, String workflowId, String confirmationId, Integer argBytes,
                         Integer resultBytes) {
            this(id, at, by, action, kind, target, allowed, reason, sessionId, workflowId, confirmationId, argBytes,
                    resultBytes, null, null, null, null);
        }
    }

    /** One page, newest first. {@code more} when a later page has lines. */
    @WireRecord
    public record AuditPage(List<AuditLine> items, int page, int size, boolean more) {
    }

    /**
     * Counts under the same filters. {@code changes} and {@code all} are the two views' line counts; {@code kinds} counts
     * per Action kind under every filter but the kind and the view, and {@code blocked} the blocked lines likewise.
     */
    @WireRecord
    public record AuditCounts(long changes, long all, Map<String, Long> kinds, long blocked) {
    }
}
