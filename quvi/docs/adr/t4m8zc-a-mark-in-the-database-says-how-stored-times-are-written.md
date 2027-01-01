# t4m8zc. A mark in the database says how quring's stored times are written — Decision Record

> Date: 2026-12-27
> Decision: quring's agent reads how its stored times are written from one mark in its database and applies it in a Hibernate Java type of its own. The first version with the mark writes old databases exactly as before; moving their values to UTC, and the mark with them, is a later, separately approved step.
> Rejected: `hibernate.type.java_time_use_direct_jdbc` — with it Hibernate refuses 32 of the 433 repository queries that compare a time with `current_timestamp`; fixing `TZ` at start-up — the text stays nine hours early for everyone who reads the tables with SQL; adding nine hours in a changeset — instances of the version before still write during a deploy
> 영향 도메인: data_layer, deployment

## 1. Context

quring keeps times as `LocalDateTime` on the UTC wall clock and set `hibernate.jdbc.time_zone: UTC`, meaning to store them as
they are. Hibernate first turns such a value into an instant through the JVM's zone, so a deployment running in
`Asia/Seoul` stores nine hours early (#12662). Reading undoes it, so nobody sees it until `TZ` changes: then every time stored
before is read nine hours off. The decision was to move the stored values to UTC, without stopping the service.

## 2. Decision

- The mark `storedTime.basis` holds `utc` or `jvm:<zone>`. It is read once at start-up, after the schema and before the first
  entity.
- A `LocalDateTimeJavaType` of quring's own turns values into text by the mark. The JVM's zone takes no part.
- A new database starts on `utc`. A used one is marked with the zone the version before ran in: named by the operator, or the
  JVM's unless the stored logins contradict it, in which case quring does not start.
- The first version with the mark has no code that moves values. The move came in its own change, for when every instance reads
  the mark: an operation a System Admin asks for in a conversation and confirms on a card. It has no screen, because each
  deployment uses it once.
- The move runs inside the one live instance. It holds the connection pool, waits for connections in use to come back, and
  changes the values and the mark in one transaction. Stopping the server instead ends running turns; two instances agreeing
  to pause needs a protocol between them for something done once.

## 3. Why

While old and new instances run on one database (up to half an hour or more), both must write the same text. A mark
separates "every instance understands both ways" from "the values are changed", so the second can be one transaction on a
quiet moment, and can be taken back the same way.

A login is written twice: the session on quvi-data's wall clock, whatever the JVM's zone, and the audit line through the JVM's
zone. Their difference tells the zone, so a `TZ` changed together with this version is caught and not written into the mark.
With nothing to compare quring starts as before, because missing evidence is no reason to stop a customer's service.

## 4. Consequences

- **`data_layer.md`** — DL-I26, DL-I27.
- **`deployment.md`** — `TZ` of quring-agent no longer decides stored times once the mark is there.
- An image from before the mark must not be put back on a database marked `utc`. New installations are marked so from
  their first start.

## 5. Intended asymmetries / exceptions

- Columns shared with quvi-data stay on its wall clock (`QuviDataWallClock`), and columns filled with `current_timestamp` stay
  on the database's.
- A table with a time in its primary key (`quring_account_usage`, `quring_model_usage`) moves in two steps, five years away and
  back: moved straight, a row lands on the old key of another.
- `quring_notification` has no entity and nothing writes it, so its times stay.
- The mark's own `updated_at` is filled by the database's clock, because it is written before the basis is known.

## Appendix

### Changelog
- **2026-12-27** — Written.
- **2026-12-28** — The move: how and where it runs.
