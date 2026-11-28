---
description: Install MariaDB and create the database and the dedicated account for Steal a Spawner.
---

# MariaDB Installation

🔴 **Admin**

## 1. Install MariaDB

Use an LTS release (11.8 recommended, 10.11 minimum).

{% tabs %}
{% tab title="Debian / Ubuntu" %}
```bash
sudo apt update
sudo apt install mariadb-server
sudo mariadb-secure-installation
```
For a specific LTS version, use the official repository: [mariadb.org/download](https://mariadb.org/download/?t=repo-config).
{% endtab %}

{% tab title="Docker" %}
```bash
docker run -d --name sas-mariadb \
  -e MARIADB_ROOT_PASSWORD='change-me-root' \
  -p 127.0.0.1:3306:3306 \
  -v sas-mariadb-data:/var/lib/mysql \
  mariadb:11.8
```
Publishing the port on `127.0.0.1` keeps MariaDB unreachable from other machines.
{% endtab %}

{% tab title="Windows" %}
Download the MSI installer of an LTS release from [mariadb.org/download](https://mariadb.org/download/) and run it. Choose a strong root password and keep the default port 3306.
{% endtab %}

{% tab title="Game server host" %}
Most hosts provide MariaDB databases in their panel. Create one there and note the host, port, database name, user and password. If the host gives you a full-privilege account, it is usually already limited to your database.
{% endtab %}
{% endtabs %}

## 2. Create the database and the account

Connect as an administrator:

```bash
sudo mariadb
```

Then run (replace the password and, if the Minecraft server is on another machine, `localhost` by its IP address):

```sql
CREATE DATABASE stealaspawner CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE USER 'stealaspawner'@'localhost' IDENTIFIED BY 'a-long-random-password';

GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
  ON stealaspawner.* TO 'stealaspawner'@'localhost';
```

* **Never** use the `root` account: the plugin refuses it.
* The account only has rights on the `stealaspawner` database.
* `CREATE`, `ALTER`, `INDEX` and `REFERENCES` are needed to apply schema migrations. See [Database Security](database-security.md#account-privileges) to remove them between updates.

## 3. Check the connection

From the Minecraft server machine:

```bash
mariadb -h 127.0.0.1 -P 3306 -u stealaspawner -p stealaspawner -e "SELECT VERSION();"
```

## 4. Configure the plugin

Continue with [Database Configuration](database-configuration.md).
