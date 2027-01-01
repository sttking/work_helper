package com.daquv.quviagent.screentext;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The three spots of the chat screen that take a Universe's own words; every other wording is the product's. */
public enum ScreenSpot {
    EMPTY_HEADING("emptyHeading"),
    INPUT_HINT("inputHint"),
    FOOTNOTE("footnote");

    private final String wire;

    ScreenSpot(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public static List<String> wires() {
        return Arrays.stream(values()).map(ScreenSpot::wire).toList();
    }

    public static Optional<ScreenSpot> parse(String wire) {
        return Arrays.stream(values()).filter(s -> s.wire.equals(wire)).findFirst();
    }
}
