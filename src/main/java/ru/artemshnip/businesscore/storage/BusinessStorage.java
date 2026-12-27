package ru.artemshnip.businesscore.storage;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.config.YamlSupport;
import ru.artemshnip.businesscore.model.Business;
import ru.artemshnip.businesscore.model.BusinessIds;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Хранение бизнесов (businesses.yml). Данные живут в оперативной памяти,
 * на диск пишутся асинхронно и атомарно (temp-файл + rename).
 */
public final class BusinessStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(BusinessStorage.class);
    private static final String RESOURCE = "businesses.yml";
    /** Задержка отложенного сохранения после изменения данных (в тиках). */
    private static final long SAVE_DELAY_TICKS = 100L;

    private final BusinessCore plugin;
    private final Path file;
    private final AsyncYamlFile yamlFile;
    private final Map<String, Business> businesses = new ConcurrentHashMap<>();

    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean saveScheduled = new AtomicBoolean(false);

    public BusinessStorage(BusinessCore plugin, ExecutorService ioExecutor) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("businesses.yml");
        this.yamlFile = new AsyncYamlFile(file, ioExecutor, LOGGER);
    }

    /**
     * Загружает бизнесы с диска; если файла нет — берёт значения из ресурсов JAR и
     * сохраняет их асинхронно.
     */
    public void load() {
        boolean existed = Files.exists(file);
        YamlConfiguration config = existed
                ? YamlSupport.loadFile(file, LOGGER)
                : YamlSupport.loadResource(plugin, RESOURCE, LOGGER);
        if (config == null) {
            config = new YamlConfiguration();
        }
        businesses.clear();
        boolean timestampsFilled = parse(config);
        if (existed) {
            LOGGER.info("Загружено бизнесов: {}", businesses.size());
            if (timestampsFilled) {
                saveAsync();
            }
        } else {
            saveAsync();
            LOGGER.info("Файл {} не найден — создан из ресурсов JAR ({} бизнесов).", file.getFileName(),
                    businesses.size());
        }
    }

    /**
     * @return {@code true}, если у некоторых бизнесов отсутствовало время
     *         последнего сбора
     *         и оно было заполнено текущим временем
     */
    private boolean parse(YamlConfiguration config) {
        boolean timestampsFilled = false;
        for (String key : config.getKeys(false)) {
            ConfigurationSection section = config.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            if (!BusinessIds.isValid(key)) {
                LOGGER.warn("Некорректный ID бизнеса '{}' (допустимы только [a-z0-9_], длина 1-{}) — запись пропущена",
                        key, BusinessIds.MAX_LENGTH);
                continue;
            }
            String typeId = section.getString("type", "");
            if (typeId == null || typeId.isBlank()) {
                LOGGER.warn("У бизнеса '{}' не указан тип — запись пропущена", key);
                continue;
            }
            String name = section.getString("name", key);
            String ownerRaw = section.getString("owner", Business.SERVER_OWNER);

            UUID owner = null;
            String ownerName = Business.SERVER_OWNER;
            if (!Business.SERVER_OWNER.equalsIgnoreCase(ownerRaw)) {
                try {
                    owner = UUID.fromString(ownerRaw.trim());
                    ownerName = section.getString("owner_name", resolveOwnerName(owner));
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Некорректный владелец '{}' у бизнеса '{}' — бизнес считается серверным", ownerRaw,
                            key);
                }
            }

            long lastCollectAt = section.getLong("last_collect_at", 0L);
            if (lastCollectAt <= 0L) {
                lastCollectAt = System.currentTimeMillis();
                timestampsFilled = true;
            }

            Business business = new Business(
                    key,
                    typeId.toLowerCase(Locale.ROOT),
                    name == null || name.isBlank() ? key : name,
                    owner,
                    ownerName,
                    section.getDouble("server_buy_price", 0.0D),
                    section.getDouble("server_sell_price", 0.0D),
                    section.getDouble("player_sell_price", 0.0D),
                    section.getDouble("safe_balance", 0.0D),
                    lastCollectAt);
            businesses.put(key, business);
        }
        return timestampsFilled;
    }

    private static String resolveOwnerName(UUID owner) {
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(owner);
        String name = offlinePlayer.getName();
        return name != null ? name : owner.toString();
    }

    public Business get(String id) {
        return id == null ? null : businesses.get(id);
    }

    public boolean exists(String id) {
        return id != null && businesses.containsKey(id);
    }

    public void put(Business business) {
        businesses.put(business.getId(), business);
    }

    public Business remove(String id) {
        return id == null ? null : businesses.remove(id);
    }

    public Collection<Business> all() {
        return businesses.values();
    }

    /**
     * Бизнесы, отсортированные по ID (стабильный порядок для GUI и списков).
     */
    public List<Business> sorted() {
        List<Business> list = new ArrayList<>(businesses.values());
        list.sort(Comparator.comparing(Business::getId));
        return list;
    }

    public int size() {
        return businesses.size();
    }

    /**
     * Количество бизнесов, принадлежащих игроку.
     */
    public int countByOwner(UUID owner) {
        if (owner == null) {
            return 0;
        }
        int count = 0;
        for (Business business : businesses.values()) {
            if (owner.equals(business.getOwner())) {
                count++;
            }
        }
        return count;
    }

    /**
     * Снимок всех бизнесов в виде YAML (собирается на вызывающем потоке).
     */
    public YamlConfiguration snapshot() {
        YamlConfiguration config = new YamlConfiguration();
        for (Business business : sorted()) {
            String path = business.getId();
            config.set(path + ".type", business.getTypeId());
            config.set(path + ".name", business.getName());
            if (business.isServerOwned()) {
                config.set(path + ".owner", Business.SERVER_OWNER);
            } else {
                config.set(path + ".owner", business.getOwner().toString());
                config.set(path + ".owner_name", business.getOwnerName());
            }
            config.set(path + ".server_buy_price", wholeNumber(business.getServerBuyPrice())
                    ? (long) business.getServerBuyPrice()
                    : business.getServerBuyPrice());
            config.set(path + ".server_sell_price", wholeNumber(business.getServerSellPrice())
                    ? (long) business.getServerSellPrice()
                    : business.getServerSellPrice());
            config.set(path + ".player_sell_price", wholeNumber(business.getPlayerSellPrice())
                    ? (long) business.getPlayerSellPrice()
                    : business.getPlayerSellPrice());
            config.set(path + ".safe_balance", business.getSafeBalance());
            config.set(path + ".last_collect_at", business.getLastCollectAt());
        }
        return config;
    }

    private static boolean wholeNumber(double value) {
        return Double.isFinite(value) && value == Math.rint(value) && Math.abs(value) < 1.0E15D;
    }

    /**
     * Помечает данные изменёнными и планирует отложенное асинхронное сохранение.
     */
    public void markDirtyAndScheduleSave() {
        dirty.set(true);
        if (!saveScheduled.compareAndSet(false, true)) {
            return;
        }
        plugin.getServer().getGlobalRegionScheduler().runDelayed(plugin, task -> {
            saveScheduled.set(false);
            if (plugin.isEnabled() && dirty.get()) {
                saveAsync();
            }
        }, SAVE_DELAY_TICKS);
    }

    /**
     * Сохраняет данные, если они изменены (для задачи автосохранения).
     */
    public void saveIfDirty() {
        if (dirty.get()) {
            saveAsync();
        }
    }

    /**
     * Асинхронная запись бизнесов на диск. Вызывать только из основного потока.
     */
    public void saveAsync() {
        dirty.set(false);
        yamlFile.saveAsync(snapshot().saveToString());
    }

    /**
     * Синхронный сброс бизнесов на диск (используется при выключении плагина и
     * перед reload).
     */
    public boolean flushSync() {
        dirty.set(false);
        return yamlFile.flush(snapshot().saveToString(), 5_000L);
    }

    public boolean isDirty() {
        return dirty.get();
    }
}
