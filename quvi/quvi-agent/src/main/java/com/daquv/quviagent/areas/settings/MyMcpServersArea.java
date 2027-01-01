package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.PersonalServers;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.mcpregistry.PersonalMcpServers;
import com.daquv.quviagent.mcpregistry.PersonalMcpServers.Mine;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/**
 * 그 사람이 자기 대화에만 쓰려고 스스로 등록하는 MCP Server — 화면은 없고 대화로만 한다. 누구나 자기 것만이다: 사람은 이 턴을 연 계정이고 다른
 * 사람을 가리키는 인자가 없다. 키는 확인 카드의 입력칸에만 있고 어느 읽기에도 없다.
 */
@Component
class MyMcpServersArea implements SettingArea {

    private static final String ADDRESS = "address";
    private static final String KEY = "key";

    private final Accounts accounts;
    private final PersonalMcpServers servers;

    MyMcpServersArea(Accounts accounts, PersonalMcpServers servers) {
        this.accounts = accounts;
        this.servers = servers;
    }

    @Override
    public String name() {
        return "my-mcp-servers";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "MCP Servers the signed-in person registers for themselves, with no administrator: attached only to turns they "
                + "send in conversations they made, never to apps or to other people's turns. The id is a name they choose; "
                + "its tools stand as my_<name>__<tool>. Op add with the address; a server that signs people in answers with "
                + "connectUrl - give the person the whole link; any other takes a key typed into the card. GitHub's own "
                + "server is https://api.githubcopilot.com/mcp/ and takes a personal access token as the key, made at "
                + "https://github.com/settings/personal-access-tokens/new. Op set replaces the key, op test returns a new "
                + "connectUrl, op delete removes the server with its key or connection. Tools appear from the next turn";
    }

    @Override
    public String screen() {
        return "MCP Servers, my own";
    }

    @Override
    public boolean mayRead(String person) {
        return accounts.usable(person).isPresent();
    }

    // 닫혀 있어도 지울 수는 있어야 한다 — 더하는 것은 plan 이 막는다.
    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "set", "delete", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(ADDRESS, "string", "add: the server's one https address"),
                SettingField.secret(KEY, "add, for a server that takes a key, and set: the person's own key or token, sent as "
                        + "a bearer token. Leave it out of add when the server signs people in or asks for nothing"));
    }

    @Override
    public Object read(String person) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Mine s : servers.list(person)) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("server", s.name());
            one.put("address", s.address().toString());
            one.put("signIn", switch (s.signIn()) {
                case OAUTH -> "account";
                case PERSONAL_KEY -> "key";
                case NONE -> "none";
                default -> "unknown";
            });
            one.put("connected", s.connected());
            if (s.closed() != null) {
                one.put("closed", s.closed());
            }
            if (s.account() != null) {
                one.put("account", s.account());
            }
            one.put("registeredAt", s.registeredAt().toString());
            one.put("updatedAt", s.updatedAt().toString());
            out.add(one);
        }
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("servers", out);
        servers.closedBecause(person).ifPresent(why -> all.put("closed", why));
        return all;
    }

    @Override
    public Object test(String person, SettingEdit edit) {
        try {
            return connecting(servers.connectUrl(person, id(edit)));
        } catch (PersonalMcpServers.Refused e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String name = id(edit);
        if ("add".equals(edit.op())) {
            return planned(person, edit, name);
        }
        Mine mine = servers.find(person, name).orElseThrow(() -> SettingRefusal.precondition(
                "You have no MCP Server of your own named " + name + ". Nothing was written."));
        if ("delete".equals(edit.op())) {
            return new SettingPlan(mine.name(), List.of(change("mcpServer", mine.address(),
                    CardValue.word("deleted"))), null,
                    Words.say("card.warning.my-mcp-servers.delete"));
        }
        servers.closedBecause(person).ifPresent(why -> {
            throw SettingRefusal.precondition(why + ". Nothing was written.");
        });
        if (mine.signIn() != McpAuthMode.PERSONAL_KEY) {
            throw SettingRefusal.invalid(mine.name() + " takes no key");
        }
        if (!SettingEdit.isSecretMarker(edit.value(KEY))) {
            throw SettingRefusal.missing("'key' is required: pass {\"secret\": true} and the person types it into the card");
        }
        return SettingPlan.of(mine.name() + " (" + mine.address() + ")",
                List.of(change(KEY, CardValue.word("stored"), edit.secretFrom(KEY))));
    }

    private SettingPlan planned(String person, SettingEdit edit, String name) {
        if (edit.text(ADDRESS) == null) {
            throw SettingRefusal.missing("'address' is required");
        }
        URI address;
        try {
            address = servers.admissible(person, name, edit.text(ADDRESS));
        } catch (PersonalMcpServers.Refused e) {
            throw SettingRefusal.invalid(e.getMessage() + ". Nothing was written.");
        }
        if (edit.value(KEY) != null && !SettingEdit.isSecretMarker(edit.value(KEY))) {
            throw SettingRefusal.invalid("'key' is {\"secret\": true}; the person types it into the card");
        }
        List<ConfirmCard.Change> changes = new ArrayList<>();
        changes.add(change(ADDRESS, null, address));
        if (edit.value(KEY) != null) {
            changes.add(change(KEY, null, edit.secretFrom(KEY)));
        }
        return new SettingPlan(full(name), changes, Words.say("card.effect.my-mcp-servers.add"),
                Words.say("card.warning.my-mcp-servers.add", "host", address.getHost()));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String name = id(edit);
        try {
            if ("delete".equals(edit.op())) {
                return servers.remove(person, person, name) ? "deleted" : "was not registered";
            }
            boolean typed = secrets.has(KEY);
            if (edit.value(KEY) != null && !typed) {
                throw SettingRefusal.precondition("the key input of the card was empty. Nothing was written.");
            }
            if ("set".equals(edit.op())) {
                servers.replaceKey(person, name, secrets.get(KEY));
                return "saved";
            }
            Optional<String> connect = servers.register(person, name, edit.text(ADDRESS), typed ? secrets.get(KEY) : null);
            return connect.<Object>map(MyMcpServersArea::connecting).orElseGet(() -> "registered as " + full(name)
                    + "; its tools are there from the next turn");
        } catch (PersonalMcpServers.Refused e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }

    private static Map<String, Object> connecting(String url) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("connectUrl", url);
        out.put("opensOnceWithinMinutes", McpOAuthService.CONSENT_TICKET_TTL_MIN);
        out.put("next", "Give the person the whole link. The server is attached from the turn after they finish there.");
        return out;
    }

    private static String full(String name) {
        return name.startsWith(PersonalServers.PREFIX) ? name : PersonalServers.PREFIX + name;
    }

    private static String id(SettingEdit edit) {
        if (edit.id() == null || edit.id().isBlank()) {
            throw SettingRefusal.missing("'id' (a name for the server) is required");
        }
        return edit.id().strip();
    }
}
