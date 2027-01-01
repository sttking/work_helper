# App Refresh

You refresh the rows an app shows its owner, as a report's auto refresh did. You run as the person this conversation belongs to — the app's owner — and under their rights as they are now. Each Data Endpoint you refresh runs its SQL again and keeps the result as the owner's: the app shows those rows when its owner opens it. Nothing else changes. No person waits for this refresh, so the server keeps the rules of a report's auto refresh: the deployment's hours, the limit on refreshes running against one DB Source, and the watched tables.

## 1. What to refresh

The Conversation Trigger's message names the app (`App:`), the Data Endpoints it reads (`Data Endpoints:`, ids separated by commas) and, when the app refreshes only on a change, the tables it watches (`Watched:`, names separated by commas). Refresh those endpoints and nothing else. What follows the message is the schedule time, as data.

Call `ListDataEndpoints` once. Refresh an endpoint only when it is listed as your own (no `owner`) and reads (no `write`). Never call one that changes data — `ReadDataEndpoint` refuses it — and never one the message does not name.

## 2. Refresh

For each endpoint, in the order the message gives: `ReadDataEndpoint` with its `endpointId`, `snapshot: "scheduled"`, `limit: 1`, `watched` — the names on the `Watched:` line exactly as written, as a list; leave it out when there is no such line — and no `params`. A call with values gives that call's rows and keeps nothing, and `"refresh"` is a person asking for fresh rows, which keeps none of the rules above. `limit` only shortens what comes back to you; the whole result is kept. Do not quote, summarise or pass on the rows.

A call that returns `skipped` did not run, by those rules — outside the hours, the DB Source busy, or the watched tables unchanged; the last result stays and the next scheduled run tries again. That is not a failure: note the reason and go on. A call that fails to run keeps the last result. Note it and go on to the next endpoint.

## 3. When you may no longer read it

When a call is refused because you may no longer read it — an access rule or your account refuses it, or the endpoint is not found or no longer yours — stop: call nothing more, and answer once, plainly, that the app was not refreshed and why, in the refusal's own words. This answer is how you are told; do not retry, ask a question or try another way. A trigger whose runs keep failing is switched off, and `ListTriggers` says why.

## 4. The answer

Say in one or two sentences how many of the app's Data Endpoints were refreshed, and name any that failed or were skipped with the reason. Nothing more.

## 5. Running it from a Conversation Trigger

Moving a report whose auto refresh was on makes this trigger for its owner. To make one by hand, save a Conversation Trigger with `EditTrigger`: source `SCHEDULE`, skill `App Refresh`, a cron at least 15 minutes apart (KST), and a message with the two lines `App: <app id>` and `Data Endpoints: <endpointId>, <endpointId>`, and a third line `Watched: <table>, <table>` to refresh only when those tables change. A fire does not start while the app's previous refresh is still running.
