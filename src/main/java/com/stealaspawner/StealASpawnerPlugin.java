package com.stealaspawner;

import com.stealaspawner.command.StealASpawnerCommand;
import com.stealaspawner.config.ConfigManager;
import com.stealaspawner.config.ConfigValidationException;
import com.stealaspawner.config.MessageKey;
import com.stealaspawner.config.MessageManager;
import com.stealaspawner.core.execution.ServerThreadExecutor;
import com.stealaspawner.core.execution.TaskScope;
import com.stealaspawner.core.lifecycle.Availability;
import com.stealaspawner.core.lifecycle.LifecycleException;
import com.stealaspawner.core.lifecycle.PluginReadiness;
import com.stealaspawner.core.lifecycle.ServiceDefinition;
import com.stealaspawner.core.lifecycle.ServiceLifecycleManager;
import com.stealaspawner.core.lifecycle.ServiceSnapshot;
import com.stealaspawner.core.service.ServiceKey;
import com.stealaspawner.core.service.ServiceRegistry;
import com.stealaspawner.database.DatabaseAvailability;
import com.stealaspawner.database.DatabaseManager;
import com.stealaspawner.database.DatabaseService;
import com.stealaspawner.logging.PluginLog;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static com.stealaspawner.config.MessageManager.placeholder;

/**
 * Entry point of Steal a Spawner and composition root: it builds the components, declares their
 * lifecycle and injects their dependencies. No gameplay logic lives here.
 *
 * <p>Being enabled for Bukkit does not mean the plugin is ready: see {@link #readiness()}.</p>
 */
public class StealASpawnerPlugin extends JavaPlugin {

    static final String CONFIGURATION = "configuration";
    static final String DATABASE = "database";
    static final String TASKS = "tasks";

    static final ServiceKey<ConfigManager> CONFIG_KEY = ServiceKey.of(CONFIGURATION, ConfigManager.class);
    static final ServiceKey<MessageManager> MESSAGES_KEY = ServiceKey.of("messages", MessageManager.class);
    static final ServiceKey<DatabaseService> DATABASE_KEY = ServiceKey.of(DATABASE, DatabaseService.class);
    static final ServiceKey<TaskScope> TASKS_KEY = ServiceKey.of(TASKS, TaskScope.class);

    private PluginLog log;
    private ServiceRegistry registry;
    private ServiceLifecycleManager lifecycle;
    private PluginReadiness readiness;
    private ConfigManager configManager;
    private MessageManager messageManager;
    private DatabaseManager databaseManager;
    private TaskScope tasks;

    @Override
    public void onEnable() {
        long begin = System.nanoTime();
        log = new PluginLog(getLogger());
        registry = new ServiceRegistry();
        lifecycle = new ServiceLifecycleManager(log);
        readiness = new PluginReadiness(this::isEnabled, lifecycle, DATABASE, List.of());
        ServerThreadExecutor serverThread = new ServerThreadExecutor(this::isEnabled,
                task -> getServer().getScheduler().runTask(this, task));
        Thread mainThread = Thread.currentThread();

        configManager = new ConfigManager(getDataFolder().toPath(), this::getResource, log);
        tasks = new TaskScope(getName(), serverThread, log);
        declareServices(serverThread, mainThread);

        try {
            lifecycle.startAll();
        } catch (LifecycleException e) {
            if (e.getCause() instanceof ConfigValidationException invalid) {
                log.severe("StealASpawner cannot start: " + invalid.errors().size()
                        + " configuration error(s), listed above. Fix the files, then restart the server.");
            } else {
                log.severe("StealASpawner cannot start: " + e.getMessage(), e.getCause());
            }
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        messageManager = new MessageManager(configManager::snapshot, log);
        registry.register(CONFIG_KEY, configManager);
        registry.register(MESSAGES_KEY, messageManager);
        registry.register(DATABASE_KEY, databaseManager);
        registry.register(TASKS_KEY, tasks);
        registry.lock();
        registerCommands();

        log.info("Services started: " + String.join(" -> ", lifecycle.startOrder())
                + " (" + Duration.ofNanos(System.nanoTime() - begin).toMillis() + " ms).");
        log.info("Readiness: " + readiness.report());
        log.info(messageManager.plain(MessageKey.PLUGIN_ENABLED, placeholder("version", getPluginMeta().getVersion())));
    }

    /**
     * Managed services, in dependency order. The database service is created only once the
     * configuration is validated; the task scope stops first so that no result is delivered while
     * the database is stopping.
     */
    private void declareServices(ServerThreadExecutor serverThread, Thread mainThread) {
        lifecycle.register(new ServiceDefinition(CONFIGURATION, Set.of(),
                configManager::load,
                configManager::shutdown,
                () -> Duration.ofSeconds(2),
                () -> configManager.isLoaded() ? Availability.AVAILABLE : Availability.unavailable("configuration not loaded")));

        lifecycle.register(new ServiceDefinition(DATABASE, Set.of(CONFIGURATION),
                () -> {
                    databaseManager = DatabaseManager.create(configManager.snapshot().database(), log, getClassLoader(),
                            serverThread, () -> Thread.currentThread() == mainThread);
                    databaseManager.start();
                },
                () -> {
                    if (databaseManager != null) {
                        databaseManager.shutdown();
                    }
                },
                // The database bounds its own shutdown; the margin only covers thread scheduling.
                () -> databaseManager == null ? Duration.ofSeconds(1) : databaseManager.shutdownBound().plusSeconds(2),
                () -> databaseManager == null ? Availability.unavailable("database not created")
                        : DatabaseAvailability.of(databaseManager.state())));

        lifecycle.register(new ServiceDefinition(TASKS, Set.of(CONFIGURATION, DATABASE),
                () -> {
                },
                tasks::close,
                () -> Duration.ofSeconds(1),
                () -> tasks.isOpen() ? Availability.AVAILABLE : Availability.unavailable("plugin stopping")));
    }

    @Override
    public void onDisable() {
        if (lifecycle != null) {
            lifecycle.stopAll();
        }
        if (registry != null) {
            registry.clear();
        }
        if (log != null) {
            log.info("StealASpawner disabled.");
        }
    }

    private void registerCommands() {
        PluginCommand command = getCommand("stealaspawner");
        if (command == null) {
            throw new IllegalStateException("Command 'stealaspawner' is missing from plugin.yml");
        }
        StealASpawnerCommand executor = new StealASpawnerCommand(registry.require(CONFIG_KEY), registry.require(MESSAGES_KEY),
                registry.require(DATABASE_KEY), log);
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    /** Configuration of the plugin. Only valid while the plugin is enabled. */
    public ConfigManager configManager() {
        return configManager;
    }

    /** Message renderer. Only valid while the plugin is enabled. */
    public MessageManager messageManager() {
        return messageManager;
    }

    /** Database access. Only valid while the plugin is enabled. */
    public DatabaseService database() {
        return databaseManager;
    }

    /** Asynchronous work of this plugin instance and delivery of results to the server thread. */
    public TaskScope tasks() {
        return tasks;
    }

    /** Readiness levels of this instance (enabled, infrastructure, database, gameplay). */
    public PluginReadiness readiness() {
        return readiness;
    }

    /** Diagnostics of the managed services, in start order. Contains no secret. */
    public List<ServiceSnapshot> services() {
        return lifecycle == null ? List.of() : lifecycle.snapshot();
    }
}
