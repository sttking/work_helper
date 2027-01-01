package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.relay.AuditEntry.Action;

/**
 * invariant — every action quring records has a deliberate Action kind, so a new one cannot fall silently into
 * Other and out of the default view; a verb no action names any more reads as Other.
 *
 * Rule: AU-C11
 */
class AuditKindTest {

    @Test
    void everyRecordedActionIsClassifiedOnPurpose() {
        assertThat(Arrays.stream(Action.values()).filter(a -> !AuditKind.listed(a)).toList()).isEmpty();
        assertThat(AuditKind.of("NO_SUCH_VERB")).isEqualTo(AuditKind.OTHER);
        assertThat(AuditKind.of(Action.CUSTOM_ROLE_CHANGED.name())).isEqualTo(AuditKind.ROLE);
    }
}
