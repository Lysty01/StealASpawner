---
description: Version history of Steal a Spawner.
---

# Changelog

All notable changes for players and server owners. The full technical changelog is in the repository: [`CHANGELOG.md`](https://github.com/Lysty01/StealASpawner/blob/develop/CHANGELOG.md).

## 0.1.0-SNAPSHOT — Unreleased

*Development version.*

### Phase 1.4 — Service architecture

#### Added

* The internal services start in dependency order (`configuration` → `database` → `tasks`) and stop in reverse order, each within a maximum delay. See [Lifecycle & Availability](../administration/lifecycle.md).
* Readiness levels (enabled, infrastructure, database, gameplay) shown in the console at startup.

#### Fixed

* After a MariaDB outage, the first availability check could fail on a connection that broke while idle, delaying the recovery by one check. Broken connections are now discarded and the check retries once.

### Phase 1.3 — MariaDB database

#### Added

* **MariaDB database infrastructure**: shared HikariCP connection pool, versioned schema migrations (Flyway), dedicated SQL threads with a bounded queue, transactions, availability monitoring with automatic detection of connection loss and recovery. See [Database Setup](../administration/database-setup.md).
* **`database.yml`**, disabled by default. Password from an environment variable (recommended) or the file; TLS (`verify-full` by default); the `root` account is refused. Settings apply at startup only. See [Database Configuration](../administration/database-configuration.md).
* **`/sas database status`** with the permission `stealaspawner.admin.database.status` (default: operators). See [/sas database status](../commands/sas-database-status.md).
* Tables `sas_schema_history` and `sas_metadata`. No gameplay data is stored yet.

#### Changed

* `/sas reload` also checks `database.yml` and rejects a reload that changes it (restart required).
* `/sas` usage messages list every sub-command the sender may use (new `<usage>` placeholder in `command.usage` and `command.unknown-subcommand`).
* Paper downloads the database libraries on the first start (Internet access to Maven Central required once).

### Phase 1.2 — Configuration

#### Added

* **Configuration files** in `plugins/StealASpawner/`: `config.yml`, `messages.yml`, and the reserved `spawners.yml`, `economy.yml`, `collectors.yml`. Missing files are created on start; existing files are never overwritten. See [Configuration](../administration/configuration.md).
* **Strict validation** with clear console diagnostics (file, path, reason, expected and actual value). An invalid configuration prevents the plugin from starting instead of running in a broken state.
* **Customizable messages** in MiniMessage format, with a configurable prefix. See [Messages](../administration/messages.md).
* **`/sas reload`** (alias of `/stealaspawner reload`): reloads the configuration safely — if any file is invalid, nothing changes. See [/sas reload](../commands/sas-reload.md).
* **Permission** `stealaspawner.admin.reload` (default: operators). See [Permissions & Ranks](../permissions/README.md).
* **Console log level** (`WARNING`, `INFO`, `DEBUG`) and an optional configuration summary.

#### Changed

* Startup and shutdown console messages are now in English: `StealASpawner <version> enabled.` and `StealASpawner disabled.`

### Phase 1.1 — Initialisation

#### Added

* The plugin installs, enables and disables cleanly on **Paper 1.21.11** (Java 21).
* LuckPerms and Oraxen declared as optional dependencies (`softdepend`).

### Not included yet

* No gameplay feature. See [Feature Status](../getting-started/feature-status.md).
