package com.stealaspawner.command;

import com.stealaspawner.config.ConfigManager;
import com.stealaspawner.config.MessageKey;
import com.stealaspawner.config.MessageManager;
import com.stealaspawner.config.ReloadResult;
import com.stealaspawner.database.ConnectionProvider;
import com.stealaspawner.database.DatabaseHealth;
import com.stealaspawner.database.DatabaseService;
import com.stealaspawner.database.DatabaseState;
import com.stealaspawner.logging.PluginLog;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.jetbrains.annotations.NotNull;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static com.stealaspawner.config.MessageManager.placeholder;

/**
 * {@code /stealaspawner} (alias {@code /sas}).
 *
 * <ul>
 *   <li>{@code reload} — permission {@value #RELOAD_PERMISSION}</li>
 *   <li>{@code database status} — permission {@value #DATABASE_STATUS_PERMISSION}; reads in-memory
 *       diagnostics only, never runs SQL.</li>
 * </ul>
 * Senders without any of these permissions get the no-permission message for every sub-command.
 */
public final class StealASpawnerCommand implements TabExecutor {

    public static final String RELOAD_PERMISSION = "stealaspawner.admin.reload";
    public static final String DATABASE_STATUS_PERMISSION = "stealaspawner.admin.database.status";
    private static final String RELOAD = "reload";
    private static final String DATABASE = "database";
    private static final String STATUS = "status";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private final ConfigManager configManager;
    private final MessageManager messages;
    private final DatabaseService database;
    private final PluginLog log;
    private final Clock clock;

    public StealASpawnerCommand(ConfigManager configManager, MessageManager messages, DatabaseService database, PluginLog log) {
        this(configManager, messages, database, log, Clock.systemUTC());
    }

    StealASpawnerCommand(ConfigManager configManager, MessageManager messages, DatabaseService database, PluginLog log, Clock clock) {
        this.configManager = Objects.requireNonNull(configManager, "configManager");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.database = Objects.requireNonNull(database, "database");
        this.log = Objects.requireNonNull(log, "log");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        try {
            execute(sender, label, args);
        } catch (RuntimeException e) {
            log.severe("Unexpected error while running /" + label + " for " + sender.getName(), e);
            try {
                messages.send(sender, MessageKey.ERROR_INTERNAL);
            } catch (RuntimeException ignored) {
                // The error is already logged; never expose details to the sender.
            }
        }
        return true;
    }

    private void execute(CommandSender sender, String label, String[] args) {
        boolean canReload = sender.hasPermission(RELOAD_PERMISSION);
        boolean canStatus = sender.hasPermission(DATABASE_STATUS_PERMISSION);
        if (!canReload && !canStatus) {
            messages.send(sender, MessageKey.COMMAND_NO_PERMISSION);
            return;
        }
        String usage = usage(label, canReload, canStatus);
        if (args.length == 0) {
            messages.send(sender, MessageKey.COMMAND_USAGE, placeholder("usage", usage), placeholder("label", label));
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case RELOAD -> {
                if (!canReload) {
                    messages.send(sender, MessageKey.COMMAND_NO_PERMISSION);
                } else if (args.length > 1) {
                    messages.send(sender, MessageKey.COMMAND_INVALID_SYNTAX, placeholder("usage", "/" + label + " " + RELOAD));
                } else {
                    reload(sender);
                }
            }
            case DATABASE -> {
                if (!canStatus) {
                    messages.send(sender, MessageKey.COMMAND_NO_PERMISSION);
                } else if (args.length != 2 || !args[1].equalsIgnoreCase(STATUS)) {
                    messages.send(sender, MessageKey.COMMAND_INVALID_SYNTAX, placeholder("usage", "/" + label + " " + DATABASE + " " + STATUS));
                } else {
                    status(sender);
                }
            }
            default -> messages.send(sender, MessageKey.COMMAND_UNKNOWN_SUBCOMMAND,
                    placeholder("subcommand", args[0]), placeholder("usage", usage), placeholder("label", label));
        }
    }

