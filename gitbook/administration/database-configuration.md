---
description: Every setting of database.yml — connection, password, TLS, connection pool, SQL threads and monitoring.
---

# Database Configuration

🔴 **Admin** — ✅ **Available** since `0.1.0-SNAPSHOT` (phase 1.3)

File: `plugins/StealASpawner/database.yml`. It is created on first start and follows the same [validation rules](configuration.md) as the other files.

{% hint style="warning" %}
**Every setting of this file is applied at startup only.** After a change, **restart the server**. `/sas reload` refuses the whole reload when `database.yml` differs from the active settings, and keeps the configuration that is really in use (see [below](#reload-and-restart)).
{% endhint %}

## Default file

```yaml
config-version: 1

database:
  enabled: false
  host: "127.0.0.1"
  port: 3306
  name: "stealaspawner"
  username: "stealaspawner"
  password: ""
  password-env: "SAS_DB_PASSWORD"
  ssl-mode: "verify-full"
  ssl-ca-file: ""

pool:
  maximum-pool-size: 10
  minimum-idle: 2
  connection-timeout-ms: 5000
  validation-timeout-ms: 3000
  idle-timeout-ms: 600000
  max-lifetime-ms: 1800000
  socket-timeout-ms: 60000

executor:
  threads: 4
  queue-capacity: 1024
  shutdown-timeout-seconds: 15

health-check:
  interval-seconds: 30
```

The default values are a starting point, not a sizing for a specific server.

## `database` — connection

| Path | Type | Default | Accepted values |
|---|---|---|---|
| `database.enabled` | Boolean | `false` | `true`, `false` |
| `database.host` | Text | `127.0.0.1` | Host name, IPv4, or IPv6 in brackets (`[::1]`) |
| `database.port` | Whole number | `3306` | 1 to 65535 |
| `database.name` | Text | `stealaspawner` | 1-64 characters: letters, digits, `_` |
| `database.username` | Text | `stealaspawner` | Up to 80 characters. `root` is refused. |
| `database.password` | Text | `""` | Used only when `password-env` is empty |
| `database.password-env` | Text | `SAS_DB_PASSWORD` | Name of an environment variable, or `""` |
| `database.ssl-mode` | Text | `verify-full` | `disable`, `trust`, `verify-ca`, `verify-full` |
| `database.ssl-ca-file` | Text | `""` | Path to a PEM CA certificate (absolute, or relative to `plugins/StealASpawner`). Must not contain `&`. |

When `enabled` is `false`, only formats and ranges are checked. When it is `true`, the host, name, account and password are **required**.

### Password

1. If `password-env` is **not empty**, the password is read from that environment variable. The variable **must** be set and not empty, otherwise the configuration is rejected — even if `password` has a value. `password` is then ignored (a warning says so).
2. If `password-env` is **empty**, `password` is used and must not be empty.

The environment variable is the recommended method: the password then never appears in a file. See [Database Security](database-security.md).

### TLS (`ssl-mode`)

| Value | Encrypted | Certificate checked | Use it for |
|---|---|---|---|
| `verify-full` | ✅ | ✅ certificate and host name | **Recommended**, any network |
| `verify-ca` | ✅ | ✅ certificate only | Certificates without the right host name |
| `trust` | ✅ | ❌ | Testing only — vulnerable to interception |
| `disable` | ❌ | ❌ | MariaDB on the **same machine** only |

`trust` and `disable` with a remote host produce a warning. MariaDB 11.4 and newer enable TLS by default with a generated certificate, which MariaDB Connector/J can verify without extra files when the account has a password. For a certificate signed by your own authority, set `ssl-ca-file`.

{% hint style="warning" %}
**MariaDB 10.11 and older 11.x releases do not enable TLS by default.** With the default `ssl-mode: verify-full`, the connection then fails with `Trying to connect with ssl, but ssl not enabled in the server`. Either enable TLS on the server (recommended, see the [MariaDB documentation](https://mariadb.com/kb/en/securing-connections-for-client-and-server/)), upgrade to MariaDB 11.4 or newer, or — only when MariaDB runs on the same machine — use `ssl-mode: disable`.
{% endhint %}

## `pool` — connection pool (HikariCP)

| Path | Default | Accepted values | Effect |
|---|---|---|---|
| `pool.maximum-pool-size` | `10` | 2 to 100, ≥ `executor.threads` | Maximum open connections |
| `pool.minimum-idle` | `2` | 0 to `maximum-pool-size` | Connections kept open when idle |
| `pool.connection-timeout-ms` | `5000` | 250 to 60000 | Maximum wait for a connection; also the TCP connect timeout |
| `pool.validation-timeout-ms` | `3000` | 250 to 60000, lower than `connection-timeout-ms` | Maximum time to check a connection |
| `pool.idle-timeout-ms` | `600000` | `0` (never) or 10000 to 86400000, lower than `max-lifetime-ms` | Idle connections above `minimum-idle` are closed after this time |
| `pool.max-lifetime-ms` | `1800000` | 30000 to 86400000 | Connections are replaced after this time. Keep it below MariaDB `wait_timeout` (8 h by default). |
| `pool.socket-timeout-ms` | `60000` | 1000 to 3600000 | Maximum time to wait for MariaDB to answer a query |

The pool is shared by the whole plugin: there is never one connection per player.

## `executor` — SQL threads

| Path | Default | Accepted values | Effect |
|---|---|---|---|
| `executor.threads` | `4` | 1 to 64, ≤ `pool.maximum-pool-size` | Threads that run SQL operations. SQL never runs on the server main thread. |
| `executor.queue-capacity` | `1024` | 1 to 100000 | Operations waiting for a thread. When full, new operations are **refused immediately** instead of slowing the server down. |
| `executor.shutdown-timeout-seconds` | `15` | 1 to 60 | Time given to running operations when the server stops. Operations still waiting are cancelled. |

## `health-check`

| Path | Default | Accepted values | Effect |
|---|---|---|---|
| `health-check.interval-seconds` | `30` | 5 to 3600 | Delay between two availability checks. See [Database Status](database-status.md). |

## Reload and restart

`/sas reload` compares `database.yml` with the active settings. If **any** setting differs:

* the reload is **rejected completely** — no other file is applied either, so the configuration stays consistent;
* the console lists each changed setting with the active value and the new one (passwords are masked);
* the database connection keeps running unchanged: no new pool, no interrupted transaction.

```
[StealASpawner] Configuration error:
File: database.yml
Path: pool.maximum-pool-size
Reason: this setting is only applied at startup: restart the server to change it
Expected: 10 (active value, kept)
Actual: 20
```

Restart the server to apply the new settings.

## Examples

### Local MariaDB, password in an environment variable

```yaml
database:
  enabled: true
  host: "127.0.0.1"
  port: 3306
  name: "stealaspawner"
  username: "stealaspawner"
  password: ""
  password-env: "SAS_DB_PASSWORD"
  ssl-mode: "disable"
  ssl-ca-file: ""
```

### Remote MariaDB with a private certificate authority

```yaml
database:
  enabled: true
  host: "db.internal.example"
  port: 3306
  name: "stealaspawner"
  username: "stealaspawner"
  password: ""
  password-env: "SAS_DB_PASSWORD"
  ssl-mode: "verify-full"
  ssl-ca-file: "certs/mariadb-ca.pem"
```
