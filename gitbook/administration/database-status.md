---
description: Database states, availability monitoring, connection loss and recovery.
---

# Database Status

🔴 **Admin** — ✅ **Available** since `0.1.0-SNAPSHOT` (phase 1.3)

Check the current state at any time with [`/sas database status`](../commands/sas-database-status.md).

## States

| State | Meaning | Operations |
|---|---|---|
| `DISABLED` | `database.enabled: false` | ❌ Refused |
| `INITIALIZING` | Connecting and applying migrations, in the background | ❌ Refused |
| `READY` | MariaDB answers and the schema is up to date | ✅ Accepted |
| `DEGRADED` | The connection was lost after startup | ❌ Refused until MariaDB answers again |
| `FAILED` | Startup failed (unreachable server, wrong credentials, migration error) | ❌ Refused until the server restarts |
| `SHUTTING_DOWN` | The server is stopping | ❌ New operations refused, running ones may finish |
| `STOPPED` | Connections closed | ❌ Refused |

Only `READY` accepts database operations. Refused operations fail immediately with a clear reason: nothing is queued in memory waiting for MariaDB, and nothing is replayed later.

## Startup

The plugin is enabled for Paper immediately; the database starts in the background:

```
DISABLED                       (database.enabled: false)
INITIALIZING ──► READY         (connection + migrations succeeded)
             └─► FAILED        (error: see the console)
```

Each step is bounded by the configured timeouts, so the server never waits indefinitely.

### Startup failure policy

If the database is enabled and its startup fails, **the plugin stays enabled but every feature that needs the database is blocked** (state `FAILED`). The error is in the console and in `/sas database status`. Fix the cause, then **restart the server**: the plugin does not retry migrations in the background.

## Monitoring and recovery

Every `health-check.interval-seconds` (30 s by default), a background thread asks MariaDB for a quick validation round trip:

```
READY ──(check fails / connection error)──► DEGRADED
DEGRADED ──(a check succeeds)──► READY
```

* **Connection lost**: the state becomes `DEGRADED`, one warning is logged, operations are refused.
* **While down**: checks continue at the same interval (no aggressive reconnection loop). A reminder is logged every 10 failed checks.
* **Recovery**: the state goes back to `READY` only after a **successful round trip** to MariaDB. HikariCP replaces the broken connections automatically.

```
[StealASpawner] Database connection lost: Connection refused. Operations are refused until MariaDB answers again (checked every 30 s).
[StealASpawner] Database connection restored after 4 failed check(s) (120 s of unavailability). Operations are accepted again.
```

## Shutdown

The database is one of the services of the plugin: it stops after the delivery of background results and before the configuration (see [Lifecycle & Availability](lifecycle.md#shutdown)).

When the server stops, the plugin:

1. refuses new database operations;
2. stops the monitoring;
3. lets running operations finish for up to `executor.shutdown-timeout-seconds` (15 s by default);
4. cancels operations that did not start, and interrupts the ones still running after that delay (logged);
5. closes every connection, waiting at most 5 seconds.

```
[StealASpawner] Database connections closed.
```

The shutdown is bounded, even if MariaDB stops answering. Two delays must be distinguished:

| Delay | Maximum | With the default settings |
|---|---|---|
| **Plugin shutdown** — the server continues (or stops) after this | `connection-timeout-ms` + 1 s, then `shutdown-timeout-seconds` + 1 s, then 5 s | about 30 s |
| **Complete release** of a connection blocked on a MariaDB server that stopped answering | `pool.socket-timeout-ms` after the blocked operation started | 60 s |

In the normal case (MariaDB answering), both happen together within a few seconds. The release only lasts longer when MariaDB stopped answering in the middle of an operation; it then happens in the background, on daemon threads that never prevent the server from stopping or restarting. If a connection is blocked this way, the plugin logs:

```
[StealASpawner] The connection pool did not close within 5 s: a connection is blocked on an unresponsive MariaDB server. It is released in the background when pool.socket-timeout-ms expires.
```

The server stops normally. The blocked connection is released in the background and the interrupted operation is reported as **failed** (never as successful). A plugin instance started afterwards uses its own new connections and is not affected.