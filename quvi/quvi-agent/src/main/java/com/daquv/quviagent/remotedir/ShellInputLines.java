package com.daquv.quviagent.remotedir;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import com.daquv.quviagent.words.Words;

/**
 * What a person typed into a terminal, a line at a time, as far as the remote echoed it (RD-I31). A program that reads a secret turns
 * the echo off, so a line is given out as typed only once every printable character of it was seen, in order, in the output that
 * came after its first key; a line that ended and was not is {@link #hidden()} at the next line break the output shows, or at the
 * close — no content, no length. An escape sequence is a key or the terminal's own word, never text: it is not waited for and not
 * given out, and a line a key recalled or edited is given out behind {@link #edited()}, since what was typed is not what ran.
 *
 * <p>Trap: input goes in here before it is sent, or its echo may come first and the line read as hidden. A secret whose characters
 * happen to appear in order in the output before the next line break is given out: the price of deciding by the screen.
 */
final class ShellInputLines {

    static String hidden() {
        return Words.say("kept.hiddenInput");
    }

    static String edited() {
        return Words.say("kept.editedInput");
    }

    /** A line that never ends is cut into pieces of this many characters, each settled the same way. */
    static final int PIECE = 4096;

    private static final char ESC = 0x1b;

    /** A whole escape sequence: CSI, SS3, a string (OSC, DCS) up to its terminator, or ESC and one character (an Alt key). */
    private static final Pattern WHOLE = Pattern.compile("\\x1b(\\[[ -?]*[^ -?]|O.|[\\]P].*(\\x07|\\x1b\\\\)|[^\\[O\\]P])", Pattern.DOTALL);

    /**
     * What no key sends: the marks around a paste, and the terminal's reports (focus, mouse, answers to a program's queries). Trap: a
     * string is a report only in the exact form of an answer, or text typed inside one would leave the record without a trace.
     */
    private static final Pattern NOT_A_KEY = Pattern.compile("\\x1b(\\[(20[01]~|[IO]|[<?>=]?[0-9;]*\\$?[RcnytMm])"
            + "|\\](4;[0-9]+|1[0-2]);rgb:[0-9a-fA-F/]+(\\x07|\\x1b\\\\)|P[01]\\$r[0-9;]*[\"' ]?[a-zA-Z]?\\x1b\\\\)");

    private static final class Line {
        private final StringBuilder raw = new StringBuilder();
        private final StringBuilder printable = new StringBuilder();
        private int seen;
        private boolean ended;
        private boolean edited;

        boolean shown() {
            return seen >= printable.length();
        }
    }

    private final Consumer<String> record;
    private final Deque<Line> lines = new ArrayDeque<>();
    /** The escape sequence begun and not whole yet; the rest may come in a later call. */
    private final StringBuilder sequence = new StringBuilder();

    ShellInputLines(Consumer<String> record) {
        this.record = record;
    }

    synchronized void typed(String data) {
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            if (inSequence(c)) {
                continue;
            }
            Line line = lines.peekLast();
            if (c == '\n' && line != null && line.ended && line.raw.charAt(line.raw.length() - 1) == '\r') {
                line.raw.append(c);
                continue;
            }
            line = open();
            line.raw.append(c);
            if (c == '\r' || c == '\n') {
                line.ended = true;
            } else if (printable(c)) {
                line.printable.append(c);
            }
            line.ended |= line.raw.length() >= PIECE;
        }
        settle();
    }

    private Line open() {
        Line line = lines.peekLast();
        if (line == null || line.ended) {
            line = new Line();
            lines.addLast(line);
        }
        return line;
    }

    private boolean inSequence(char c) {
        if (sequence.isEmpty()) {
            if (c == ESC) {
                sequence.append(c);
            }
            return c == ESC;
        }
        if (c == '\r' || c == '\n') {
            // The Esc key by itself, then Enter: the line still ends here.
            open().edited = true;
            sequence.setLength(0);
            return false;
        }
        if (c == ESC && sequence.length() == 1) {
            // The Esc key by itself, then a key that sends a sequence of its own.
            open().edited = true;
            return true;
        }
        sequence.append(c);
        if (WHOLE.matcher(sequence).matches() || sequence.length() >= PIECE) {
            if (!NOT_A_KEY.matcher(sequence).matches()) {
                open().edited = true;
            }
            sequence.setLength(0);
        }
        return true;
    }

    synchronized void shown(String output) {
        for (int i = 0; i < output.length() && !lines.isEmpty(); i++) {
            char c = output.charAt(i);
            Line line = lines.peekFirst();
            if (!line.shown() && c == line.printable.charAt(line.seen)) {
                line.seen++;
            } else if (line.ended && !line.shown() && (c == '\n' || c == '\r')) {
                lines.removeFirst();
                record.accept(hidden());
            }
            settle();
        }
    }

    /** The terminal closed: every line left is settled now. */
    synchronized void close() {
        settle();
        for (Line line = lines.pollFirst(); line != null; line = lines.pollFirst()) {
            give(line);
        }
    }

    private void settle() {
        while (!lines.isEmpty() && lines.peekFirst().ended && lines.peekFirst().shown()) {
            give(lines.removeFirst());
        }
    }

    private void give(Line line) {
        if (!line.shown()) {
            record.accept(hidden());
            return;
        }
        String text = line.raw.toString().replaceFirst("[\\r\\n]+$", "");
        record.accept(!line.edited ? text : text.isEmpty() ? edited() : edited() + " " + text);
    }

    private static boolean printable(char c) {
        return c >= 0x20 && c != 0x7f && !(c >= 0x80 && c <= 0x9f);
    }
}
