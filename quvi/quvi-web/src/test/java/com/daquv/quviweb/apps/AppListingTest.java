package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviweb.apps.AppListing.Group;
import com.daquv.quviweb.apps.AppListing.Listed;
import com.daquv.quviweb.apps.AppListing.Page;
import com.daquv.quviweb.apps.AppListing.Query;
import com.daquv.quviweb.apps.AppPerson.Folder;
import com.daquv.quviweb.apps.AppPerson.Mark;
import com.daquv.quviweb.apps.AppRegistryController.AppSummary;

/**
 * invariant — the list screen finds, orders and pages every app the person can open on the server: it searches by name,
 * orders by name, last opened or last changed, tells the person's own apps from shared, product and organization ones,
 * filters by the person's folders (ignoring ids of apps the person cannot open) and answers one page with the real total.
 * The person's own list holds neither an app they open only as an operator nor a shared app they hid; each of those is
 * found by asking for it, and no count of the own list includes them.
 *
 * Rule: QAP-C8
 */
class AppListingTest {

    private static final String HASH = "a".repeat(64);

    private static AppSummary product(String id, String name) {
        return new AppSummary(id, name, null, null, HASH, Map.of(), true);
    }

    private static AppSummary made(String id, String name, String madeBy, String changedAt) {
        return new AppSummary(id, name, null, null, HASH, Map.of(), false, madeBy, "PERSONAL", true, changedAt);
    }

    private static AppSummary organization(String id, String name) {
        return new AppSummary(id, name, null, null, HASH);
    }

    private static AppPerson person(List<Mark> marks, List<Folder> folders) {
        return new AppPerson("me", null, marks, List.of(), folders);
    }

    private static Query query(String q, String group, String folder, String order, Integer page, Integer size) {
        return Query.of(q, group, folder, order, page, size);
    }

    private static List<String> ids(Page page) {
        return page.items().stream().map(Listed::id).toList();
    }

    private static final List<AppSummary> APPS = List.of(
            made("m1", "Budget", "me", "2026-01-03T00:00:00Z"),
            made("m2", "alpha plan", "me", "2026-01-01T00:00:00Z"),
            made("s1", "Sales board", "other", "2026-01-05T00:00:00Z"),
            product("p1", "Hello"),
            organization("o1", "Org tracker"));

    @Test
    void aSearchMatchesPartOfTheNameWhateverTheCase() {
        assertThat(ids(AppListing.list(APPS, person(List.of(), List.of()), query("PLAN", null, null, null, null, null))))
                .containsExactly("m2");
        assertThat(ids(AppListing.list(APPS, person(List.of(), List.of()), query("  tRa  ", null, null, null, null, null))))
                .as("a padded query is trimmed").containsExactly("o1");
        assertThat(AppListing.list(APPS, person(List.of(), List.of()), query("   ", null, null, null, null, null)).total())
                .as("a blank query is no filter").isEqualTo(5);
        assertThat(AppListing.list(APPS, person(List.of(), List.of()), query("m1", null, null, null, null, null)).total())
                .as("the id is not searched").isZero();
    }

    @Test
    void theNameOrderIsCaseInsensitiveWithTheIdBreakingATie() {
        List<AppSummary> apps = List.of(organization("z", "beta"), organization("b", "Beta"), organization("a", "alpha"),
                organization("c", "Charlie"));

        assertThat(ids(AppListing.list(apps, AppPerson.NONE, query(null, null, null, "name", null, null))))
                .containsExactly("a", "b", "z", "c");
        assertThat(ids(AppListing.list(apps, AppPerson.NONE, query(null, null, null, null, null, null))))
                .as("name is the default order").containsExactly("a", "b", "z", "c");
    }

