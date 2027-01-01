package com.daquv.quviagent.contract;

import java.util.List;

/**
 * The agent's answer to {@code GET /v0/capabilities}. {@code toolStop} reads as false when absent; no {@code shell} means
 * no shell. {@code tier} is none|container|pod, {@code shell} interpreter|process. {@code imageInput} is true when the
 * composer may take images (png, jpg, webp, gif) — absent reads as false. {@code dictation} is present when a
 * recording is written down ({@code POST /api/dictation}), with the cap of one recording where the deployment set one. {@code attachmentLimits} is present when the
 * conversation takes attachments; a limit it leaves out does not exist. {@code voice} is true when a live voice connection
 * can be opened ({@code /api/voice}) — absent reads as false. {@code canvasMaxTabs} is how many tabs the Canvas of one conversation keeps —
 * absent, as many as are opened.
 */
@WireRecord
public record ServerCapabilities(Orchestrator orchestrator, Sandbox sandbox, Features features) {

    /**
     * {@code adapter} is native|codex|claude — the deployment's default. {@code available} lists every orchestrator the deployment
     * can stand now, the default among them; a new conversation may name one of them. {@code imageInput} of each is what the composer
     * goes by in a conversation it runs; {@code features.imageInput} is the default's.
     */
    @WireRecord
    public record Orchestrator(String adapter, String model, List<Available> available) {

        public Orchestrator(String adapter, String model) {
            this(adapter, model, null);
        }
    }

    @WireRecord
    public record Available(String adapter, Boolean imageInput) {
    }

    @WireRecord
    public record Sandbox(String tier) {
    }

    @WireRecord
    public record Features(Boolean subagents, Boolean toolStop, Boolean background, Boolean attachments,
                           Boolean codeExecution, String shell, Network network, Boolean ptc, Boolean imageInput, Boolean imageAttachments,
                           Dictation dictation, AttachmentLimits attachmentLimits, Boolean voice, Integer canvasMaxTabs) {
    }

    /** Sizes in bytes. {@code maxTotalBytes} counts text and document files together, not images, video or sound. {@code blockedExtensions} are
     * the extensions the deployment refuses, lower case without the dot — absent when it refuses none. {@code maxRoomFiles} is
     * how many files one message between people carries. {@code roomBytes} is the largest file the server's disk takes now. */
    @WireRecord
    public record AttachmentLimits(Long maxFiles, Long maxFileBytes, Long maxTotalBytes, Long maxMediaBytes,
                                   Long maxRoomFiles, Long roomBytes, List<String> blockedExtensions) {
    }

    @WireRecord
    public record Dictation(Long maxSeconds) {
    }

    @WireRecord
    public record Network(Boolean search, Boolean fetch) {
    }
}
