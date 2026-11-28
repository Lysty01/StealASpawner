---
description: What is available in the current version and what is planned.
---

# Feature Status

**Current version:** `0.1.0-SNAPSHOT` (development, phase 1.4)

## Available

| Feature | Status | Since | Documentation |
|---|---|---|---|
| Plugin loads, enables and disables cleanly on Paper 1.21.11 | ✅ Available | 0.1.0 | [Installation](installation.md) |
| Optional load order with LuckPerms and Oraxen (`softdepend`) | ✅ Available | 0.1.0 | [Administration](../administration/README.md) |
| YAML configuration files, created on first start and strictly validated | ✅ Available | 0.1.0 (phase 1.2) | [Configuration](../administration/configuration.md) |
| Customizable messages (MiniMessage, configurable prefix) | ✅ Available | 0.1.0 (phase 1.2) | [Messages](../administration/messages.md) |
| Safe configuration reload with `/sas reload` | ✅ Available | 0.1.0 (phase 1.2) | [/sas reload](../commands/sas-reload.md) |
| Permission `stealaspawner.admin.reload` | ✅ Available | 0.1.0 (phase 1.2) | [Permissions & Ranks](../permissions/README.md) |
| MariaDB database infrastructure (connection pool, migrations, monitoring), disabled by default | ✅ Available | 0.1.0 (phase 1.3) | [Database Setup](../administration/database-setup.md) |
| `/sas database status` and permission `stealaspawner.admin.database.status` | ✅ Available | 0.1.0 (phase 1.3) | [/sas database status](../commands/sas-database-status.md) |
| Ordered startup and shutdown of the internal services, readiness levels | ✅ Available | 0.1.0 (phase 1.4) | [Lifecycle & Availability](../administration/lifecycle.md) |

## Planned

These features belong to the official design. They are **not implemented** and cannot be used yet. Their exact behaviour will be documented when they are released.

| Feature | Status | Page |
|---|---|---|
| Economy and unlimited offline production | 🛠️ Planned (`economy.yml` reserved) | [Economy](../economy/README.md) |
| Spawners and spawner levels | 🛠️ Planned (`spawners.yml` reserved) | [Spawners](../spawners/README.md) |
| Collectors | 🛠️ Planned (`collectors.yml` reserved) | [Collectors](../collectors/README.md) |
| Factions and claims | 🛠️ Planned | [Factions & Claims](../factions/README.md) |
| Raiding (money, collectors, spawners) | 🛠️ Planned | [Raiding](../raiding/README.md) |
| Player commands | 🛠️ Planned | [Commands](../commands/README.md) |
| Deeper LuckPerms integration | 🛠️ Planned | [Permissions & Ranks](../permissions/README.md) |
| Oraxen custom items and blocks | 🛠️ Planned | [Administration](../administration/README.md) |
| Storing gameplay data (players, wallets, spawners...) in the database | 🛠️ Planned | [Database Setup](../administration/database-setup.md) |
| Other message languages | 🛠️ Planned | [Messages](../administration/messages.md) |

{% hint style="info" %}
The development roadmap is maintained in the repository: [`docs/ROADMAP.md`](https://github.com/Lysty01/StealASpawner/blob/develop/docs/ROADMAP.md).
{% endhint %}
