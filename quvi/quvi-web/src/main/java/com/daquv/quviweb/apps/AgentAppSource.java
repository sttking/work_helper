package com.daquv.quviweb.apps;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

/** The apps the agent keeps. Nothing it says is trusted past its content: a bundle is checked against the hash it was asked for. */
public interface AgentAppSource {

    /**
     * The apps the agent shows the person who sent this request. Empty when there is none or the person is not signed in.
     *
     * @throws AgentAppsUnavailableException when the agent could not be asked — never to be shown as "no apps"
     */
    List<AppRegistryController.AppSummary> appsFor(HttpServletRequest request);

    /**
     * What the agent keeps of the person who sent this request. {@link AppPerson#NONE} when the person is not signed in.
     *
     * @throws AgentAppsUnavailableException when the agent could not be asked
     */
    AppPerson personOf(HttpServletRequest request);

    /**
     * The built-in roles the agent says the person who sent this request holds now — what the shell reads to choose its
     * screens. Empty when the person holds none or is not signed in.
     *
     * @throws AgentAppsUnavailableException when the agent could not be asked
     */
    Set<String> rolesOf(HttpServletRequest request);

    /**
     * The files of the bundle with this content hash, asked of the agent without any identity.
     *
     * @return empty when the agent does not know the hash, or no agent is configured
     * @throws AgentAppsUnavailableException when the agent could not be asked or answered something that is not that bundle
     */
    Optional<Map<String, byte[]>> bundle(String hash);
}
