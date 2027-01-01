package com.daquv.quviagent.contract;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Bodies of the app store at {@code /api/apps} and {@code /api/app-bundles/{hash}}. {@code bundleHash} (and {@code hash})
 * is the SHA-256, lower-case hex, of the bundle's files: paths in code-unit order, and for each file the decimal byte
 * length of the path, a 0 byte, the path, the decimal byte length of the content, a 0 byte, the content (UTF-8).
 * Files are text only: a path maps to its content. A bundle holds nothing per person.
 */
public final class AppsApi {

    private AppsApi() {
    }

    /**
     * One app in the list; the list holds only the apps the caller may see. Also the answer to create and change.
     * {@code tools} is what its manifest declares it calls (server name → tool names); absent when it declares none.
     * {@code dataEndpoints} is the Data Endpoint ids its manifest lets it call with {@code CallDataEndpoint} or {@code ReadDataEndpoint}; absent when it
     * declares none, and then its host does not judge the id.
     * {@code madeBy}, {@code visibility} and {@code editable} are set only on an app a person owns: the owner's account id,
     * who reads it ({@code PERSONAL}, {@code USERS}, {@code GROUPS} or {@code ALL}), and whether the caller may change or delete it
     * (the owner and an operator may; anyone else copies it to change it). An app the product ships or an organization
     * uploaded has none of the three. {@code byRole} is true on an app the caller neither owns nor was given and reads only
     * because they are an operator, and absent on any other. {@code changedAt} is when the app row last changed, an ISO-8601 UTC instant in whole
     * seconds; absent on an app picked from the market. {@code voice} is how the voice speaks in it to a person who chose nothing
     * themselves; absent when its manifest does not say.
     */
    @WireRecord
    public record AppSummary(String id, String name, String icon, String rail, String bundleHash,
                             Map<String, List<String>> tools, List<String> dataEndpoints, String madeBy,
                             String visibility, Boolean editable, Boolean byRole, String changedAt, AppVoice voice) {
    }

    /**
     * {@code name} is a voice by the voice model's own name for it, {@code tone} one of the tones of a person's settings; each absent when not
     * said. A name or a tone the reader does not know counts as not said.
     */
    @WireRecord
    public record AppVoice(String name, String tone) {
    }

    @WireRecord
    public record AppList(List<AppSummary> items) {
    }

    /**
     * The caller's star, one at most: {@code appId} is the app they land on after signing in, absent when they have none.
     * A star stays when its app can no longer be opened, so it may name an app the list of apps does not hold.
     */
    @WireRecord
    public record AppStar(String appId) {
    }

    /** Body of {@code POST /api/app-stars}: star {@code appId}, moving the star that was there. */
    @WireRecord
    public record AppStarInput(String appId) {
    }

    /**
     * What the caller keeps about one app: whether it is pinned and when they last opened it (an ISO-8601
     * UTC instant in milliseconds; absent when never), and whether they hid it from their own list. {@code pinOrder} is the
     * place the person gave the pin, smallest first; absent when they gave none. An entry exists for each app the caller
     * pinned, opened or hid, and may name an app the list of apps does not hold.
     */
    @WireRecord
    public record AppMark(String appId, boolean pinned, String openedAt, boolean hidden, Integer pinOrder) {
    }

    /** A named group of apps the caller made; the order of {@code appIds} is the order shown. */
    @WireRecord
    public record AppFolder(String id, String name, List<String> appIds) {
    }

    /**
     * Answer of {@code GET /api/app-person}: everything about the caller's own apps that is theirs and not the app's.
     * {@code starred} is the app they land on (absent when none); {@code picked} holds the ids of the
     * apps they picked from the market, as the list of apps shows them. {@code recentApps} is how many recently opened
     * apps they want in the sidebar, absent when not chosen.
     */
    @WireRecord
    public record AppPerson(String userId, String starred, List<AppMark> marks, List<String> picked,
                            List<AppFolder> folders, Integer recentApps) {
    }

    /** Body of {@code POST /api/app-pins} and of {@code POST /api/app-pins/delete}. */
    @WireRecord
    public record AppPinInput(String appId) {
    }

    /** Answer of {@code POST /api/app-pins}; {@code openedAt} is as in {@link AppMark}. */
    @WireRecord
    public record AppPinned(String appId, boolean pinned, String openedAt) {
    }

    /**
     * Body of {@code POST /api/app-pins/order}: the caller's pinned apps in the order wanted. A pin left out keeps its place among
     * the others; an app that is not pinned is ignored.
     */
    @WireRecord
    public record AppPinOrderInput(List<String> appIds) {
    }

    /** Answer of {@code POST /api/app-pins/order}: every pin of the caller, in order. */
    @WireRecord
    public record AppPinOrder(List<String> appIds) {
    }

    /**
     * Body of {@code POST /api/app-hides}, which hides an app shared with the caller from the caller's own list, and of
     * {@code POST /api/app-hides/delete}, which shows it again. Neither changes who reads the app.
     */
    @WireRecord
    public record AppHideInput(String appId) {
    }

    /** Body of {@code POST /api/app-folders}: the caller's whole folder set, replacing what was there. */
    @WireRecord
    public record AppFoldersInput(List<AppFolder> folders) {
    }

    /** Answer of {@code POST /api/app-folders}: the folders as kept. */
    @WireRecord
    public record AppFolders(List<AppFolder> folders) {
    }

