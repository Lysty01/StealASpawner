---
description: Protect the database password, limit the account privileges, encrypt the connection and back up the data.
---

# Database Security

🔴 **Admin**

## Password

* **Use an environment variable.** Leave `database.password` empty and define `SAS_DB_PASSWORD` (or the name set in `database.password-env`) for the server process:

{% tabs %}
{% tab title="Linux start script" %}
```bash
export SAS_DB_PASSWORD='a-long-random-password'
java -Xms4G -Xmx4G -jar paper.jar --nogui
```
Restrict the script: `chmod 700 start.sh`.
{% endtab %}

{% tab title="systemd" %}
```ini
[Service]
EnvironmentFile=/etc/minecraft/stealaspawner.env
```
With `/etc/minecraft/stealaspawner.env` containing `SAS_DB_PASSWORD=a-long-random-password`, owned by the service user and readable only by it (`chmod 600`).
{% endtab %}

{% tab title="Docker" %}
```bash
docker run -e SAS_DB_PASSWORD='a-long-random-password' ...
```
Prefer Docker secrets or an env file that is not committed.
{% endtab %}

{% tab title="Windows" %}
```bat
set SAS_DB_PASSWORD=a-long-random-password
java -Xms4G -Xmx4G -jar paper.jar --nogui
```
{% endtab %}
{% endtabs %}

* If `password-env` is set but the variable is missing, the plugin **reports an error** instead of falling back to another password.
* **Never commit** `database.yml` with a password, or a start script containing it, to a public repository.
* The plugin never writes the password in the console, in error messages, in `/sas database status` or in diagnostics. The JDBC URL it logs contains no credentials.

## Account privileges

Use a **dedicated account**, limited to the plugin database. The `root` account is refused.

| Privilege | Needed for |
|---|---|
| `SELECT`, `INSERT`, `UPDATE`, `DELETE` | Normal operation |
| `CREATE`, `ALTER`, `INDEX`, `REFERENCES` | Applying schema migrations (first start and plugin updates) |

The plugin does not need `DROP`, `GRANT OPTION`, `FILE`, `PROCESS`, `SUPER` or any global privilege.

### Separating migration and runtime rights

The plugin uses one account. To keep the schema privileges only during updates:

1. Before starting a new plugin version, grant the migration privileges:
   ```sql
   GRANT CREATE, ALTER, INDEX, REFERENCES ON stealaspawner.* TO 'stealaspawner'@'localhost';
   ```
2. Start the server and check that the state is `READY` and the migrations are applied (`/sas database status`).
3. Remove them:
   ```sql
   REVOKE CREATE, ALTER, INDEX, REFERENCES ON stealaspawner.* FROM 'stealaspawner'@'localhost';
   ```

When no migration is pending, the plugin only reads the migration history, so the runtime privileges are enough. If a new version brings a migration while the privileges are revoked, the startup fails with a clear error and nothing is changed.

Separate migration and runtime accounts in the configuration are not supported yet.

## Network and TLS

* Keep MariaDB on a private network or on `127.0.0.1`. Never expose port 3306 to the Internet.
* For a remote database, use `ssl-mode: verify-full`. See [Database Configuration](database-configuration.md).

## SQL injection

Every value sent to MariaDB by the plugin goes through prepared statements. No command lets players or staff run SQL.

## Backups

The plugin never deletes data, but backups are your responsibility. Back up regularly, and always before a plugin update:

```bash
mariadb-dump --single-transaction --routines --triggers \
  -u backup_user -p stealaspawner > stealaspawner-$(date +%F).sql
```

`--single-transaction` produces a consistent InnoDB backup without stopping the server. Store backups on another machine and test a restore from time to time (see [Database Troubleshooting](database-troubleshooting.md#restoring-a-backup)).
