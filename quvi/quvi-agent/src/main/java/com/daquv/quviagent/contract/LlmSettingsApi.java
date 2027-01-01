package com.daquv.quviagent.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * LLM settings on the wire: the LLM providers and models the deployment registers, its default model, the LLM call
 * policy, the connection test, and the models one person may choose from.
 */
public final class LlmSettingsApi {

    private LlmSettingsApi() {
    }

    /**
     * Everything a System Admin edits: providers with their models, the default model, the call policy, the loop
     * tuning and the dictation model's name ({@code dictationModel}, blank when there is none — recordings are then
     * not written down) and the voice model's name ({@code voiceModel}, blank when there is none — live voice is then off),
     * the provider it is called on ({@code voiceProviderId}, blank for the default model's) and the name of the voice it speaks with ({@code voiceName}, never blank).
     */
    @WireRecord
    public record Admin(List<Provider> providers, String defaultModelId, CallPolicy callPolicy, LoopTuning loop,
                        List<String> modelTypes, String dictationModel, String voiceModel, String voiceProviderId,
                        String voiceName) {
    }

    /**
     * A registered provider. {@code credentials} says what is stored without ever returning a secret: {@code stored}
     * whether an entry is kept, {@code type} its authentication kind, {@code headers} the names of its headers.
     */
    @WireRecord
    public record Provider(String id, String name, String modelType, String url, Credentials credentials,
                           List<Model> models, String updatedBy, Instant updatedAt) {
    }

    @WireRecord
    public record Credentials(Boolean stored, String type, List<String> headers, List<String> body) {
    }

    /**
     * A registered model. {@code windowFetch} says how the automatic context-window lookup went while
     * {@code contextWindowTokens} is empty: {@code failed}, {@code unsupported} (the provider has no way to answer),
     * {@code fetched}; absent when it was never tried or the window was entered.
     */
    @WireRecord
    public record Model(String id, String providerId, String name, String modelName, Integer maxTokens,
                        Integer contextWindowTokens, Double temperature, Double topP, Integer topK,
                        Integer thinkingBudget, String verbosity, String effort, Boolean streaming,
                        String windowFetch) {
    }

    /**
     * Saves a provider. {@code credentials} is one credentials entry (a JSON object: a fixed key, or a per-request
     * authentication with its headers and body); absent keeps the stored one, {@code null} JSON or an empty object removes it.
     */
    @WireRecord
    public record ProviderSave(String name, String modelType, String url, JsonNode credentials) {
    }

    @WireRecord
    public record ModelSave(String providerId, String name, String modelName, Integer maxTokens,
                            Integer contextWindowTokens, Double temperature, Double topP, Integer topK,
                            Integer thinkingBudget, String verbosity, String effort, Boolean streaming) {
    }

    @WireRecord
    public record DefaultModel(String modelId) {
    }

    /** The model that dictation transcribes with, on the default model's provider; blank turns dictation off. */
    @WireRecord
    public record DictationModel(String modelName) {
    }

    /**
     * A connection test of a provider and one model name, saved or not. {@code providerId} with no {@code credentials}
     * tests with the provider's stored credentials.
     */
    @WireRecord
    public record TestRequest(String providerId, String modelType, String url, JsonNode credentials, String modelName,
                              Integer maxTokens) {
    }

    /** {@code warning}: it connected, but something must be fixed before it can be used as intended. */
    @WireRecord
    public record TestResult(Boolean ok, String message, Long latencyMs, String warning) {
    }

    /** The deployment's LLM call policy; {@code source} is {@code default} or {@code screen}. */
    @WireRecord
    public record CallPolicy(String source, Integer maxConcurrentCalls, Long baseDelayMs, Long maxDelayMs,
                             Map<String, Integer> retries, String updatedBy, Instant updatedAt, CallPolicy defaults) {
    }

    @WireRecord
    public record CallPolicySave(Integer maxConcurrentCalls, Long baseDelayMs, Long maxDelayMs,
                                 Map<String, Integer> retries) {
    }

    /**
     * The deployment's loop tuning; {@code source} is {@code default} or {@code screen}. A field left out is empty: the
     * product default in {@code defaults} stands. {@code maxIterations} empty or 0 means unlimited; {@code maxRepeatedFailures},
     * {@code maxToolCalls} and {@code subagentSeconds} at 0 or below are empty; {@code maxSubagents} 0 turns subagents off;
     * {@code maxSubSessions} (sub-sessions one default chat runs at once) and {@code maxReportTurns} (turns a default chat
     * takes in a row with no word from the person) at 0 or below are empty, and empty {@code maxSubSessions} means unlimited; a warning count below 2 is empty (off); {@code compactRatio} 0 never compacts; {@code finalOnLimit} empty is on;
     * {@code compactAhead} (summarize in the background before the compaction ratio is reached) empty is on.
     */
    @WireRecord
    public record LoopTuning(String source, Integer maxIterations, Integer maxRepeatedFailures,
                             Integer maxOverflowRecoveries, Double compactRatio, Integer noProgressWarnAfter,
                             Integer sameToolWarnAfter, Boolean finalOnLimit, Integer maxToolCalls,
                             Integer maxSubagents, Integer subagentSeconds, Integer maxSubSessions,
                             Integer maxReportTurns, Integer toolTimeoutSeconds, Boolean compactAhead,
                             String updatedBy, Instant updatedAt, LoopTuning defaults) {
    }

    @WireRecord
    public record LoopTuningSave(Integer maxIterations, Integer maxRepeatedFailures, Integer maxOverflowRecoveries,
                                 Double compactRatio, Integer noProgressWarnAfter, Integer sameToolWarnAfter,
                                 Boolean finalOnLimit, Integer maxToolCalls, Integer maxSubagents,
                                 Integer subagentSeconds, Integer maxSubSessions, Integer maxReportTurns,
                                 Integer toolTimeoutSeconds, Boolean compactAhead) {
    }

    /**
     * The models one person may choose from, after the deployment's list and their Groups' restrictions.
     * {@code defaultModelId} answers when they chose none; {@code mine} is their account default, absent when none or
     * no longer offered.
     */
    @WireRecord
    public record Offered(List<OfferedModel> models, String defaultModelId, String mine) {
    }

    @WireRecord
    public record OfferedModel(String id, String name, String provider) {
    }
}