    @Test
    void theOpenedOrderPutsTheMostRecentFirstAndTheNeverOpenedLastByName() {
        AppPerson person = person(List.of(new Mark("m1", false, "2026-02-01T00:00:00Z"),
                new Mark("o1", false, "2026-03-01T00:00:00Z"), new Mark("s1", true, null)), List.of());

        Page page = AppListing.list(APPS, person, query(null, null, null, "opened", null, null));

        assertThat(ids(page)).containsExactly("o1", "m1", "m2", "p1", "s1");
        assertThat(page.items().get(0).openedAt()).isEqualTo("2026-03-01T00:00:00Z");
    }

    @Test
    void theChangedOrderPutsTheMostRecentFirstAndTheUnknownLastByName() {
        Page page = AppListing.list(APPS, AppPerson.NONE, query(null, null, null, "changed", null, null));

        assertThat(ids(page)).containsExactly("s1", "m1", "m2", "p1", "o1");
    }

    @Test
    void aChangeTimeThisServerCannotReadCountsAsUnknown() {
        List<AppSummary> apps = List.of(made("m1", "B", "me", "yesterday"), made("m2", "A", "me", "2026-01-01T00:00:00Z"));

        assertThat(ids(AppListing.list(apps, AppPerson.NONE, query(null, null, null, "changed", null, null))))
                .containsExactly("m2", "m1");
    }

    @Test
    void aPageHoldsItsSizeAndTheTotalIsAfterTheFiltersAndAPagePastTheEndIsEmptyWithTheRealTotal() {
        List<AppSummary> apps = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            apps.add(organization("o" + i, "App " + i));
        }

        Page second = AppListing.list(apps, AppPerson.NONE, query(null, null, null, null, 2, 2));
        Page past = AppListing.list(apps, AppPerson.NONE, query(null, null, null, null, 4, 2));
        Page filtered = AppListing.list(apps, AppPerson.NONE, query("app 4", null, null, null, 1, 2));

