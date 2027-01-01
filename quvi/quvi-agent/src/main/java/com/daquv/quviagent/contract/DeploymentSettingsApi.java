package com.daquv.quviagent.contract;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * Bodies of {@code /api/admin/settings/branding}, {@code /api/branding}, {@code /api/admin/settings/web-search}, {@code /api/admin/settings/chat-surfaces} and
 * {@code /api/admin/settings/conversation-retention}.
 */
public final class DeploymentSettingsApi {

    private DeploymentSettingsApi() {
    }

    /**
     * What the deployment searches the web with. {@code backend} is gemini|claude|openai|mcp, absent when web search is
     * off; {@code model} is the search model of a provider backend, absent when it is the language model's;
     * {@code mcpTool} is the tool of the attached MCP server when {@code backend} is mcp. {@code standing} says whether a
     * search would run now — a chosen backend can still stand down (an MCP backend without a tool, a provider other
     * than the language model's with no registered provider of that kind). In a request a key left out is not changed, and a
     * key set to null or blank is cleared.
     */
    @WireRecord
    public record WebSearch(String backend, String model, String mcpTool, Boolean standing) {
    }

    /**
     * The floors of the chat-screen spots quring has, for one Universe: {@code floors} maps each spot (sqlEditor, sqlSteps,
     * resultExport, imageAttachment) to one of {@code choices} (narrowest first — NONE, SYSTEM_ADMIN, UNIVERSE_ADMIN, ANY_ROLE,
     * EVERYONE); a wider floor admits everyone a narrower one does. {@code universeId} is the Universe the floors are
     * of and {@code universeIds} the ones to choose among; 0 stands for a person who has chosen no Universe. {@code deploymentOpen}
     * is false when the deployment's own switch closed image attachment for everyone, whatever its floor says. A spot left at
     * its default is shown at that default. Reading takes an optional {@code universeId}.
     */
    @WireRecord
    public record ChatSurfaces(Long universeId, List<Long> universeIds, Map<String, String> floors,
                               List<String> choices, Boolean deploymentOpen) {
    }

    /** One spot's floor in one Universe — all three keys are read. */
    @WireRecord
    public record ChatSurfaceChange(Long universeId, String surface, String floor) {
    }

    /**
     * Which chat-screen spots stand for the person asking, in the Universe they have chosen: each spot key (sqlEditor,
     * sqlSteps, resultExport, imageAttachment) to whether it stands. A spot whose parent spot is closed does not stand.
     */
    @WireRecord
    public record MyChatSurfaces(Map<String, Boolean> surfaces) {
    }

    /**
     * How many days conversations are kept: {@code days} is the period in force (0 keeps every conversation),
     * {@code deploymentDefault} is what the deployment's environment says and stands when nothing is stored, and
     * {@code stored} says an operator saved a value here. In a request only {@code days} is read: a number saves it
     * (0 included), null clears the saved value so the deployment's own value applies again.
     */
    @WireRecord
    public record ConversationRetention(Integer days, Integer deploymentDefault, Boolean stored) {
    }

    /**
     * The product's name and look in this deployment; an absent field is the product's own first value.
     * {@code primaryColor} is {@code #rrggbb} and {@code onPrimaryColor} the text colour that reads on it (answered only).
     * {@code logoLight}, {@code logoDark}, {@code mark} and {@code favicon} are the image names under
     * {@code /api/branding/images/}; a name changes with its picture (answered only — a picture is sent to
     * {@code /api/admin/settings/branding/images/{slot}}). In a request an absent field stays as it is and a blank one
     * goes back to the first value.
     */
    @WireRecord
    public record Branding(String productName, String primaryColor, String onPrimaryColor, String logoLight,
                           String logoDark, String mark, String favicon) {
    }

    /**
     * What {@code /api/branding} answers to anyone: how the product looks, and {@code language}, the deployment's own — what
     * an app says before it knows who the person is.
     */
    @WireRecord
    public record PublicBranding(@JsonUnwrapped Branding branding, String language) {
    }

    /**
     * The settings of the rooms people talk in. {@code directDays}, {@code groupDays} and {@code noticeDays} are after how
     * many days each message of such a room is deleted, counted from when it was sent; 0 keeps them. {@code agentsRead} is
     * whether agents read a room opened from now on. {@code agentAccessRestricted} lets only those who hold this setting's
     * permission change that for one room. In a request an absent field stays as it is.
     */
    @WireRecord
    public record Rooms(Integer directDays, Integer groupDays, Integer noticeDays, Boolean agentsRead,
                        Boolean agentAccessRestricted) {
    }

    /** A Claude Code or Codex adapter's model as saved — null uses the adapter's own. */
    @WireRecord
    public record AdapterModel(String id, String model) {
    }

    @WireRecord
    public record AdapterModels(List<AdapterModel> items) {
    }

    /** Blank clears it; the adapter's other saved values stay. */
    @WireRecord
    public record AdapterModelSave(String model) {
    }
}
