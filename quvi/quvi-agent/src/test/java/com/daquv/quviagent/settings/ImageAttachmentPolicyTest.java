package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * Purpose: invariant — whether an image reaches a model follows the floor of image attachments in the person's Universe by the
 * person's roles: open to everyone until an operator closes it, each level admits the people it names and everyone above, a
 * person held by a Custom Role alone counts as holding a role, and a deployment that closed image attachment closes it for
 * everyone whatever the floor says; a person who cannot be read, or has no usable account, is closed.
 *
 * Rule: SBX-I9, CW-I20
 */
@SpringBootTest
class ImageAttachmentPolicyTest {

    private static final long UNIVERSE = 7L;
    private static final String[] PEOPLE = {"plain", "editor", "uadmin", "sysadmin", "custom"};

    @Autowired
    private ChatSurfaceFloors settings;
    @Autowired
    private ImageAttachmentPolicy policy;
    @Autowired
    private Accounts accounts;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        TestPermissions.clear(jdbc);
        jdbc.update("DELETE FROM quring_deployment_setting");
        TestPermissions.account(jdbc, "plain");
        TestPermissions.role(jdbc, "editor", "SL_EDITOR");
        TestPermissions.role(jdbc, "uadmin", "UNIVERSE_ADMIN");
        TestPermissions.role(jdbc, "sysadmin", "SYSTEM_ADMIN");
        TestPermissions.grant(jdbc, "custom", "permissions.read");
        GroupRows.clear(jdbc);
        for (String person : PEOPLE) {
            GroupRows.reach(jdbc, person, UNIVERSE);
        }
    }

    @Test
    void openToEveryoneUntilAnOperatorClosesItAndNobodyUnknownIsLetIn() {
        assertThat(floor()).isEqualTo(ChatUiFloor.EVERYONE);
        for (String person : PEOPLE) {
            assertThat(policy.admits(person, UNIVERSE)).as(person).isTrue();
        }
        assertThat(policy.admits("nobody-by-that-name", UNIVERSE)).as("an account that does not exist").isFalse();
        assertThat(policy.admits(null, UNIVERSE)).isFalse();
    }

    @Test
    void eachFloorAdmitsThePeopleItNamesAndTheOnesAboveIt() {
        settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "ANY_ROLE");
        assertThat(admitted()).containsExactly("custom", "editor", "sysadmin", "uadmin");

        settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "UNIVERSE_ADMIN");
        assertThat(admitted()).containsExactly("sysadmin", "uadmin");

        settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "SYSTEM_ADMIN");
        assertThat(admitted()).containsExactly("sysadmin");

        settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "NONE");
        assertThat(admitted()).isEmpty();

        settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "everyone");
        assertThat(admitted()).containsExactly("custom", "editor", "plain", "sysadmin", "uadmin");
    }

    @Test
    void aDeploymentThatClosedImageAttachmentClosesItForEveryoneWhateverTheFloor() {
        ImageAttachmentPolicy closed = new ImageAttachmentPolicy(false, settings, accounts);

        assertThat(floor()).isEqualTo(ChatUiFloor.EVERYONE);
        assertThat(closed.admits("sysadmin", UNIVERSE)).isFalse();
        assertThat(closed.deploymentOpen()).isFalse();
    }

    @Test
    void anUnknownFloorNameIsRefusedAndNothingChanges() {
        settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "SYSTEM_ADMIN");

        assertThatThrownBy(() -> settings.change("root", UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "admins"))
                .isInstanceOf(SettingRejectedException.class);
        assertThat(floor()).isEqualTo(ChatUiFloor.SYSTEM_ADMIN);
    }

    private List<String> admitted() {
        return Stream.of(PEOPLE).filter(p -> policy.admits(p, UNIVERSE)).sorted().toList();
    }

    private ChatUiFloor floor() {
        return settings.floor(UNIVERSE, ChatSurface.IMAGE_ATTACHMENT);
    }
}
