package com.daquv.quviagent.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Sandbox profiles on the wire: the named container environments a System Admin registers, and the choice a conversation
 * makes among them.
 */
public final class SandboxProfilesApi {

    private SandboxProfilesApi() {
    }

    /** Everything a System Admin edits. {@code env} and {@code mirrorEnv} are plain text: no secret belongs in either. */
    @WireRecord
    public record Admin(List<Profile> profiles) {
    }

    @WireRecord
    public record Profile(String id, String name, String description, String image, Map<String, String> env,
                          Map<String, String> mirrorEnv, Integer conversations, String updatedBy, Instant updatedAt) {
    }

    /**
     * Saves a profile as a whole. {@code mirrorEnv} values may carry {@code {mirror}} (the deployment's package mirror
     * address) and {@code {mirrorHost}}; they apply only where the deployment names a mirror.
     */
    @WireRecord
    public record ProfileSave(String name, String description, String image, Map<String, String> env,
                              Map<String, String> mirrorEnv) {
    }

    /** What any signed-in person may pick for a conversation: the name and what it is for, never the image or environment. */
    @WireRecord
    public record Offered(List<Option> profiles, String chosen) {
    }

    @WireRecord
    public record Option(String name, String description) {
    }

    /** {@code name} null or blank leaves the conversation on the deployment's own image. */
    @WireRecord
    public record Choice(String name) {
    }
}
