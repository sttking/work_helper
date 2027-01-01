package com.daquv.quviweb.apps;

/**
 * What the person chose for the screen language and dark mode, as the first response must bake it in. A field is null
 * when there is no choice or it is not one of the values the shell knows; the filter then falls back (UX-I16).
 */
public record FirstPaintChoice(String language, String theme) {

    public static final FirstPaintChoice NONE = new FirstPaintChoice(null, null);
}
