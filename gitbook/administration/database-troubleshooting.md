---
description: Fix database errors, recover from a failed migration and restore a backup.
---

# Database Troubleshooting

🔴 **Admin**

Start with [`/sas database status`](../commands/sas-database-status.md): it shows the state and the last error.

## Configuration errors (startup refused)

| Message | Fix |
|---|---|
| `environment variable SAS_DB_PASSWORD is not set or empty` | Define the variable for the server process, or set `password-env: ""` and use `password`. See [Database Security](database-security.md). |
| `password is empty` | Set a password (preferably through `password-env`). |
| `the MariaDB root account must not be used` | Create a dedicated account. See [MariaDB Installation](mariadb-installation.md). |
| `must not exceed pool.maximum-pool-size` | Lower `executor.threads` or raise `pool.maximum-pool-size`. |
| `must be lower than pool.connection-timeout-ms` | Lower `pool.validation-timeout-ms`. |
| `the path must not contain '&'` | The MariaDB driver cannot read a certificate path containing `&`: move or rename the file. |
| `this setting is only applied at startup` (on `/sas reload`) | Restart the server to apply `database.yml`. |

## Startup failures (state `FAILED`)

| Last error contains | Cause | Fix |
|---|---|---|
| `Connection refused`, `Could not connect` | MariaDB is stopped, wrong host/port, or a firewall | Start MariaDB, check `host`/`port`, test with the `mariadb` client from the server machine. |
| `Access denied for user` | Wrong account or password, or the account is not allowed from this host | Check the password and `CREATE USER '...'@'host'`. |
| `Unknown database` | The database does not exist | `CREATE DATABASE stealaspawner ...` |
| `Trying to connect with ssl, but ssl not enabled in the server` | The server has no TLS (default on MariaDB 10.11 and before 11.4) while `ssl-mode` requires it | Enable TLS on MariaDB, upgrade to 11.4+, or use `ssl-mode: disable` if MariaDB is on the same machine. See [Database Configuration](database-configuration.md). |
| `SSL`, `certificate`, `PKIX`, `hostname` | TLS verification failed | Use the host name of the certificate, set `ssl-ca-file`, or (same machine only) `ssl-mode: disable`. |
| `request timed out`, `connect timed out` | MariaDB too slow or unreachable | Check the network; raise `pool.connection-timeout-ms` if the link is slow. |
| `command denied`, `CREATE command denied` | The account lacks migration privileges | Grant `CREATE, ALTER, INDEX, REFERENCES` (see [Database Security](database-security.md#account-privileges)). |
| `Database migration failed` | See [Migration errors](#migration-errors) | |

After fixing the cause, **restart the server**.

## Migration errors

The plugin applies its schema changes with Flyway, using versioned files (`V1__...`, `V2__...`) and the `sas_schema_history` table. It never runs destructive commands (`clean`), never adopts an unknown schema, and never repairs the history automatically.

| Message | Cause | What to do |
|---|---|---|
| `checksum mismatch` | The history records a different version of an applied migration (modified plugin jar, or history edited by hand) | Use the official plugin jar. Do not edit `sas_schema_history`. Ask for support if the problem remains. |
| `Detected failed migration` | A previous migration stopped halfway | Follow [Recovering from a failed migration](#recovering-from-a-failed-migration). |
| `Detected applied migration not resolved locally` | The database was used by a **newer** plugin version | Install the newer plugin version again. Downgrading is not supported. |
| `Found non-empty schema(s) ... but no schema history table` | The database already contains other tables | Use an empty, dedicated database for the plugin. |

### Recovering from a failed migration

MariaDB commits schema changes (`CREATE`, `ALTER`, ...) immediately: when a migration fails halfway, the statements before the error **stay applied** and Flyway records the migration as failed. The plugin then refuses to start until an administrator intervenes:

1. **Stop** the server.
2. **Back up** the database (`mariadb-dump`, see [Database Security](database-security.md#backups)).
3. Read the error in the console to find the version that failed.
4. Either **restore the backup** taken before the update (simplest), or manually undo the partial changes of that version.
5. Remove the failed entry from the history:
   ```sql
   DELETE FROM sas_schema_history WHERE success = 0;
   ```
6. Fix the cause (missing privilege, disk full...) and start the server. The migration runs again from the beginning.

Never delete successful entries of `sas_schema_history`.

## Connection lost while running (state `DEGRADED`)

* Operations are refused while MariaDB does not answer; nothing is lost silently and nothing is replayed later.
* The plugin checks again every `health-check.interval-seconds` and returns to `READY` by itself once MariaDB answers.
* Check MariaDB (`systemctl status mariadb`, disk space, `max_connections`) and the network.

## `The connection pool did not close within 5 s`

Logged at shutdown when MariaDB stopped answering while an operation was waiting for it. The server still stops normally; the blocked connection is released when `pool.socket-timeout-ms` expires. Check why MariaDB stopped answering (network, overloaded server).

## `The SQL queue is full`

More operations were requested than the threads could handle; the extra ones were refused without being executed. Check `/sas database status` (latency, pending tasks) and MariaDB performance. Raising `executor.queue-capacity` only hides a slow database.

## Restoring a backup

1. Stop the Minecraft server.
2. Restore:
   ```bash
   mariadb -u admin_user -p stealaspawner < stealaspawner-2026-11-28.sql
   ```
3. Start the server and check `/sas database status`.

Restore a backup made by the same or an older plugin version; the plugin applies the missing migrations on startup.
