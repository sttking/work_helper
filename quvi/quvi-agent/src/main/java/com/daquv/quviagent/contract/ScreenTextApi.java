package com.daquv.quviagent.contract;

import java.util.List;
import java.util.Map;

/** Bodies of {@code /api/universes/{id}/screen-text} and {@code /api/admin/screen-text}. */
public final class ScreenTextApi {

    private ScreenTextApi() {
    }

    /**
     * The words a Universe set for the chat screen's three spots. {@code texts} is spot ({@code emptyHeading},
     * {@code inputHint}, {@code footnote}) → screen language ({@code ko}, {@code en}) → text; a spot or language the
     * Universe did not set is absent, and the screen shows the product wording there. In a write request a language
     * named with a blank text is cleared and one left out is not changed.
     */
    @WireRecord
    public record Texts(Long universeId, Map<String, Map<String, String>> texts) {
    }

    /** The Universes this person may set words for — all the Universes a Group reaches for a System Admin, their own for a Universe Admin. */
    @WireRecord
    public record Editable(List<Long> universeIds) {
    }
}
