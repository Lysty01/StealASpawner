---
description: The official documentation for the Steal a Spawner Minecraft plugin.
---

# Steal a Spawner — Official Wiki

**Build your spawner empire. Protect your base. Steal everything from everyone else.**

Steal a Spawner is a multiplayer Minecraft minigame for **Paper 1.21.11** servers. Every player runs a base full of money-producing spawners, and every base can be raided.

{% hint style="warning" %}
**Early development — version `0.1.0-SNAPSHOT`.**
The plugin currently provides its [configuration system](administration/configuration.md), its [MariaDB database infrastructure](administration/database-setup.md) and the admin commands [`/sas reload`](commands/sas-reload.md) and [`/sas database status`](commands/sas-database-status.md), but **no gameplay feature is available yet**. Pages marked 🛠️ **Planned** describe the official design, not something you can use today. See [Feature Status](getting-started/feature-status.md).
{% endhint %}

## Quick links

| | Page | What you will find |
|---|---|---|
| 🚀 | [Introduction](getting-started/README.md) | What the game is about |
| 📦 | [Installation](getting-started/installation.md) | Install the plugin on a Paper server |
| 📊 | [Feature Status](getting-started/feature-status.md) | What is available and what is planned |
| ⚙️ | [Configuration](administration/configuration.md) | Configuration files and every setting |
| 🗄️ | [Database Setup](administration/database-setup.md) | Connect the plugin to MariaDB |
| ⌨️ | [Commands](commands/README.md) | Every command, with syntax and examples |
| 🔑 | [Permissions & Ranks](permissions/README.md) | Every permission node and recommended rank |
| 🛡️ | [Administration](administration/README.md) | Running and maintaining the plugin |
| 📜 | [Changelog](changelog/README.md) | Version history |

## How to read this wiki

### Feature status

| Badge | Meaning |
|---|---|
| ✅ **Available** | Implemented in the current version and usable on your server |
| 🛠️ **Planned** | Part of the official design, not implemented yet |

### Audience

Commands, permissions and mechanics are tagged with the type of player they are meant for:

| Tag | Audience |
|---|---|
| 🟢 **Player** | Every player on the server |
| 🟣 **Premium** | Players with a premium rank (VIP, supporter…) |
| 🔴 **Admin** | Staff and server administrators |

## Source of truth

This wiki is written in the [official GitHub repository](https://github.com/Lysty01/StealASpawner) (`gitbook/` folder) and updated in the same pull request as the code it describes. If something here does not match the plugin, the plugin is right and the wiki has a bug — please open an issue.