        assertThat(ids(second)).containsExactly("o3", "o4");
        assertThat(second.total()).isEqualTo(5);
        assertThat(second.page()).isEqualTo(2);
        assertThat(second.size()).isEqualTo(2);
        assertThat(past.items()).isEmpty();
        assertThat(past.total()).isEqualTo(5);
        assertThat(filtered.total()).isEqualTo(1);
    }

    @Test
    void aPageAndSizeOutOfRangeAreClampedAndTheDefaultSizeIs20() {
        assertThat(query(null, null, null, null, 0, 0)).extracting(Query::page, Query::size).containsExactly(1, 1);
        assertThat(query(null, null, null, null, -3, 5000)).extracting(Query::page, Query::size).containsExactly(1, 100);
        assertThat(query(null, null, null, null, null, null)).extracting(Query::page, Query::size).containsExactly(1, 20);
    }

    @Test
    void anOrderOrGroupItDoesNotKnowIsRefused() {
        assertThatThrownBy(() -> query(null, "everyone", null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> query(null, null, null, "newest", null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theGroupIsMineForTheAppsTheyMadeSharedForAnotherPersonsProductForTheShippedAndOrganizationForTheRest() {
        Page all = AppListing.list(APPS, person(List.of(), List.of()), query(null, null, null, null, null, null));

        assertThat(all.items()).extracting(Listed::id, Listed::group).containsExactly(
                tuple("m2", Group.MINE), tuple("m1", Group.MINE),
                tuple("p1", Group.PRODUCT), tuple("o1", Group.ORGANIZATION), tuple("s1", Group.SHARED));
        assertThat(ids(AppListing.list(APPS, person(List.of(), List.of()), query(null, "mine", null, null, null, null))))
                .containsExactly("m2", "m1");
        assertThat(ids(AppListing.list(APPS, person(List.of(), List.of()), query(null, "shared", null, null, null, null))))
                .containsExactly("s1");
        assertThat(ids(AppListing.list(APPS, person(List.of(), List.of()), query(null, "product", null, null, null, null))))
                .containsExactly("p1");
        assertThat(ids(AppListing.list(APPS, person(List.of(), List.of()), query(null, "organization", null, null, null, null))))
                .containsExactly("o1");
    }

    @Test
    void anAppMadeByAPersonIsNeverMineWhenTheAgentDidNotSayWhoThePersonIs() {
        Page page = AppListing.list(APPS, AppPerson.NONE, query(null, null, null, null, null, null));

        assertThat(page.counts().mine()).isZero();
        assertThat(page.counts().shared()).isEqualTo(3);
    }

    @Test
    void eachGroupsCountIsWhatPickingItWouldHoldUnderTheSearchAndTheFolder() {
        AppPerson person = person(List.of(), List.of(new Folder("f1", "Work", List.of("m1", "s1"))));

        assertThat(AppListing.list(APPS, person, query(null, null, null, null, null, null)).counts())
                .isEqualTo(new AppListing.Counts(5, 2, 1, 1, 1, 0, 0));
        // "a" is in alpha plan, Sales board and Org tracker
        assertThat(AppListing.list(APPS, person, query("a", null, null, null, null, null)).counts())
                .isEqualTo(new AppListing.Counts(3, 1, 1, 0, 1, 0, 0));
        assertThat(AppListing.list(APPS, person, query(null, null, "f1", null, null, null)).counts())
                .isEqualTo(new AppListing.Counts(2, 1, 1, 0, 0, 0, 0));

        for (Group group : Group.values()) {
            Page picked = AppListing.list(APPS, person, query("a", group.wire(), null, null, null, null));
            assertThat(picked.counts()).as("the group picked changes no count").isEqualTo(new AppListing.Counts(3, 1, 1, 0, 1, 0, 0));
            assertThat(picked.total()).isEqualTo(switch (group) {
                case MINE -> picked.counts().mine();
                case SHARED -> picked.counts().shared();
                case PRODUCT -> picked.counts().product();
                case ORGANIZATION -> picked.counts().organization();
                case MANAGED -> picked.counts().managed();
            });
        }
    }

    @Test
    void aSearchNothingMatchesStillSaysHowManyAppsThePersonCanOpen() {
        Page page = AppListing.list(APPS, person(List.of(), List.of()), query("no such app", "mine", null, null, null, null));

        assertThat(page.counts()).isEqualTo(new AppListing.Counts(0, 0, 0, 0, 0, 0, 0));
        assertThat(page.openable()).isEqualTo(5);
    }

    @Test
    void aFolderFilterHoldsTheAppsInThatFolderAndNoneHoldsTheAppsInNoFolder() {
        AppPerson person = person(List.of(), List.of(new Folder("f1", "Work", List.of("m1", "s1")),
                new Folder("f2", "Other", List.of("p1"))));

        assertThat(ids(AppListing.list(APPS, person, query(null, null, "f1", null, null, null)))).containsExactly("m1", "s1");
        assertThat(ids(AppListing.list(APPS, person, query(null, null, "none", null, null, null)))).containsExactly("m2", "o1");
        assertThat(ids(AppListing.list(APPS, person, query(null, null, "missing", null, null, null)))).isEmpty();
        assertThat(AppListing.list(APPS, person, query(null, null, null, null, null, null)).items())
                .extracting(Listed::id, Listed::folderId)
                .contains(tuple("m1", "f1"), tuple("p1", "f2"),
                        tuple("o1", null));
    }

    @Test
    void anAppIdInAFolderThatNamesNoAppThePersonCanOpenIsIgnoredAndKeptAsWritten() {
        AppPerson person = person(List.of(), List.of(new Folder("f1", "Work", List.of("gone", "m1"))));

        Page page = AppListing.list(APPS, person, query(null, null, "f1", null, null, null));

        assertThat(ids(page)).containsExactly("m1");
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.folders()).extracting(Folder::appIds).containsExactly(List.of("gone", "m1"));
    }

    @Test
    void anAppInTwoFoldersStandsInTheFirstOnly() {
        AppPerson person = person(List.of(), List.of(new Folder("f1", "A", List.of("m1")), new Folder("f2", "B", List.of("m1"))));

        assertThat(AppListing.list(APPS, person, query(null, null, "f2", null, null, null)).items()).isEmpty();
        assertThat(ids(AppListing.list(APPS, person, query(null, null, "f1", null, null, null)))).containsExactly("m1");
    }

    @Test
    void anAppCarriesTheStarPinAndOpenedTimeOfThePerson() {
        AppPerson person = new AppPerson("me", "m1", List.of(new Mark("m1", true, "2026-02-01T00:00:00Z")), List.of(), List.of());

        Listed m1 = AppListing.one(APPS, person, "m1").orElseThrow();
        Listed m2 = AppListing.one(APPS, person, "m2").orElseThrow();

        assertThat(m1.starred()).isTrue();
        assertThat(m1.pinned()).isTrue();
        assertThat(m1.openedAt()).isEqualTo("2026-02-01T00:00:00Z");
        assertThat(m2.starred()).isFalse();
        assertThat(m2.pinned()).isFalse();
        assertThat(m2.openedAt()).isNull();
        assertThat(AppListing.one(APPS, person, "gone")).isEmpty();
    }

    private static AppSummary byRole(String id, String name) {
        return new AppSummary(id, name, null, null, HASH, Map.of(), List.of(), false, "other", "PERSONAL", true, true, null, null);
    }

    @Test
    void anAppOpenedOnlyAsAnOperatorIsNotSharedAndStandsOnlyWhereItIsAskedFor() {
        List<AppSummary> apps = new ArrayList<>(APPS);
        apps.add(byRole("x1", "Another's notes"));
        AppPerson person = person(List.of(), List.of(new Folder("f1", "Work", List.of("x1", "m1"))));

        Page own = AppListing.list(apps, person, query(null, null, null, null, null, null));
        Page managed = AppListing.list(apps, person, query(null, "managed", null, null, null, null));

        assertThat(ids(own)).containsExactly("m2", "m1", "p1", "o1", "s1");
        assertThat(own.counts()).isEqualTo(new AppListing.Counts(5, 2, 1, 1, 1, 1, 0));
        assertThat(ids(AppListing.list(apps, person, query(null, "shared", null, null, null, null)))).containsExactly("s1");
        assertThat(ids(managed)).containsExactly("x1");
        assertThat(own.whole()).isEqualTo(new AppListing.Whole(5, 1, 0, List.of("x1")));
        assertThat(AppListing.list(apps, person, query("no such app", null, null, null, null, null)).whole())
                .as("a search changes nothing of the whole").isEqualTo(own.whole());
        assertThat(AppListing.one(apps, person, "x1")).as("it still opens by its address").isPresent();
    }

    @Test
    void aHiddenSharedAppLeavesTheOwnListUntilItIsShownAgain() {
        AppPerson person = person(List.of(new Mark("s1", false, null, true)), List.of());

        Page own = AppListing.list(APPS, person, query(null, null, null, null, null, null));
        Page hidden = AppListing.list(APPS, person, query(null, "hidden", null, null, null, null));

        assertThat(ids(own)).containsExactly("m2", "m1", "p1", "o1");
        assertThat(own.counts()).isEqualTo(new AppListing.Counts(4, 2, 0, 1, 1, 0, 1));
        assertThat(ids(AppListing.list(APPS, person, query(null, "shared", null, null, null, null)))).isEmpty();
        assertThat(ids(hidden)).containsExactly("s1");
        assertThat(hidden.total()).isEqualTo(1);
    }

    @Test
    void onlyASharedAppCanBeHidden() {
        AppPerson person = person(List.of(new Mark("m1", false, null, true), new Mark("o1", false, null, true)), List.of());

        assertThat(AppListing.list(APPS, person, query(null, null, null, null, null, null)).total()).isEqualTo(5);
    }
}
