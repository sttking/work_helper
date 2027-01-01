package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PersonAliasSetting;
import com.daquv.quviagent.support.PersonTags;

/**
 * invariant — a tag names one account: whichever alias was written, the same id stands in the words; an alias that could be
 * two people, code, a mail address or a path is left as written; and an account that cannot be used is neither found nor
 * tagged.
 *
 * Rule: MSG-I24
 */
class PersonTagsNameOneAccountTest {

    private static final String KIM = "[@김가람](person:garam@acme.example \"code_login: garam-dev\")";

    private final Accounts accounts = mock(Accounts.class);
    private final KeptAttributes attributes = mock(KeptAttributes.class);
    private final PersonAliasSetting setting = mock(PersonAliasSetting.class);
    private final PersonDirectory directory = new PersonDirectory(accounts, attributes, setting, mock(AuditLog.class),
            mock(Memberships.class));
    private final Map<String, String> names = new LinkedHashMap<>();

    @BeforeEach
    void people() {
        names.put("garam@acme.example", "김가람");
        names.put("sol@acme.example", "이솔");
        names.put("sol2@acme.example", "이솔");
        names.put("john@acme.example", "John");
        names.put("smith@acme.example", "John Smith");
        when(accounts.usableNames()).thenReturn(names);
        when(setting.attributes()).thenReturn(List.of("code_login"));
        when(attributes.named(List.of("code_login"))).thenReturn(Map.of("garam@acme.example", List.of(
                new KeptAttributes.Kept("code_login", List.of("garam-dev"), false, AttributeSource.ADMIN))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"김가람", "garam", "GARAM@acme.example", "garam-dev", "Garam-Dev"})
    void everyAliasOfAPersonBecomesTheSameTag(String alias) {
        assertThat(tagged("안녕 @" + alias + ", 봐 줘")).isEqualTo("안녕 " + KIM + ", 봐 줘");
        assertThat(directory.find(alias, null, 8)).first().extracting(PersonDirectory.Known::id)
                .isEqualTo("garam@acme.example");
    }

    @Test
    void aParticleMayFollowALatinAliasButNotRunOnFromAKoreanName() {
        assertThat(tagged("@garam-dev에게")).isEqualTo(KIM + "에게");
        assertThat(tagged("@garam  a\n@garam\nb")).as("what follows an alias stays").isEqualTo(KIM + "  a\n" + KIM + "\nb");
        assertThat(tagged("@김가람솔")).isEqualTo("@김가람솔");
        assertThat(tagged("(@garam).")).isEqualTo("(" + KIM + ").");
    }

    @Test
    void anAliasOfTwoPeopleIsLeftAsWritten_whileAPickedTagKeepsItsOwn() {
        assertThat(tagged("@이솔")).isEqualTo("@이솔");
        assertThat(tagged("[@이솔](person:sol2@acme.example)")).isEqualTo("[@이솔](person:sol2@acme.example)");
        assertThat(tagged("@John Smith and @John")).isEqualTo(
                "[@John Smith](person:smith@acme.example) and [@John](person:john@acme.example)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"mail garam@garam now", "`@garam`", "```\n@garam\n```", "@garam/pkg", "https://x.example/@garam",
            "@garam.kim", "@garam_x", "@garam-devs", "@nobody"})
    void whatOnlyLooksLikeATagIsLeftAsWritten(String text) {
        assertThat(tagged(text)).isEqualTo(text);
    }

    @Test
    void theNameOfTheAgentIsTheAgents() {
        assertThat(directory.tagged("@garam hi", "sol@acme.example", List.of("Garam"))).isEqualTo("@garam hi");
    }

    @ParameterizedTest
    @ValueSource(strings = {"@Garam AI hi", "@garam ai", "@Garam AI에게", "@Garam AI.hi", "@Garam AI/hi"})
    void aPersonCalledByTheFirstWordOfTheAgentsNameIsNotTagged(String text) {
        assertThat(directory.tagged(text, "sol@acme.example", List.of("Garam AI"))).isEqualTo(text);
    }

    @Test
    void besideAnAgentOfSeveralWordsThePersonIsStillTagged() {
        assertThat(directory.tagged("@Garam AI ask @garam, @garam aid", "sol@acme.example", List.of("Garam AI")))
                .isEqualTo("@Garam AI ask " + KIM + ", " + KIM + " aid");
    }

    @Test
    void aTagFollowsTheAccountsNameAndIsWordsOnceTheAccountIsGone() {
        assertThat(tagged(tagged("@garam"))).as("said twice").isEqualTo(KIM);
        names.put("garam@acme.example", "김새이름");
        assertThat(tagged(KIM)).startsWith("[@김새이름](person:garam@acme.example");
        names.remove("garam@acme.example");
        assertThat(tagged(KIM)).isEqualTo("@김가람");
        assertThat(directory.find("garam", null, 8)).isEmpty();
    }

    @Test
    void anIdOrANameThatWouldBreakTheTagStillNamesItsAccount() {
        names.put("odd (1) \"id\"한", "A]B[\nC");
        String tag = tagged("[@x](person:odd%20%281%29%20%22id%22%ED%95%9C)");
        assertThat(PersonTags.names(tag, "odd (1) \"id\"한")).isTrue();
        assertThat(PersonTags.plain(tag)).isEqualTo("@A B C");
        assertThat(tagged(tag)).isEqualTo(tag);
        assertThat(PersonTags.names(KIM, "garam@acme")).as("the start of another id").isFalse();
    }

    @Test
    void theExactAliasComesFirstAndNothingIsAnAliasUntilTheDeploymentSaysSo() {
        assertThat(directory.find("john", null, 8)).extracting(PersonDirectory.Known::name)
                .containsExactly("John", "John Smith");
        when(setting.attributes()).thenReturn(List.of());
        assertThat(directory.find("garam-dev", null, 8)).isEmpty();
    }

    @Test
    void onlyAnAccessAdminChoosesTheAliases() {
        when(accounts.usable("root")).thenReturn(Optional.of(new Account("root", "root", Set.of(Role.SYSTEM_ADMIN), List.of(),
                null, List.of(), Map.of())));
        assertThatThrownBy(() -> directory.changeAliasAttributes("root", List.of("salary")))
                .isInstanceOf(GroupRejected.class);
        verify(setting, never()).change(any(), any());
    }

    private String tagged(String text) {
        return directory.tagged(text, "sol@acme.example", List.of());
    }
}
