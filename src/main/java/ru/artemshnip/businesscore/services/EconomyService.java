package ru.artemshnip.businesscore.services;

import org.black_ixx.playerpoints.PlayerPoints;
import org.black_ixx.playerpoints.PlayerPointsAPI;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Обёртка над PlayerPoints: выдача/снятие поинтов, налоговый аккаунт и накопление неперечисленного налога.
 * Все операции с PlayerPoints выполняются на основном потоке (API генерирует Bukkit-события).
 */
public final class EconomyService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EconomyService.class);
    private static final long MISSING_ACCOUNT_WARNING_INTERVAL = 300_000L;

    private final BusinessCore plugin;

    private volatile PlayerPointsAPI api;
    private volatile String taxAccountName;
    private volatile UUID taxAccountId;
    private final AtomicInteger pendingTax = new AtomicInteger();
    private final AtomicBoolean resolving = new AtomicBoolean(false);
    private volatile long lastMissingAccountWarning;

    public EconomyService(BusinessCore plugin) {
        this.plugin = plugin;
    }

    /**
     * Инициализация: поиск PlayerPoints и налогового аккаунта.
     */
    public void init() {
        Plugin playerPoints = Bukkit.getPluginManager().getPlugin("PlayerPoints");
        if (playerPoints instanceof PlayerPoints pointsPlugin) {
            api = pointsPlugin.getAPI();
            LOGGER.info("PlayerPoints API инициализирован.");
        } else {
            api = null;
            LOGGER.error("Плагин PlayerPoints не найден — экономические операции будут недоступны!");
        }
        this.taxAccountName = plugin.getConfigManager().getTaxAccount();
        ensureTaxAccount();
    }

    /**
     * Повторная инициализация после изменения config.yml.
     */
    public void reload() {
        this.taxAccountName = plugin.getConfigManager().getTaxAccount();
        this.taxAccountId = null;
        this.resolving.set(false);
        ensureTaxAccount();
    }

    public boolean isAvailable() {
        return api != null;
    }

    public String getTaxAccountName() {
        return taxAccountName;
    }

    public int balance(UUID playerId) {
        PlayerPointsAPI api = this.api;
        if (api == null || playerId == null) {
            return 0;
        }
        try {
            return api.look(playerId);
        } catch (RuntimeException e) {
            LOGGER.error("PlayerPoints: ошибка получения баланса для {}", playerId, e);
            return 0;
        }
    }

    /**
     * @return {@code true}, если поинты выданы (или сумма равна0)
     */
    public boolean give(UUID playerId, int amount) {
        if (amount <= 0) {
            return true;
        }
        PlayerPointsAPI api = this.api;
        if (api == null || playerId == null) {
            return false;
        }
        try {
            return api.give(playerId, amount);
        } catch (RuntimeException e) {
            LOGGER.error("PlayerPoints: ошибка выдачи {} поинтов для {}", amount, playerId, e);
            return false;
        }
    }

    /**
     * @return {@code true}, если поинты списаны (или сумма равна0)
     */
    public boolean take(UUID playerId, int amount) {
        if (amount <= 0) {
            return true;
        }
        PlayerPointsAPI api = this.api;
        if (api == null || playerId == null) {
            return false;
        }
        try {
            return api.take(playerId, amount);
        } catch (RuntimeException e) {
            LOGGER.error("PlayerPoints: ошибка списания {} поинтов для {}", amount, playerId, e);
            return false;
        }
    }

    /**
     * Начисляет налог в налоговый аккаунт. Если аккаунт ещё не найден, сумма запоминается
     * и будет перечислена, как только аккаунт появится.
     */
    public void creditTax(int amount) {
        if (amount <= 0) {
            return;
        }
        pendingTax.addAndGet(amount);
        flushPendingTax();
    }

    /**
     * Перечисляет накопленный налог. Вызывается только на основном потоке.
     */
    public void flushPendingTax() {
        UUID account = taxAccountId;
        if (account == null) {
            ensureTaxAccount();
            return;
        }
        int amount = pendingTax.getAndSet(0);
        if (amount <= 0) {
            return;
        }
        if (!give(account, amount)) {
            LOGGER.error("Не удалось перечислить налог {} на аккаунт '{}' — сумма потеряна.", amount, taxAccountName);
        } else {
            LOGGER.debug("Налог {} перечислен на аккаунт '{}'.", amount, taxAccountName);
        }
    }

    /**
     * Ищет налоговый аккаунт в PlayerPoints (асинхронно, кэш не блокирует основной поток).
     */
    public void ensureTaxAccount() {
        if (taxAccountId != null) {
            return;
        }
        if (!resolving.compareAndSet(false, true)) {
            return;
        }
        final String name = taxAccountName;
        plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
            try {
                UUID account = null;
                PlayerPointsAPI api = this.api;
                if (api != null && name != null && !name.isBlank()) {
                    account = api.getAccountUUIDByName(name);
                    if (account == null) {
                        account = api.getAccountUUIDByName("*" + name);
                    }
                }
                if (account != null) {
                    taxAccountId = account;
                    LOGGER.info("Налоговый аккаунт PlayerPoints '{}' найден ({}).", name, account);
                    plugin.getServer().getGlobalRegionScheduler().run(plugin, t -> flushPendingTax());
                } else {
                    long now = System.currentTimeMillis();
                    if (now - lastMissingAccountWarning >= MISSING_ACCOUNT_WARNING_INTERVAL) {
                        lastMissingAccountWarning = now;
                        LOGGER.warn("Налоговый аккаунт PlayerPoints '{}' не найден. " +
                                "Создайте его командой: /points account create {}", name, name);
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.error("Ошибка при поиске налогового аккаунта '{}'", name, e);
            } finally {
                resolving.set(false);
            }
        });
    }

    /**
     * Логирование неперечисленного налога при выключении плагина.
     */
    public void shutdown() {
        int pending = pendingTax.getAndSet(0);
        if (pending > 0) {
            LOGGER.warn("Неперечисленный налог {} на аккаунт '{}' не был выплачен (аккаунт не найден).",
                    pending, taxAccountName);
        }
    }
}
