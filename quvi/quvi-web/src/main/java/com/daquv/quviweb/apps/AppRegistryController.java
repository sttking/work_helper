package com.daquv.quviweb.apps;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The apps this product ships and the apps the agent keeps, merged and each only as far as the person may see it; on a
 * shared id the product's wins. The list is not what keeps a person out of an app — the server behind each tool is. The
 * search, order and page of the list screen and the rail's choice are {@link AppListing}'s; every write still goes to the agent.
 */
@RestController
public class AppRegistryController {

    private static final Logger log = LoggerFactory.getLogger(AppRegistryController.class);

    /**
     * What a source says of one app. {@code tools}: server → the tools the app's manifest declares. {@code dataEndpoints}: the
     * Data Endpoint ids it lets the app call with {@code CallDataEndpoint} or {@code ReadDataEndpoint}; empty is not declared. {@code shipped}: an
     * app the product ships. {@code madeBy}, {@code visibility}, {@code editable}: set by the agent only on an app a person
     * owns. {@code byRole}: the person neither owns it nor was given it, and opens it only as an operator. {@code changedAt}: ISO-8601 instant, null when unknown.
     */
    public record AppSummary(String id, String name, String icon, String rail, String bundleHash,
                             Map<String, List<String>> tools, List<String> dataEndpoints, boolean shipped, String madeBy,
                             String visibility, Boolean editable, boolean byRole, String changedAt, AppVoice voice) {

        public AppSummary(String id, String name, String icon, String rail, String bundleHash,
                          Map<String, List<String>> tools, boolean shipped, String madeBy, String visibility,
                          Boolean editable, String changedAt) {
            this(id, name, icon, rail, bundleHash, tools, List.of(), shipped, madeBy, visibility, editable, false, changedAt, null);
        }

        public AppSummary(String id, String name, String icon, String rail, String bundleHash,
                          Map<String, List<String>> tools, boolean shipped) {
            this(id, name, icon, rail, bundleHash, tools, shipped, null, null, null, null);
        }

        public AppSummary(String id, String name, String icon, String rail, String bundleHash,
                          Map<String, List<String>> tools) {
            this(id, name, icon, rail, bundleHash, tools, false);
        }

        public AppSummary(String id, String name, String icon, String rail, String bundleHash) {
            this(id, name, icon, rail, bundleHash, Map.of(), false);
        }
    }

    /** {@code incomplete}: the agent could not be read, so an app missing here may still be the person's. Absent when the page is the whole. */
    public record PageAnswer(@JsonUnwrapped AppListing.Page page, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean incomplete) {
    }

    /** {@code incomplete}: as {@link PageAnswer}'s. */
    public record RailAnswer(@JsonUnwrapped AppListing.Rail rail, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean incomplete) {
    }

    /** What could be read for one request. {@code incomplete}: the agent did not give all of it. */
    private record Seen(List<AppSummary> openable, AppPerson person, boolean incomplete) {
    }

    private final AppBundleStore store;
    private final AppsOrigin appsOrigin;
    private final AgentAppSource agent;
    private final Set<String> overlapsSaid = ConcurrentHashMap.newKeySet();

    public AppRegistryController(AppBundleStore store, AppsOrigin appsOrigin, AgentAppSource agent) {
        this.store = store;
        this.appsOrigin = appsOrigin;
        this.agent = agent;
    }

    // Only the reads are this server's; every write under /api/apps still goes to the agent.
    @GetMapping("/api/apps")
    public PageAnswer apps(HttpServletRequest request, @RequestParam(required = false) String q,
                                @RequestParam(required = false) String group, @RequestParam(required = false) String folder,
                                @RequestParam(required = false) String order, @RequestParam(required = false) Integer page,
                                @RequestParam(required = false) Integer size) {
        AppListing.Query query;
        try {
            query = AppListing.Query.of(q, group, folder, order, page, size);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        Seen seen = seen(request);
        return new PageAnswer(AppListing.list(seen.openable(), seen.person(), query), seen.incomplete());
    }

    @GetMapping("/api/apps/rail")
    public RailAnswer rail(HttpServletRequest request) {
        Seen seen = seen(request);
        return new RailAnswer(AppListing.rail(seen.openable(), seen.person()), seen.incomplete());
    }

    @GetMapping("/api/apps/{id}")
    public AppListing.Listed app(HttpServletRequest request, @PathVariable String id) {
        Seen seen = seen(request);
        Optional<AppListing.Listed> found = AppListing.one(seen.openable(), seen.person(), id);
        // One app is the answer itself, so it is not given half-read: without the person's marks their own app reads as someone else's.
        if (seen.incomplete() && found.filter(AppListing.Listed::shipped).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return found.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private Seen seen(HttpServletRequest request) {
        AtomicBoolean incomplete = new AtomicBoolean();
        List<AppSummary> openable = openable(request, incomplete);
        AppPerson person = orElse(() -> agent.personOf(request), AppPerson.NONE, incomplete);
        return new Seen(openable, person, incomplete.get());
    }

    // The product's apps are known without the agent, so a failed read leaves them listed and marks the answer.
    private static <T> T orElse(Supplier<T> read, T none, AtomicBoolean incomplete) {
        try {
            return read.get();
        } catch (AgentAppsUnavailableException e) {
            incomplete.set(true);
            return none;
        }
    }

    /**
     * Every app the person can open: the product's whose {@code needs} the person meets, then the agent's (which the agent
     * judged). Roles are asked of the agent only when a product app names any, and anew on every call.
     */
    private List<AppSummary> openable(HttpServletRequest request, AtomicBoolean incomplete) {
        List<AppSummary> apps = new ArrayList<>();
        Set<String> held = null;
        for (AppBundle bundle : store.all()) {
            AppNeeds needs = bundle.manifest().visibility();
            if (!needs.everyone() && held == null) {
                held = orElse(() -> agent.rolesOf(request), Set.of(), incomplete);
            }
            if (needs.admits(held)) {
                apps.add(new AppSummary(bundle.manifest().id(), bundle.manifest().name(), bundle.manifest().icon(),
                        bundle.manifest().rail(), bundle.hash(), bundle.manifest().tools(),
                        bundle.manifest().dataEndpoints(), true, null, null, null, false, null, bundle.manifest().voice()));
            }
        }
        // A product app the person cannot see still owns its id.
        Set<String> taken = new HashSet<>();
        store.all().forEach(bundle -> taken.add(bundle.manifest().id()));
        for (AppSummary app : orElse(() -> agent.appsFor(request), List.<AppSummary>of(), incomplete)) {
            if (taken.add(app.id())) {
                apps.add(app);
            } else if (overlapsSaid.add(app.id())) {
                log.warn("the agent keeps an app with id '{}', which is already taken — the one listed is the product's, or the first the agent named", app.id());
            }
        }
        return apps;
    }

    /** Empty {@code origin}: the console's own. */
    @GetMapping("/api/apps/host")
    public Map<String, String> host() {
        return Map.of("origin", appsOrigin.origin());
    }
}
