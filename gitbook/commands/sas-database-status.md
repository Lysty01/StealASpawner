---
description: Show the state of the database connection, the connection pool and the migrations.
---

# /sas database status

🔴 **Admin** — ✅ **Available** since `0.1.0-SNAPSHOT` (phase 1.3)

Shows the state of the database service: availability, MariaDB version, schema version, connection pool, pending SQL operations and the last availability check. It only reads diagnostics already in memory: it never runs SQL and never slows the server down.

## Syntax

```
/sas database status
```

```
/stealaspawner database status
```

## Arguments

| Argument | Required | Description |
|---|---|---|
| `status` | Yes | The only `database` sub-command. Any other value shows the *invalid syntax* message. |

## Details

| | |
|---|---|
| **Aliases** | `/sas` is an alias of `/stealaspawner` |
| **Permission** | `stealaspawner.admin.database.status` |
| **Default** | `op` — operators only |
| **Who can run it** | Players with the permission, and the console |
| **Conditions** | The plugin is enabled. Works in every database state, including `DISABLED`. |
| **Cooldown** | None |
| **Tab completion** | `database` then `status`, only for senders who have the permission |

## Examples

Console:

```
sas database status
```

Output with a working database:

```
[StealASpawner] Database status
[StealASpawner] State: READY - available
[StealASpawner] MariaDB version: 11.8.10-MariaDB
[StealASpawner] Schema version: 1 - 1 applied
[StealASpawner] Connections: 1 active, 3 idle, 4 open, 10 max
[StealASpawner] Pending SQL tasks: 0 / 1024
[StealASpawner] Last availability check: 15:00:18 UTC (12 s ago) - success
[StealASpawner] Latency of the last successful check: 3 ms
```

Output with the database disabled:

```
[StealASpawner] Database status
[StealASpawner] State: DISABLED - unavailable
[StealASpawner] The database is disabled in database.yml: no data is saved.
```

Output after a failed startup:

```
[StealASpawner] State: FAILED - unavailable
[StealASpawner] MariaDB version: unknown
...
[StealASpawner] Last error: Access denied for user 'stealaspawner'@'localhost' (using password: YES)
```

## Lines

| Line | Key in `messages.yml` | Content |
|---|---|---|
| Header | `database.status.header` | — |
| State | `database.status.state` | State (see [Database Status](../administration/database-status.md)) and `available` / `unavailable` |
| Disabled | `database.status.disabled` | Only when the state is `DISABLED` (the other lines are then not shown) |
| MariaDB version | `database.status.server` | Version reported at startup, or `unknown` |
| Schema | `database.status.migrations` | Schema version and number of applied migrations, or `migrations not run` |
| Connections | `database.status.pool` | Active, idle and open connections, and the maximum (`no pool` when there is none) |
| Queue | `database.status.queue` | SQL operations waiting / queue capacity |
| Last check | `database.status.last-check` | Time (UTC) and result of the last availability check (`never` before the first one) |
| Latency | `database.status.latency` | Duration of the last successful check |
| Last error | `database.status.error` | Shown when the database is unavailable or the last check failed. Never contains a password. |

## Messages

| Situation | Key | Default message |
|---|---|---|
| ❌ No permission | `command.no-permission` | `You don't have permission to use this command.` |
| ❌ Missing or wrong argument | `command.invalid-syntax` | `Invalid syntax. Usage: /sas database status` |

## Effects

None. The command only displays information: it does not connect, reconnect, migrate or modify anything. There is no command to run SQL, reset or delete the database.

## History

| Version | Change |
|---|---|
| 0.1.0-SNAPSHOT (phase 1.3) | Command added |
