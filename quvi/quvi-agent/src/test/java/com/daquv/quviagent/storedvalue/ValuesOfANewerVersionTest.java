package com.daquv.quviagent.storedvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;

import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a name in a stored enum column that this version does not know is read as that enum's UNREAD and breaks
 * no other row; UNREAD itself is never stored, and neither is a value this version only reads.
 *
 * Rule: DL-I23
 */
@SpringBootTest
class ValuesOfANewerVersionTest {

    private enum Kind { KNOWN, UNREAD, @ReadFirst NEXT }

    private enum WithoutUnread { KNOWN }

    @Autowired
    private PersistenceManagedTypes managed;

    private final StoredEnumType<Kind> type = new StoredEnumType<>(Kind.class);

    @Test
    void anUnknownNameIsUnreadAndIsNotWrittenBack() {
        assertThat(type.fromName("KNOWN")).isEqualTo(Kind.KNOWN);
        assertThat(type.fromName("FROM_A_LATER_VERSION")).isEqualTo(Kind.UNREAD);
        assertThat(type.fromName(null)).isNull();
        assertThat(type.toName(Kind.KNOWN)).isEqualTo("KNOWN");
        assertThatThrownBy(() -> type.toName(Kind.UNREAD)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aValueThatIsOnlyReadIsNotStored() {
        assertThat(type.fromName("NEXT")).isEqualTo(Kind.NEXT);
        assertThatThrownBy(() -> StoredEnums.refuseReadFirst(new Object[] {"x", null, Kind.NEXT}))
                .hasMessageContaining("only read in this version");
        assertThat(StoredEnums.refuseReadFirst(new Object[] {Kind.KNOWN, 1L})).isFalse();
    }

    @Test
    void anEnumWithoutUnreadStopsTheStart() {
        assertThatThrownBy(() -> new StoredEnumType<>(WithoutUnread.class)).hasMessageContaining("UNREAD");
    }

    @Test
    void everyStoredEnumIsCovered() {
        Set<Class<?>> stored = StoredEnums.in(List.copyOf(managed.getManagedClassNames()));
        assertThat(stored).hasSizeGreaterThan(15).allSatisfy(e ->
                assertThat(e.getEnumConstants()).anyMatch(c -> ((Enum<?>) c).name().equals("UNREAD")));
    }

    @StoredEnum
    private enum Text { KNOWN, UNREAD, @ReadFirst NEXT }

    private static final class Row {
        @StoredCodes(value = {"on", "off"}, unread = "off")
        private String state;
        @StoredCodes(value = {}, unread = "set by the caller")
        private String open;
    }

    @Test
    void anEnumKeptAsTextFollowsTheSameRule() {
        assertThat(StoredValues.read(Text.class, "KNOWN")).isEqualTo(Text.KNOWN);
        assertThat(StoredValues.read(Text.class, "LATER")).isEqualTo(Text.UNREAD);
        assertThat(StoredValues.read(Text.class, null)).isNull();
        assertThat(StoredValues.write(Text.KNOWN)).isEqualTo("KNOWN");
        assertThatThrownBy(() -> StoredValues.write(Text.UNREAD)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> StoredValues.write(Text.NEXT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aCodeItsColumnDoesNotListFailsTheTestsThatStoreIt() {
        String[] names = {"state", "open"};
        assertThat(StoredEnums.codesAreDeclared(Row.class, names, new Object[] {"on", "anything"})).isTrue();
        assertThat(StoredEnums.codesAreDeclared(Row.class, names, new Object[] {null, null})).isTrue();
        assertThatThrownBy(() -> StoredEnums.codesAreDeclared(Row.class, names, new Object[] {"new", null}))
                .isInstanceOf(AssertionError.class).hasMessageContaining("Row.state");
    }

    @Test
    void storedJsonOfANewerVersionIsReadWithoutWhatItAdds() throws Exception {
        assertThat(JsonMappers.STORED.readValue("{\"name\":\"a\",\"cellOfALaterVersion\":1}", Kept.class).name()).isEqualTo("a");
    }

    private record Kept(String name) {
    }
}
