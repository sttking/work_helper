package com.daquv.quviweb.apps;

public class AgentAppsUnavailableException extends RuntimeException {

    public AgentAppsUnavailableException(String message) {
        super(message);
    }

    public AgentAppsUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
