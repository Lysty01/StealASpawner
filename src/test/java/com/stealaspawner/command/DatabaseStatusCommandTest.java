package com.stealaspawner.command;

import com.stealaspawner.StealASpawnerPlugin;
import com.stealaspawner.database.ConnectionProvider;
import com.stealaspawner.database.DatabaseHealth;
import com.stealaspawner.database.DatabaseService;
import com.stealaspawner.database.DatabaseState;
import com.stealaspawner.database.SqlWork;
import com.stealaspawner.testutil.CapturingLog;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.PluginCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.command.MessageTarget;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseStatusCommandTest {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final String PREFIX = "[StealASpawner] ";
    private static final Instant NOW = Instant.parse("2026-11-28T15:00:30Z");

    private ServerMock server;
    private StealASpawnerPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(StealASpawnerPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static List<String> drain(MessageTarget target) {
        List<String> lines = new ArrayList<>();
        Component message;
        while ((message = target.nextComponentMessage()) != null) {
            lines.add(PLAIN.serialize(message));
        }
        return lines;
    }

    /** Command wired to a fake database service returning {@code health}. */
    private StealASpawnerCommand commandWith(DatabaseHealth health) {
        return new StealASpawnerCommand(plugin.configManager(), plugin.messageManager(), new FakeDatabase(health),
                new CapturingLog().log(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static DatabaseHealth readyHealth() {
        return new DatabaseHealth(DatabaseState.READY, Optional.of("11.8.10-MariaDB"), Optional.of("1"), 1,
                Optional.of(new ConnectionProvider.PoolStatistics(1, 3, 4, 10, 0)), 2, 1024,
                Optional.of(NOW.minusSeconds(12)), true, Optional.of(Duration.ofMillis(3)), 0, Optional.empty());
    }

    private void run(StealASpawnerCommand command, org.bukkit.command.CommandSender sender, String... args) {
        PluginCommand pluginCommand = plugin.getCommand("stealaspawner");
        assertNotNull(pluginCommand);
        command.onCommand(sender, pluginCommand, "sas", args);
    }

    @Test
    void permittedPlayerSeesTheDisabledDatabase() {
        PlayerMock player = server.addPlayer();
        player.addAttachment(plugin, StealASpawnerCommand.DATABASE_STATUS_PERMISSION, true);

        player.performCommand("sas database status");

        assertEquals(List.of(
                PREFIX + "Database status",
                PREFIX + "State: DISABLED - unavailable",
                PREFIX + "The database is disabled in database.yml: no data is saved."), drain(player));
    }

    @Test
    void playerWithoutPermissionIsRefused() {
        PlayerMock player = server.addPlayer();
        player.addAttachment(plugin, StealASpawnerCommand.RELOAD_PERMISSION, true);

        player.performCommand("sas database status");

        assertEquals(List.of(PREFIX + "You don't have permission to use this command."), drain(player));
    }

    @Test
    void consoleCanViewTheStatus() {
        ConsoleCommandSenderMock console = server.getConsoleSender();

        server.dispatchCommand(console, "stealaspawner database status");

        List<String> lines = drain(console);
        assertEquals(PREFIX + "State: DISABLED - unavailable", lines.get(1));
    }

    @Test
    void readyDatabaseShowsEveryDiagnostic() {
        ConsoleCommandSenderMock console = server.getConsoleSender();

        run(commandWith(readyHealth()), console, "database", "status");

        assertEquals(List.of(
                PREFIX + "Database status",
                PREFIX + "State: READY - available",
                PREFIX + "MariaDB version: 11.8.10-MariaDB",
                PREFIX + "Schema version: 1 - 1 applied",
                PREFIX + "Connections: 1 active, 3 idle, 4 open, 10 max",
                PREFIX + "Pending SQL tasks: 2 / 1024",
                PREFIX + "Last availability check: 15:00:18 UTC (12 s ago) - success",
                PREFIX + "Latency of the last successful check: 3 ms"), drain(console));
    }

    @Test
    void unavailableDatabaseShowsTheStateAndTheLastError() {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        DatabaseHealth failed = new DatabaseHealth(DatabaseState.FAILED, Optional.empty(), Optional.empty(), -1,
                Optional.empty(), 0, 1024, Optional.empty(), false, Optional.empty(), 0,
                Optional.of("Access denied for user 'stealaspawner'@'localhost' (using password: YES)"));

        run(commandWith(failed), console, "database", "status");

        List<String> lines = drain(console);
        assertEquals(PREFIX + "State: FAILED - unavailable", lines.get(1));
        assertEquals(PREFIX + "MariaDB version: unknown", lines.get(2));
        assertEquals(PREFIX + "Schema version: unknown - migrations not run", lines.get(3));
        assertEquals(PREFIX + "Connections: 0 active, 0 idle, 0 open, no pool max", lines.get(4));
        assertEquals(PREFIX + "Last availability check: never - -", lines.get(6));
        assertEquals(PREFIX + "Last error: Access denied for user 'stealaspawner'@'localhost' (using password: YES)", lines.get(8));
    }

    @Test
    void degradedDatabaseShowsConsecutiveFailures() {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        DatabaseHealth degraded = new DatabaseHealth(DatabaseState.DEGRADED, Optional.of("11.8.10-MariaDB"), Optional.of("1"), 1,
                Optional.of(new ConnectionProvider.PoolStatistics(0, 0, 0, 10, 0)), 0, 1024,
                Optional.of(NOW.minusSeconds(5)), false, Optional.of(Duration.ofMillis(2)), 3,
                Optional.of("Connection refused"));

        run(commandWith(degraded), console, "database", "status");

        List<String> lines = drain(console);
        assertEquals(PREFIX + "State: DEGRADED - unavailable", lines.get(1));
        assertEquals(PREFIX + "Last availability check: 15:00:25 UTC (5 s ago) - failed (3 in a row)", lines.get(6));
        assertEquals(PREFIX + "Last error: Connection refused", lines.get(8));
    }

    @Test
    void wrongDatabaseSyntaxShowsTheUsage() {
        ConsoleCommandSenderMock console = server.getConsoleSender();

        server.dispatchCommand(console, "sas database");
        server.dispatchCommand(console, "sas database stats");

        assertEquals(List.of(PREFIX + "Invalid syntax. Usage: /sas database status",
                PREFIX + "Invalid syntax. Usage: /sas database status"), drain(console));
    }

    @Test
    void usageOnlyListsPermittedSubcommands() {
        PlayerMock statusOnly = server.addPlayer();
        statusOnly.addAttachment(plugin, StealASpawnerCommand.DATABASE_STATUS_PERMISSION, true);

        statusOnly.performCommand("sas");
        statusOnly.performCommand("sas reload");

        assertEquals(List.of(PREFIX + "Usage: /sas database status",
                PREFIX + "You don't have permission to use this command."), drain(statusOnly));
    }

    @Test
    void tabCompletionFollowsPermissions() {
        PluginCommand command = plugin.getCommand("stealaspawner");
        assertNotNull(command);
        PlayerMock statusOnly = server.addPlayer();
        statusOnly.addAttachment(plugin, StealASpawnerCommand.DATABASE_STATUS_PERMISSION, true);
        PlayerMock reloadOnly = server.addPlayer();
        reloadOnly.addAttachment(plugin, StealASpawnerCommand.RELOAD_PERMISSION, true);
        PlayerMock nobody = server.addPlayer();
        ConsoleCommandSenderMock console = server.getConsoleSender();

        assertEquals(List.of("reload", "database"), command.tabComplete(console, "sas", new String[]{""}));
        assertEquals(List.of("database"), command.tabComplete(statusOnly, "sas", new String[]{"d"}));
        assertEquals(List.of("status"), command.tabComplete(statusOnly, "sas", new String[]{"database", ""}));
        assertEquals(List.of("reload"), command.tabComplete(reloadOnly, "sas", new String[]{""}));
        assertEquals(List.of(), command.tabComplete(reloadOnly, "sas", new String[]{"database", ""}));
        assertEquals(List.of(), command.tabComplete(nobody, "sas", new String[]{""}));
    }

    @Test
    void databaseStatusPermissionIsDeclaredForOperators() {
        assertNotNull(server.getPluginManager().getPermission(StealASpawnerCommand.DATABASE_STATUS_PERMISSION));
        assertEquals(org.bukkit.permissions.PermissionDefault.OP,
                server.getPluginManager().getPermission(StealASpawnerCommand.DATABASE_STATUS_PERMISSION).getDefault());
        assertFalse(plugin.database().isReady());
        assertEquals(DatabaseState.DISABLED, plugin.database().state());
    }

    @Test
    void statusCommandNeverRunsSql() {
        FakeDatabase database = new FakeDatabase(readyHealth());
        StealASpawnerCommand command = new StealASpawnerCommand(plugin.configManager(), plugin.messageManager(), database,
                new CapturingLog().log(), Clock.fixed(NOW, ZoneOffset.UTC));

        run(command, server.getConsoleSender(), "database", "status");

        assertEquals(0, database.operations);
        assertTrue(drain(server.getConsoleSender()).size() > 1);
    }

    private static final class FakeDatabase implements DatabaseService {
        private final DatabaseHealth health;
        private int operations;

        private FakeDatabase(DatabaseHealth health) {
            this.health = health;
        }

        @Override
        public DatabaseState state() {
            return health.state();
        }

        @Override
        public <T> CompletableFuture<T> supplyAsync(SqlWork<T> work) {
            operations++;
            return CompletableFuture.failedFuture(new UnsupportedOperationException());
        }

        @Override
        public <T> CompletableFuture<T> transactionAsync(SqlWork<T> work) {
            operations++;
            return CompletableFuture.failedFuture(new UnsupportedOperationException());
        }

        @Override
        public Executor serverThread() {
            return Runnable::run;
        }

        @Override
        public DatabaseHealth health() {
            return health;
        }
    }
}
