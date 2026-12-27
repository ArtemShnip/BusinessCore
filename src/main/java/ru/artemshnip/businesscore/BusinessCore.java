package ru.artemshnip.businesscore;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.plugin.java.JavaPlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.commands.BusinessCommand;
import ru.artemshnip.businesscore.config.ConfigManager;
import ru.artemshnip.businesscore.config.LocaleManager;
import ru.artemshnip.businesscore.listeners.CasinoCommissionListener;
import ru.artemshnip.businesscore.listeners.ChatListener;
import ru.artemshnip.businesscore.listeners.GuiListener;
import ru.artemshnip.businesscore.listeners.PlayerQuitListener;
import ru.artemshnip.businesscore.services.BusinessService;
import ru.artemshnip.businesscore.services.EconomyService;
import ru.artemshnip.businesscore.services.GuiService;
import ru.artemshnip.businesscore.services.InputService;
import ru.artemshnip.businesscore.services.PlaceholderService;
import ru.artemshnip.businesscore.storage.BusinessStorage;
import ru.artemshnip.businesscore.storage.TypeStorage;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Главный класс BusinessCore: только жизненный цикл, инициализация сервисов,
 * регистрация команд/слушателей и автосохранение.
 */
public final class BusinessCore extends JavaPlugin {

    private static final Logger LOGGER = LoggerFactory.getLogger(BusinessCore.class);

    private ExecutorService ioExecutor;
    private ConfigManager configManager;
    private LocaleManager localeManager;
    private TypeStorage typeStorage;
    private BusinessStorage businessStorage;
    private EconomyService economyService;
    private BusinessService businessService;
    private GuiService guiService;
    private InputService inputService;
    private PlaceholderService placeholderService;
    private CasinoCommissionListener casinoListener;
    private volatile ScheduledTask autosaveTask;
    private volatile ScheduledTask inactivityTask;

    @Override
    public void onEnable() {
        long started = System.currentTimeMillis();

        this.ioExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "BusinessCore-IO");
            thread.setDaemon(true);
            return thread;
        });

        this.configManager = new ConfigManager(this);
        this.configManager.load();

        this.localeManager = new LocaleManager(this);
        this.localeManager.load();

        this.typeStorage = new TypeStorage(this, ioExecutor);
        this.typeStorage.load();

        this.businessStorage = new BusinessStorage(this, ioExecutor);
        this.businessStorage.load();

        this.economyService = new EconomyService(this);
        this.economyService.init();

        this.businessService = new BusinessService(this);
        this.guiService = new GuiService(this);
        this.inputService = new InputService(this);

        this.placeholderService = new PlaceholderService(this);
        this.placeholderService.init();

        registerListeners();
        registerCommands();
        startAutosave();
        startInactivityTask();

        LOGGER.info("BusinessCore включён за {} мс (бизнесов: {}, типов: {}).",
                System.currentTimeMillis() - started, businessStorage.size(), typeStorage.size());
    }

    private void registerListeners() {
        getServer().getPluginManager().registerEvents(new GuiListener(this), this);
        getServer().getPluginManager().registerEvents(new ChatListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerQuitListener(this), this);

        this.casinoListener = new CasinoCommissionListener(this);
        getServer().getPluginManager().registerEvents(this.casinoListener, this);
        this.casinoListener.register();
    }

    private void registerCommands() {
        BusinessCommand command = new BusinessCommand(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> command.register(event.registrar()));
    }

    private void startAutosave() {
        long period = Math.max(30L, configManager.getAutosaveIntervalSeconds()) * 20L;
        this.autosaveTask = getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> {
            if (businessStorage != null && businessStorage.isDirty()) {
                businessStorage.saveAsync();
            }
        }, period, period);
    }

    private void restartAutosave() {
        ScheduledTask previous = this.autosaveTask;
        this.autosaveTask = null;
        if (previous != null) {
            previous.cancel();
        }
        startAutosave();
    }

    private void startInactivityTask() {
        long period = 20L * 60L * 5L;
        this.inactivityTask = getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> {
            if (businessService != null) {
                businessService.processInactiveBusinesses();
            }
        }, period, period);
    }

    private void restartInactivityTask() {
        ScheduledTask previous = this.inactivityTask;
        this.inactivityTask = null;
        if (previous != null) {
            previous.cancel();
        }
        startInactivityTask();
    }

    /**
     * Полная перезагрузка конфигурации, локализации и данных (команда /business
     * reload).
     */
    public void reloadAll() {
        businessStorage.flushSync();
        configManager.load();
        localeManager.load();
        typeStorage.load();
        businessStorage.load();
        economyService.reload();
        businessService.resetRuntimeState();
        restartCasinoListener();
        restartAutosave();
        restartInactivityTask();
    }

    private void restartCasinoListener() {
        if (casinoListener != null) {
            casinoListener.unregister();
            org.bukkit.event.HandlerList.unregisterAll(casinoListener);
        }
        casinoListener = new CasinoCommissionListener(this);
        getServer().getPluginManager().registerEvents(casinoListener, this);
        casinoListener.register();
    }

    @Override
    public void onDisable() {
        if (inputService != null) {
            inputService.cancelAll();
        }
        ScheduledTask task = this.autosaveTask;
        this.autosaveTask = null;
        if (task != null) {
            task.cancel();
        }
        ScheduledTask inactivity = this.inactivityTask;
        this.inactivityTask = null;
        if (inactivity != null) {
            inactivity.cancel();
        }
        if (casinoListener != null) {
            casinoListener.unregister();
            org.bukkit.event.HandlerList.unregisterAll(casinoListener);
            casinoListener = null;
        }
        if (businessStorage != null) {
            businessStorage.flushSync();
        }
        if (typeStorage != null) {
            typeStorage.flushSync();
        }
        if (placeholderService != null) {
            placeholderService.shutdown();
        }
        if (economyService != null) {
            economyService.shutdown();
        }
        if (ioExecutor != null) {
            ioExecutor.shutdown();
            try {
                if (!ioExecutor.awaitTermination(5L, TimeUnit.SECONDS)) {
                    ioExecutor.shutdownNow();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                ioExecutor.shutdownNow();
            }
            ioExecutor = null;
        }
        LOGGER.info("BusinessCore выключен.");
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public LocaleManager getLocaleManager() {
        return localeManager;
    }

    public TypeStorage getTypeStorage() {
        return typeStorage;
    }

    public BusinessStorage getBusinessStorage() {
        return businessStorage;
    }

    public EconomyService getEconomyService() {
        return economyService;
    }

    public BusinessService getBusinessService() {
        return businessService;
    }

    public GuiService getGuiService() {
        return guiService;
    }

    public InputService getInputService() {
        return inputService;
    }

    public PlaceholderService getPlaceholderService() {
        return placeholderService;
    }
}
