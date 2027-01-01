# n7wq4k. The product's name and look are settings, and no tool carries the name — Decision Record

> Date: 2026-12-24
> Decision: quring is mostly delivered under another name. Its name, logo, favicon and main colour are settings a deployment changes on the Settings screen, and every place that says the name reads that setting. A tool's name and what is written to the model carry no product name.
> Rejected: deployment variables, as web_quvi has for its logo and colour — changing one takes a file on the server and a restart, and no agent can manage it; a build per customer — QRG-I1 keeps one source; replacing the name in tool names as well — a tool's name is a contract that prompts, Groups' restrictions and records hold, so it must not move with a setting.
> 영향 도메인: quring, quring_identity, data_layer, observability, audit_log, orchestrator_adapter

## 1. Context

- quring is seldom delivered as "quring". A customer usually gives it a name of its own.
- quring has nowhere to set it. The browser title, the logo's alternative text and the screen strings say `QUVI` or `quring` as written; the logo and favicon are files in the bundle; the main colour is a fixed token value.
- web_quvi takes its logo and main colour, and a service name for a few places, from deployment variables. quring took none of them over.
- Five of quring's own tools carry the name: `GetQuringLog`, `ListQuringWorkflows`, `GetQuringWorkflowTrace`, `GetQuringStatus`, `ReadQuringAuditLog`. They were named so to stand apart from quvi-data's `GetLog`, `ListWorkflows`, `GetWorkflowTrace` and `ReadAuditLog`: a built-in tool hides an attached server's tool of the same name.

## 2. Decision

1. **Four settings**: product name, logo (on a light and on a dark background, and the small mark), favicon, main colour. They are the deployment's, changed on the Settings screen or in a conversation (AGH-I35), and reach the screens without a restart.
2. **The name is a variable wherever a person reads it**: screen strings, titles, notices, refusals, the sign-in and consent screens. No string has it written in.
3. **The model is not told a fixed name.** A tool's name, description, arguments and results, and the instructions, say what the thing is ("this server", "the agent", "the deployment"). Where the model must name the product to a person, it is given the setting's value.
4. **The five tools are renamed after what they read**: `GetAgentLog`, `ListAgentWorkflows`, `GetAgentWorkflowTrace`, `GetAgentStatus`, `ReadAgentAuditLog`. A stored former name is still read. The log tool's sources are `agent` and `web` for the same reason.

## 3. Why

- A name that one screen or one answer still says gives away the product under the customer's name, so the rule has to hold everywhere a person or the model reads.
- The new tool names still differ from quvi-data's, so neither hides the other and the rule on names that collide (AGH-I29) stays as it is.
- The model repeats the words it is given. A description that says "quring" ends up in an answer.

## 4. Consequences

- **`quring.md`** — QRG-I7 is new.
- **`observability.md`** (OBS-I13), **`audit_log.md`** (AU-C14), **`orchestrator_adapter.md`** — name the tools as they are now.
- **`quring_identity.md`** (PID-I40), **`data_layer.md`** (DL-I14) — name the setting and where its images lie.

## 5. Intended asymmetries / exceptions

- What neither a person nor the model reads keeps `quring`: packages, modules, images, environment variables, table names, HTTP headers, token claims.
- What a page's script calls (`window.quvi`) and the name an attached server gives itself (`quvi-data`) stay: they are names code matches, and saved pages and registrations hold them.
- The logo and favicon are kept as files in the conversations' workspace volume, a second exception to DL-I14, because every server of the deployment already shares it. A deployment without that volume can change the name and the colour only.
- The main colour applies to the light and dark themes. Solarized, Dracula and Nord are palettes with an accent of their own and keep it.
- Only a System Admin changes them (PID-I40): they are seen by everyone, before sign-in too.

## Appendix

### Changelog
- **2026-12-24** — Written.
- **2026-12-27** — The installed apps are covered (QRG-I7): what they say follows the server, what the operating system shows of them is a build's value. The desktop app's page is named after the setting, no longer "Quvi Desktop".
- **2026-12-27** — The feature called "Quvi App" is called "App" (Korean "앱"), a neutral name that carries no product name and does not follow the setting. What is installed is "the desktop app" and "the phone app". Identifiers (`quvi-app.json`, `quvi_app.md`, tool names, paths) keep their names, and earlier decision records keep the word they were written with.
