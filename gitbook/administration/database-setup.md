---
description: Overview of the MariaDB database used by Steal a Spawner and the steps to connect it.
---

# Database Setup

🔴 **Admin** — ✅ **Available** since `0.1.0-SNAPSHOT` (phase 1.3)

Steal a Spawner stores its data in **MariaDB**. In version `0.1.0-SNAPSHOT` the database infrastructure is ready (connection pool, schema migrations, monitoring), but **no gameplay data is stored yet**: spawners, the economy and collectors will use it when they are released.

{% hint style="info" %}
The database is **disabled by default** (`database.enabled: false`). The plugin then starts without MariaDB and refuses every operation that needs persistence — it never pretends that data is saved. Future gameplay releases may require the database.
{% endhint %}

## Requirements

| Item | Supported |
|---|---|
| Database server | **MariaDB 10.11 LTS or newer**. Automated tests run on 10.11 and 11.8. MariaDB 11.8 LTS is recommended. |
| Storage engine | InnoDB (default) |
| Network | The Minecraft server must reach MariaDB on its port (3306 by default) |
| Internet on first start | Paper downloads the database libraries from Maven Central once (see [below](#libraries)) |

MySQL is not supported.

## Steps

1. **Install MariaDB** and create a database and a dedicated account — see [MariaDB Installation](mariadb-installation.md).
2. **Set the password** in the `SAS_DB_PASSWORD` environment variable of the server process — see [Database Security](database-security.md).
3. **Edit** `plugins/StealASpawner/database.yml`: set `enabled: true`, the host, the database name and the account — see [Database Configuration](database-configuration.md).
4. **Restart** the server. `/sas reload` does not apply database settings.
5. **Check** the console and run [`/sas database status`](../commands/sas-database-status.md). The state must be `READY`.

Expected console lines:

```
[StealASpawner] Connecting to MariaDB at 127.0.0.1:3306/stealaspawner (user stealaspawner, TLS verify-full)...
[StealASpawner] StealASpawner 0.1.0-SNAPSHOT enabled.
[StealASpawner] Database ready: MariaDB 11.8.10-MariaDB, schema version 1 (1 migration(s) applied now) in 412 ms.
```

The plugin is enabled before the database is ready: the connection and the migrations run in the background so that the server never freezes. See [Database Status](database-status.md) for every state.

## What the plugin creates

On first connection, the plugin creates its tables with versioned migrations:

| Table | Purpose |
|---|---|
| `sas_schema_history` | Migration history, managed by Flyway. Never edit it by hand. |
| `sas_metadata` | Technical key/value data used to check the schema. |

Every table of the plugin starts with `sas_`. The plugin never deletes tables and never empties the database.

## Libraries

The database libraries (HikariCP, MariaDB Connector/J, Flyway) are not inside the plugin jar. Paper downloads them on the first start into the server's `libraries/` folder and reuses them afterwards. The console shows:

```
[StealASpawner] Loading 4 libraries... please wait
```

If your host blocks Internet access, start the server once on a machine that has it and copy the `libraries/` folder.

## Next pages

* [MariaDB Installation](mariadb-installation.md)
* [Database Configuration](database-configuration.md)
* [Database Security](database-security.md)
* [Database Status](database-status.md)
* [Database Troubleshooting](database-troubleshooting.md)
