package com.daquv.quviagent.contract;

/** Request and response bodies of {@code /api/settings}. A value the person did not choose has no key (never null). */
public final class SettingsApi {

    private SettingsApi() {
    }

    /**
     * {@code language} is en|ko; {@code theme} is
     * light|dark|solarized-light|solarized-dark|dracula|nord; {@code timeDisplay} is absolute|relative; {@code clock} is
     * 24h|12h; {@code timeZone} is a region zone id (Asia/Seoul); {@code chatSide} is left|right; {@code resultPlace} is
     * workspace|chat; {@code followUps} is on|off; {@code effort} is none|low|medium|high, the effort a new conversation
     * starts with; {@code answerSqlFolded} (a JSON boolean) is whether an answer's SQL opens folded in the SQL editor;
     * {@code chatPaneWidth} is the conversation pane's width beside an open result panel, whole CSS pixels (448px);
     * {@code dbColumnLabels} (a JSON boolean) is whether a table preview's headers show Semantic Layer labels instead of
     * column names; {@code orchestrator} is native|claude|codex, what a new conversation runs on when the person names none;
     * {@code defaultChat} is on|off, whether the person has a default chat that opens and tends sub-sessions;
     * {@code startAppView} is normal|fill|fullscreen, how the app that opens at sign-in is shown;
     * {@code recentApps} is 0|3|5|8, how many recently opened apps stand in the sidebar;
     * {@code voiceName} is the voice it speaks with to this person, by the model's own name for it (Kore);
     * {@code voiceTone} is plain|calm|bright|fast, how it speaks to them;
     * {@code voiceKey} is the key that calls the voice (Ctrl+Shift+Space) or off; {@code voiceLogo} is shown|hidden, whether
     * its logo stands on the screen while it is off; {@code voiceWhilePresenting} is closed|open, the microphone while it goes
     * through an app from start to end; {@code voiceTakingOn} is said|silent, whether it says that it hands work to the agent;
     * {@code voiceStillAfter} and {@code voiceStillEvery} are whole seconds from 5 to 3600 or off, when it says that such work
     * is still under way and how often again.
     * In a request, a key set to null goes back to not chosen.
     */
    @WireRecord
    public record UserSettings(String language, String theme, String timeDisplay, String clock, String timeZone,
                               String chatSide, String resultPlace, String followUps, String effort,
                               Boolean answerSqlFolded, String chatPaneWidth, Boolean dbColumnLabels,
                               String orchestrator, String defaultChat, String startAppView,
                               String recentApps, String voiceName, String voiceKey, String voiceLogo,
                               String voiceWhilePresenting, String voiceTone, String voiceTakingOn,
                               String voiceStillAfter, String voiceStillEvery) {

        public UserSettings(String language, String theme, String timeDisplay, String clock, String timeZone,
                            String chatSide, String resultPlace, String followUps, String effort, Boolean answerSqlFolded,
                            String chatPaneWidth, Boolean dbColumnLabels) {
            this(language, theme, timeDisplay, clock, timeZone, chatSide, resultPlace, followUps, effort, answerSqlFolded,
                    chatPaneWidth, dbColumnLabels, null, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    /**
     * What the screen uses: a value not chosen is filled with the deployment language, light, absolute, 24h, left,
     * workspace, on, {@code defaultChat} on, {@code startAppView}, {@code voiceName}, {@code voiceKey},
     * {@code voiceTakingOn}, {@code voiceStillAfter} and {@code voiceStillEvery} the deployment's own,
     * {@code voiceLogo} shown, {@code voiceWhilePresenting} closed, and {@code answerSqlFolded} and {@code dbColumnLabels} false. A zone not chosen stays absent — the browser's own zone reads the
     * time; so does an effort not chosen — a new conversation takes its model's own — and a chat pane width not chosen —
     * the screen's own default width stands.
     */
    @WireRecord
    public record AppliedSettings(String language, String theme, String timeDisplay, String clock, String timeZone,
                                  String chatSide, String resultPlace, String followUps, String effort,
                                  Boolean answerSqlFolded, String chatPaneWidth, Boolean dbColumnLabels,
                                  String defaultChat, String startAppView, String voiceName, String voiceKey,
                                  String voiceLogo, String voiceWhilePresenting, String voiceTakingOn,
                                  String voiceStillAfter, String voiceStillEvery) {
    }

    @WireRecord
    public record UserSettingsResponse(UserSettings settings, AppliedSettings applied) {
    }
}
