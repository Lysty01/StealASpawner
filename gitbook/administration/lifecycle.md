---
description: How Steal a Spawner starts, becomes ready, reloads and stops — and what to do when a service is unavailable.
---

# Lifecycle & Availability

🔴 **Admin** — ✅ **Available** since `0.1.0-SNAPSHOT` (phase 1.4)

## Enabled is not ready

When Paper enables Steal a Spawner, the plugin is **enabled**, but that does not mean everything is ready. The plugin distinguishes five levels:

| Level | Meaning | Where to see it |
|---|---|---|
| **Enabled** | Paper enabled the plugin | `/plugins` |
| **Infrastructure** | Every internal service started | Startup line `Services started: ...` |
| **Database** | MariaDB is reachable and the schema is up to date | [`/sas database status`](../commands/sas-database-status.md) |
| **Gameplay services** | The gameplay modules are operational | — (no gameplay module yet) |
| **Gameplay** | The plugin accepts gameplay operations: all the levels above are available | Startup line `Readiness: ...` |

{% hint style="info" %}
No gameplay module exists in `0.1.0-SNAPSHOT`, so the **gameplay** level is always unavailable for now. This is expected.
{% endhint %}

## Startup

The internal services start in a fixed order, each one after the services it depends on:

```
configuration  →  database  →  tasks
```

| Service | Role | If it fails |
|---|---|---|
| `configuration` | Loads and validates the YAML files | The plugin refuses to start and disables itself (see [Troubleshooting](troubleshooting.md)) |
| `database` | Starts the MariaDB connection in the background | Never blocks the startup; its state is shown by `/sas database status` |
| `tasks` | Delivers the results of background work to the server | — |

If a service fails to start, the services already started are stopped again in reverse order, then the plugin disables itself. A service never starts when one of its dependencies failed.

Expected console lines (database disabled):

```
[StealASpawner] Configuration loaded: 6 files, language=en, log level=INFO, database=disabled (48 ms).
[StealASpawner] Database disabled (database.enabled: false). Features that need persistence are unavailable.
[StealASpawner] Services started: configuration -> database -> tasks (99 ms).
[StealASpawner] Readiness: enabled=true, infrastructure=available, database=unavailable (database disabled in database.yml), gameplay services=unavailable (no gameplay module is installed yet), gameplay=unavailable (database disabled in database.yml)
[StealASpawner] StealASpawner 0.1.0-SNAPSHOT enabled.
```

With the database enabled, the readiness line first shows `database=degraded (database is starting)`; a few moments later the console shows `Database ready: ...` (see [Database Status](database-status.md)).

## Database dependency

Every future feature that needs saved data depends on the database:

| Database state | Availability for features that need saved data |
|---|---|
| `READY` | ✅ Available |
| `INITIALIZING` | ⏳ Degraded — starting |
| `DEGRADED` | ⏳ Degraded — connection lost, recovers by itself when MariaDB answers again |
| `DISABLED` | ❌ Unavailable — `database.enabled: false` |
| `FAILED` | ❌ Unavailable — restart required after fixing the cause |
| `SHUTTING_DOWN`, `STOPPED` | ❌ Unavailable — the plugin is stopping |

When the database is unavailable, these features **refuse** new operations with a clear reason. They never invent a result: no balance or item is ever created to hide the problem. An operation whose result is unknown (for example, the connection was lost during a save) is reported as such and is never repeated automatically.

## Shutdown

When the server stops (or the plugin is disabled), the services stop in the **reverse** order:

```
tasks  →  database  →  configuration
```

1. `tasks` stops first: results of background work that arrive afterwards are no longer delivered, so nothing can act on a stopping or restarted plugin.
2. `database` stops within its bounded delay (see [Database Status](database-status.md#shutdown)).
3. `configuration` releases the configuration.

Each service has a maximum stop time; a service that does not stop in time is reported in the console and the shutdown continues. The total shutdown time is the time the services really need — about 30 seconds at most with the default database settings.

## Configuration reload

[`/sas reload`](../commands/sas-reload.md) is transactional:

* every file is read and validated before anything changes;
* if anything is invalid, **nothing** changes and the previous configuration stays active;
* if everything is valid, the new configuration replaces the old one in a single step. Features read the configuration when they need it, so no feature keeps part of the old settings and part of the new ones;
* settings that are only applied at startup (all of `database.yml`) make the reload fail with a "restart required" error.

The services are **not** restarted by a reload.

## Troubleshooting unavailable services

| Symptom | Cause | What to do |
|---|---|---|
| `StealASpawner cannot start: N configuration error(s)` | The `configuration` service failed | Fix the files listed in the console, then restart. See [Troubleshooting](troubleshooting.md). |
| `Service 'xxx' failed to start: ...` | An internal service could not start | Read the error; the plugin disabled itself. Restart after fixing the cause. Report a bug if the message is unclear. |
| Readiness shows `database=unavailable (database disabled in database.yml)` | `database.enabled: false` | Expected if you do not use MariaDB yet. See [Database Setup](database-setup.md). |
| Readiness shows `database=degraded (database is starting)` | The connection is being opened | Wait a few seconds and check `/sas database status`. |
| `/sas database status` shows `FAILED` | The database could not start | See [Database Troubleshooting](database-troubleshooting.md), then restart. |
| `/sas database status` shows `DEGRADED` | MariaDB stopped answering | Check MariaDB and the network; the plugin recovers by itself. |
| `Service 'xxx' did not stop within N ms` at shutdown | A service took too long to stop | The server still stops. If it happens often, report it with the full log. |
| Readiness shows `gameplay=unavailable (no gameplay module is installed yet)` | No gameplay feature exists yet | Expected in this version. |