    /**
     * Body of create ({@code id} required) and change (the path's id rules; a body id must equal it). {@code manifest.json}
     * is made by the server from the other fields and cannot be in {@code files}. {@code needs} is null (everyone) or
     * {@code {"anyRole": [built-in role names]}} (a person holding one of them, exact case); an object this server does not
     * understand is stored but hidden from everyone. {@code starters} is an optional list of Starter
     * Questions (at most 10, each at most 200 characters, each wording once) that join an empty conversation's list for as
     * long as the app is visible to the person; it is kept in {@code manifest.json}, so a bundle read returns it.
     * {@code tools} is an optional object of server name to the tool names the app calls on it (each name once in all,
     * at most 200); the app's host refuses any call outside it. {@code voice} is an optional {@link AppVoice}.
     * {@code dataEndpoints} is an optional list of the Data Endpoint ids the app may call by id (each once, at most 200). A
     * change that leaves it out keeps the list the app has; an empty list takes it off.
     */
    @WireRecord
    public record AppInput(String id, String name, String icon, String rail, JsonNode needs, List<String> starters,
                           Map<String, String> files, JsonNode tools, JsonNode voice, List<String> dataEndpoints) {
    }

    /**
     * Body of {@code POST /api/apps/{id}/share}: how widely a person's app is read. {@code visibility} is {@code PERSONAL},
     * {@code USERS}, {@code GROUPS} or {@code ALL}; {@code sharedWith} is every recipient of {@code USERS} and
     * {@code sharedWithGroups} every Group of {@code GROUPS}, each written as the Group's id in its decimal text (the ids
     * exceed what a JSON number holds exactly); each list is replaced whole and an empty one narrows the app to
     * {@code PERSONAL}; each is ignored for the other visibilities.
     */
    @WireRecord
    public record AppShareRequest(String visibility, List<String> sharedWith, List<String> sharedWithGroups) {
    }

    /**
     * Answer of {@code GET /api/apps/{id}/share}, for those who may change the app: {@code sharedWith} holds the recipients
     * when {@code USERS} and {@code sharedWithGroups} the Group ids when {@code GROUPS}; each is empty otherwise.
     */
    @WireRecord
    public record AppShare(String visibility, List<String> sharedWith, List<String> sharedWithGroups) {
    }

    /** One Group the caller may share an app to: an id in its decimal text, and its name. */
    @WireRecord
    public record ShareGroup(String id, String name) {
    }

    /**
     * Answer of {@code GET /api/apps/share-groups}: the Groups the caller may pick for {@code GROUPS} — every Group for an
     * operator, the Groups the caller belongs to otherwise.
     */
    @WireRecord
    public record ShareGroupList(List<ShareGroup> items) {
    }

    /**
     * Body of {@code POST /api/apps/{id}/tool-calls}: an app's {@code tools/call}, which the app's host sends for the
     * signed-in person. {@code server} is the name an attached MCP server gives itself ({@code serverInfo.name})
     * or a registered server's registered name; the host has already checked that the app's manifest declares the tool
     * under it. A call that came back {@code confirm} is sent
     * again with the same {@code server}, {@code name} and {@code arguments}, its {@code confirmation} and the person's
     * {@code decision} ({@code approve} or {@code reject}); a confirmation is good for that one call, once.
     */
    @WireRecord
    public record AppToolCallRequest(String server, String name, JsonNode arguments, String confirmation,
                                     String decision) {
    }

    /**
     * How one app tool call ended. {@code status}: {@code done} (the tool's {@code text}, and its {@code structured}
     * content if the server gave one), {@code error} (the server refused; {@code text} is its own words),
     * {@code confirm} (nothing ran yet: put {@code summary} to the person and send the call again with
     * {@code confirmation}; {@code asker} is {@code server} when the lines are the server's own question, else
     * {@code quring}; {@code expiresIn} is how many seconds an answer is still taken), {@code rejected} (the person said no;
     * nothing was written), {@code expired} (the answer came after that time: neither an approval nor a rejection, and
     * nothing was written) or {@code actionRequired} (the server wants the person to do something elsewhere; {@code text}
     * says what).
     */
    @WireRecord
    public record AppToolCallResult(String status, String text, JsonNode structured, String confirmation,
                                    List<String> summary, String asker, Long expiresIn) {
    }

    /**
     * Body of {@code POST /api/apps/{id}/file-saves}: the host is about to save a file an app handed it, for the signed-in
     * person who approved it. Only the type and the UTF-8 size travel — never the name or the content, which the app wrote.
     * Answered 204 once recorded; the host saves nothing otherwise.
     */
    @WireRecord
    public record AppFileSaveRequest(String mimeType, Long bytes) {
    }

    /**
     * {@code GET /api/page-files/formats}: the file formats the signed-in person can be given a page in now, in the order a menu
     * shows them — {@code pptx}, {@code pdf}, {@code html}. A format the deployment closed is absent.
     */
    @WireRecord
    public record PageFileFormats(List<String> formats) {
    }

    /**
     * Body of {@code POST /api/page-files/calls}: the console turns the page it shows — an app, or a draft in the Canvas — into a
     * file, for the signed-in person. {@code name} is {@code PlanReportPptx}, {@code ExportReportPptx} or
     * {@code ExportReportHtml}; {@code app} is the app's id, absent for a draft. A PDF is drawn by the page itself. Answered as an app's call is ({@link AppToolCallResult}).
     */
    @WireRecord
    public record PageFileCall(String app, String name, JsonNode arguments) {
    }

    /** The internal read by {@code quring-web}: the hash is the only access check, so no identity travels with it. */
    @WireRecord
    public record AppBundle(String hash, Map<String, String> files) {
    }
}
