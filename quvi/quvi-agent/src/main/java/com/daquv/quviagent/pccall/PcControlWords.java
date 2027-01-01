package com.daquv.quviagent.pccall;

import java.util.Map;

/** 앱과 그 도우미(quvi-desktop 의 pcControl.ts·hands)가 까닭으로 말하는 부호를 에이전트에게 하는 말로 — 부호는 앱이 정한다. */
final class PcControlWords {

    private static final String ENDED = "Do nothing more on the PC in this turn: tell the person how far it came, and go on only when they say so";

    private static final Map<String, String> WORDS = Map.ofEntries(
            Map.entry("person", "the person used the mouse or the keyboard, which stops you. " + ENDED),
            Map.entry("asked", "the person pressed stop. " + ENDED),
            Map.entry("stopped", "the person stopped this turn's use of the PC before this. " + ENDED),
            Map.entry("busy", "the person kept using the mouse or the keyboard for ten seconds, so nothing was done. Wait, or ask them to let go"),
            Map.entry("secret", "the person is typing a secret into the desktop app, so nothing is looked at or done until they are through"),
            Map.entry("ended", "the person's permission for the PC ended, by them or by its time, and what was seen was not taken in. " + ENDED),
            Map.entry("locked", "the PC is locked, or shows Windows' own question for an administrator. Only the person can go on from there"),
            Map.entry("app_window", "this service's own windows are for the person alone: you can see them, but not press or type in them - what is "
                    + "confirmed there is theirs to decide. If the app is only in the way, name the window you want with 'window'"),
            Map.entry("not_open", "this deployment does not open that window to you. Do not try another way to it"),
            Map.entry("closed_place", "a window there shows a folder that is blocked on this PC, or a search or another list of too many files to tell, "
                    + "or what was to be typed names a blocked folder, so nothing "
                    + "was pressed or typed there and no picture was taken. Do not try another way to it. For other work, ask the person to close "
                    + "or minimize that window, or look at one other window"),
            Map.entry("places_unread", "the desktop app could not tell whether a window shows a folder that is blocked on this PC, so nothing was "
                    + "pressed, typed or pictured. Try once more, then tell the person"),
            Map.entry("above", "that window runs with an administrator's rights, and Windows takes no input for it from this app. The person has "
                    + "to do it"),
            Map.entry("covered", "another window came over that place. Look again"),
            Map.entry("window_gone", "that window is closed. Look again"),
            Map.entry("window_changed", "the window has another size than in your picture, or the point is outside it. Look again and take the "
                    + "point from the new picture"),
            Map.entry("minimized", "that window is minimized. ControlPc with its 'window' brings it up"),
            Map.entry("not_front", "Windows did not bring that window to the front. Click it, or its button on the taskbar"),
            Map.entry("nothing_there", "no window takes input there"),
            Map.entry("no_picture", "points need the 'look' id of a picture of this conversation, and that one is not known on the PC any more. "
                    + "Look again"),
            Map.entry("no_such_screen", "there is no screen of that number; 'screens' says how many there are"),
            Map.entry("no_such_key", "a key name was not known"),
            Map.entry("no_clicking", "this deployment lets you look, move the pointer and scroll, but not click or drag. The person has to click"),
            Map.entry("no_watch", "Windows did not let the app watch for the person's hand, and without that nothing is done"),
            Map.entry("refused", "Windows took no input just then. Look again"),
            Map.entry("bad_request", "the desktop app did not understand the request; it may have to be updated"));

    private PcControlWords() {
    }

    static String of(String code) {
        return WORDS.getOrDefault(code, "the desktop app gave the reason '" + (code.length() > 40 ? code.substring(0, 40) : code) + "'");
    }
}