    private static String usage(String label, boolean canReload, boolean canStatus) {
        List<String> parts = new ArrayList<>();
        if (canReload) {
            parts.add("/" + label + " " + RELOAD);
        }
        if (canStatus) {
            parts.add("/" + label + " " + DATABASE + " " + STATUS);
        }
        return String.join(" | ", parts);
    }

    private void reload(CommandSender sender) {
        log.info(sender.getName() + " requested a configuration reload.");
        ReloadResult result = configManager.reload();
        if (result.success()) {
            messages.send(sender, MessageKey.RELOAD_SUCCESS,
                    placeholder("files", result.fileCount()), placeholder("duration", result.duration().toMillis()));
        } else {
            messages.send(sender, MessageKey.RELOAD_FAILURE, placeholder("errors", result.errors().size()));
        }
    }

    private void status(CommandSender sender) {
        DatabaseHealth health = database.health();
        messages.send(sender, MessageKey.DATABASE_STATUS_HEADER);
        messages.send(sender, MessageKey.DATABASE_STATUS_STATE, placeholder("state", health.state()),
                placeholder("availability", health.available() ? "available" : "unavailable"));
        if (health.state() == DatabaseState.DISABLED) {
            messages.send(sender, MessageKey.DATABASE_STATUS_DISABLED);
            return;
        }
        messages.send(sender, MessageKey.DATABASE_STATUS_SERVER, placeholder("version", health.serverVersion().orElse("unknown")));
        messages.send(sender, MessageKey.DATABASE_STATUS_MIGRATIONS,
                placeholder("schema-version", health.schemaVersion().orElse("unknown")),
                placeholder("migrations", health.appliedMigrations() < 0 ? "migrations not run" : health.appliedMigrations() + " applied"));
        ConnectionProvider.PoolStatistics pool = health.pool().orElse(new ConnectionProvider.PoolStatistics(0, 0, 0, 0, 0));
        messages.send(sender, MessageKey.DATABASE_STATUS_POOL, placeholder("active", pool.active()), placeholder("idle", pool.idle()),
                placeholder("total", pool.total()), placeholder("max", health.pool().isPresent() ? String.valueOf(pool.maximum()) : "no pool"));
        messages.send(sender, MessageKey.DATABASE_STATUS_QUEUE, placeholder("pending", health.pendingTasks()),
                placeholder("capacity", health.queueCapacity()));
        messages.send(sender, MessageKey.DATABASE_STATUS_LAST_CHECK,
                placeholder("time", health.lastCheck().map(this::describeTime).orElse("never")),
                placeholder("result", health.lastCheck().isEmpty() ? "-"
                        : health.lastCheckSucceeded() ? "success" : "failed (" + health.consecutiveFailures() + " in a row)"));
        messages.send(sender, MessageKey.DATABASE_STATUS_LATENCY,
                placeholder("latency", health.lastSuccessLatency().map(StealASpawnerCommand::describeLatency).orElse("unknown")));
        if (health.lastError().isPresent() && (!health.available() || !health.lastCheckSucceeded())) {
            messages.send(sender, MessageKey.DATABASE_STATUS_ERROR, placeholder("error", health.lastError().get()));
        }
    }

    private static String describeLatency(Duration latency) {
        return latency.toMillis() < 1 ? "< 1 ms" : latency.toMillis() + " ms";
    }

    private String describeTime(Instant time) {
        long seconds = Math.max(0, Duration.between(time, clock.instant()).toSeconds());
        return TIME.format(time) + " (" + seconds + " s ago)";
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        boolean canReload = sender.hasPermission(RELOAD_PERMISSION);
        boolean canStatus = sender.hasPermission(DATABASE_STATUS_PERMISSION);
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            if (canReload) {
                options.add(RELOAD);
            }
            if (canStatus) {
                options.add(DATABASE);
            }
        } else if (args.length == 2 && canStatus && args[0].equalsIgnoreCase(DATABASE)) {
            options.add(STATUS);
        }
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.startsWith(prefix)).toList();
    }
}
