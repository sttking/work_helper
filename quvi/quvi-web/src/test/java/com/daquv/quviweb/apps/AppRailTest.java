package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviweb.apps.AppPerson.Mark;
import com.daquv.quviweb.apps.AppRegistryController.AppSummary;

/**
 * invariant — the rail holds only the person's starred app, pinned apps, the most recently opened ones and the market
 * picks, each once, and never an app the person cannot open, whatever marked it.
 *
 * Rule: QAP-C7
 */
class AppRailTest {

    private static AppSummary app(String id) {
        return new AppSummary(id, "App " + id, null, null, "a".repeat(64));
    }

    private static List<AppSummary> apps(String... ids) {
        List<AppSummary> apps = new ArrayList<>();
        for (String id : ids) {
            apps.add(app(id));
        }
        return apps;
    }

    private static List<String> ids(AppListing.Rail rail) {
        return rail.items().stream().map(standing -> standing.app().id()).toList();
    }

    private static Mark opened(String id, int day) {
        return new Mark(id, false, String.format("2026-01-%02dT00:00:00Z", day));
    }

    @Test
    void theFirstScreenStandsFirstThenThePinnedByNameThenThePicksThenTheRecentEachSayingWhy() {
        AppPerson person = new AppPerson("me", "e", List.of(new Mark("d", true, null), new Mark("c", true, null),
                opened("b", 3)), List.of("a"), List.of());

        AppListing.Rail rail = AppListing.rail(apps("a", "b", "c", "d", "e", "f"), person);

        assertThat(ids(rail)).containsExactly("e", "c", "d", "a", "b");
        assertThat(rail.items()).extracting(AppListing.Standing::place).containsExactly(AppListing.Place.FIRST,
                AppListing.Place.PINNED, AppListing.Place.PINNED, AppListing.Place.PINNED, AppListing.Place.RECENT);
    }

    @Test
    void thePinsStandInThePersonsOrderAndThoseWithoutOneFollowByName() {
        AppPerson person = new AppPerson("me", null, List.of(new Mark("a", true, null, false, 1), new Mark("d", true, null),
                new Mark("c", true, null, false, 0), new Mark("b", true, null)), List.of(), List.of());

        assertThat(ids(AppListing.rail(apps("a", "b", "c", "d"), person))).containsExactly("c", "a", "b", "d");
    }

    @Test
    void asManyRecentAppsStandAsThePersonChoseBesidesThoseAlreadyStanding() {
        List<Mark> marks = new ArrayList<>();
        marks.add(new Mark("app9", true, "2026-01-09T00:00:00Z"));
        for (int day = 1; day <= 8; day++) {
            marks.add(opened("app" + day, day));
        }
        List<AppSummary> openable = apps("app1", "app2", "app3", "app4", "app5", "app6", "app7", "app8", "app9");

        AppListing.Rail three = AppListing.rail(openable, new AppPerson("me", null, marks, List.of(), List.of(), 3));
        assertThat(ids(three)).as("the pinned app, opened last, takes no recent row").containsExactly("app9", "app8", "app7", "app6");
        assertThat(three.recentApps()).isEqualTo(3);
        assertThat(ids(AppListing.rail(openable, new AppPerson("me", null, marks, List.of(), List.of(), 0)))).containsExactly("app9");
        assertThat(AppListing.rail(openable, new AppPerson("me", null, marks, List.of(), List.of())).recentApps())
                .as("not chosen").isEqualTo(AppListing.RECENT_ON_RAIL);
    }

    @Test
    void anAppNobodyMarkedDoesNotStand() {
        assertThat(AppListing.rail(apps("a", "b"), new AppPerson("me", null, List.of(), List.of(), List.of())).items()).isEmpty();
        assertThat(AppListing.rail(apps("a", "b"), AppPerson.NONE).items()).isEmpty();
    }

    @Test
    void exactlyTheFiveMostRecentlyOpenedStandMostRecentFirst() {
        List<Mark> marks = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            marks.add(opened("app" + day, day));
        }
        AppPerson person = new AppPerson("me", null, marks, List.of(), List.of());

        List<String> rail = ids(AppListing.rail(apps("app1", "app2", "app3", "app4", "app5", "app6", "app7"), person));

        assertThat(AppListing.RECENT_ON_RAIL).isEqualTo(5);
        assertThat(rail).containsExactly("app7", "app6", "app5", "app4", "app3");
    }

    @Test
    void anAppThatIsStarredPinnedAndRecentStandsOnce() {
        AppPerson person = new AppPerson("me", "a", List.of(new Mark("a", true, "2026-01-02T00:00:00Z"), opened("b", 1)),
                List.of("a", "b"), List.of());

        assertThat(ids(AppListing.rail(apps("a", "b"), person))).containsExactly("a", "b");
    }

    @Test
    void anAppThePersonCannotOpenNeverStandsAndTakesNoPlaceOfAnotherOpenedApp() {
        List<Mark> marks = new ArrayList<>();
        marks.add(new Mark("gone1", true, "2026-01-30T00:00:00Z"));
        marks.add(opened("gone2", 29));
        for (int day = 1; day <= 5; day++) {
            marks.add(opened("app" + day, day));
        }
        AppPerson person = new AppPerson("gone3", "gone3", marks, List.of("gone4"), List.of());

        assertThat(ids(AppListing.rail(apps("app1", "app2", "app3", "app4", "app5"), person)))
                .containsExactly("app5", "app4", "app3", "app2", "app1");
    }

    @Test
    void theMarketPicksStayOnTheRailInTheOrderTheAgentGaveThem() {
        AppPerson person = new AppPerson("me", null, List.of(), List.of("c", "a"), List.of());

        assertThat(ids(AppListing.rail(apps("a", "b", "c"), person))).containsExactly("c", "a");
    }

    @Test
    void anAppOpenedWithoutATimeIsNotRecent() {
        AppPerson person = new AppPerson("me", null, List.of(new Mark("a", false, null)), List.of(), List.of());

        assertThat(AppListing.rail(apps("a"), person).items()).isEmpty();
    }

    @Test
    void aHiddenAppDoesNotStandAsARecentOneButAPinStillHoldsIt() {
        AppSummary recent = new AppSummary("a", "App a", null, null, "a".repeat(64), Map.of(), false, "other", "ALL", false, null);
        AppSummary pinned = new AppSummary("b", "App b", null, null, "a".repeat(64), Map.of(), false, "other", "ALL", false, null);
        AppPerson person = new AppPerson("me", null, List.of(new AppPerson.Mark("a", false, "2026-01-01T00:00:00Z", true),
                new AppPerson.Mark("b", true, "2026-01-02T00:00:00Z", true)), List.of(), List.of());

        assertThat(ids(AppListing.rail(List.of(recent, pinned), person))).containsExactly("b");
    }
}
