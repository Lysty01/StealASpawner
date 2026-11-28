---
description: Customize every message of Steal a Spawner in messages.yml.
---

# Messages

🔴 **Admin** — ✅ **Available** since `0.1.0-SNAPSHOT` (phase 1.2)

Every message the plugin sends is defined in `plugins/StealASpawner/messages.yml`. Edit it, then run [`/sas reload`](../commands/sas-reload.md).

## Format

Messages use the [MiniMessage format](https://docs.advntr.dev/minimessage/format.html):

```yaml
no-permission: "<red>You don't have permission to use this command."
success: "<gradient:#c084fc:#7c3aed>Done!</gradient> <gray>It worked."
```

* The [prefix](configuration.md) from `config.yml` is added before every chat message.
* **Placeholders** such as `<label>` are filled in by the plugin. Each message only supports the placeholders listed below.
* Placeholder values are **always displayed as plain text**. A value such as `<click:run_command:/op me>` is shown literally and can never add colors, clicks or hover text.
* Messages cannot be empty. Quote messages that contain `:` or start with `<`.

## File-level settings

| Path | Type | Default | Accepted values | Required |
|---|---|---|---|---|
| `config-version` | Whole number | `1` | `1` | Yes |
| `language` | Text | `en` | Must match `general.language` in `config.yml` | Yes |

## Message reference

| Key | Default (English) | Placeholders | Used when |
|---|---|---|---|
| `plugin.enabled` | `StealASpawner <version> enabled.` | `<version>` | Logged in the console at startup (formatting is removed in the log) |
| `command.usage` | `Usage: <usage>` | `<usage>`, `<label>` | `/sas` without arguments, sender allowed to use at least one sub-command |
| `command.no-permission` | `You don't have permission to use this command.` | — | Sender lacks [`stealaspawner.admin.reload`](../permissions/README.md) |
| `command.unknown-subcommand` | `Unknown subcommand: <subcommand>. Usage: <usage>` | `<subcommand>`, `<usage>`, `<label>` | `/sas <something unknown>` |
| `command.invalid-syntax` | `Invalid syntax. Usage: <usage>` | `<usage>` | `/sas reload` with extra arguments |
| `reload.success` | `Configuration reloaded (<files> files, <duration> ms).` | `<files>`, `<duration>` | Successful reload |
| `reload.failure` | `Reload failed: <errors> error(s). The previous configuration is still active. See the server console for details.` | `<errors>` | Failed reload |
| `error.internal` | `An internal error occurred. See the server console for details.` | — | Unexpected error; details are only written to the console |
| `database.status.header` | `Database status` | — | First line of [`/sas database status`](../commands/sas-database-status.md) |
| `database.status.disabled` | `The database is disabled in database.yml: no data is saved.` | — | Status when the database is disabled |
| `database.status.state` | `State: <state> - <availability>` | `<state>`, `<availability>` | Status |
| `database.status.server` | `MariaDB version: <version>` | `<version>` | Status |
| `database.status.migrations` | `Schema version: <schema-version> - <migrations>` | `<schema-version>`, `<migrations>` | Status |
| `database.status.pool` | `Connections: <active> active, <idle> idle, <total> open, <max> max` | `<active>`, `<idle>`, `<total>`, `<max>` | Status |
| `database.status.queue` | `Pending SQL tasks: <pending> / <capacity>` | `<pending>`, `<capacity>` | Status |
| `database.status.last-check` | `Last availability check: <time> - <result>` | `<time>`, `<result>` | Status |
| `database.status.latency` | `Latency of the last successful check: <latency>` | `<latency>` | Status |
| `database.status.error` | `Last error: <error>` | `<error>` (never contains a password) | Status, when the database is unavailable |

`<label>` is the command name the sender typed (`sas` or `stealaspawner`). `<usage>` lists the sub-commands the sender is allowed to use, for example `/sas reload | /sas database status`.

{% hint style="info" %}
**Updating from phase 1.2:** your `messages.yml` is never overwritten. Missing `database.status.*` messages use the built-in defaults (a warning is logged). Old `command.usage` texts that only mention `/<label> reload` keep working; replace them with `<usage>` to list every sub-command.
{% endhint %}

## Missing or invalid messages

| Situation | Result |
|---|---|
| A message key is missing | ⚠️ Warning in the console; the built-in English message is used |
| A message is not text (for example a list) | ❌ Error — the configuration is rejected |
| A message is empty | ❌ Error — the configuration is rejected |
| An unknown key is present | ⚠️ Warning; the key is ignored and left in the file |

## Example

```yaml
config-version: 1
language: en

plugin:
  enabled: "StealASpawner <version> enabled."

command:
  usage: "<gray>Try <white><usage></white>"
  no-permission: "<red>Admins only."
  unknown-subcommand: "<red>No idea what <white><subcommand></white> means. <gray>Try <usage>"
  invalid-syntax: "<red>Too many arguments. <gray>Usage: <white><usage></white>"

reload:
  success: "<green>✔ Reloaded <files> files in <duration> ms."
  failure: "<red>✘ <errors> error(s) found — nothing was changed. Check the console."

error:
  internal: "<red>Something went wrong. Please tell an administrator."
```
