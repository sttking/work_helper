package com.daquv.quviweb.apps;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Where a person's own choice is read on the shell's first response. Called once per page load, so it must be quick and
 * must not throw — an answer it cannot give is {@link FirstPaintChoice#NONE}.
 */
@FunctionalInterface
public interface FirstPaintChoiceSource {

    FirstPaintChoice of(HttpServletRequest request);
}
