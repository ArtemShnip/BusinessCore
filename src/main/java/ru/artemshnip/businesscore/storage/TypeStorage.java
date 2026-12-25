package ru.artemshnip.businesscore.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.config.YamlSupport;
import ru.artemshnip.businesscore.model.BusinessType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Хранение типов бизнесов (types.yml).
 */
public final class TypeStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(TypeStorage.class);
    private static final String RESOURCE = "types.yml";

    private final BusinessCore plugin;
    private final Path file;
    private final AsyncYamlFile yamlFile;

    private volatile Map<String, BusinessType> types = Map.of();

    public TypeStorage(BusinessCore plugin, ExecutorService ioExecutor) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("types.yml");
        this.yamlFile = new AsyncYamlFile(file, ioExecutor, LOGGER);
    }

    /**
     * Загружает типы с диска; если файла нет — берёт значения из ресурсов JAR и сохраняет их асинхронно.
     */
    public void load() {
        boolean existed = Files.exists(file);
        YamlConfiguration config = existed
                ? YamlSupport.loadFile(file, LOGGER)
                : YamlSupport.loadResource(plugin, RESOURCE, LOGGER);
        if (config == null) {
            config = new YamlConfiguration();
        }
        parse(config);
        if (!existed) {
            saveAsync();
            LOGGER.info("Файл {} не найден — создан из ресурсов JAR ({} типов).", file.getFileName(), types.size());
        } else {
            LOGGER.info("Загружено типов бизнесов: {}", types.size());
        }
    }

    private void parse(YamlConfiguration config) {
        ConfigurationSection section = config.getConfigurationSection("types");
        Map<String, BusinessType> parsed = new LinkedHashMap<>();
        if (section == null) {
            this.types = Map.of();
            LOGGER.warn("Секция 'types' не найдена в {}", file);
            return;
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection typeSection = section.getConfigurationSection(key);
            if (typeSection == null) {
                LOGGER.warn("Некорректная запись типа '{}' в {}", key, file);
                continue;
            }
            String id = key.toLowerCase(Locale.ROOT);
            String displayName = typeSection.getString("display-name", id);
            double ownerShare = typeSection.getDouble("owner_share_percent", 0.0D);
            double tax = typeSection.getDouble("tax_percent", 0.0D);

            if (!Double.isFinite(ownerShare) || !Double.isFinite(tax)) {
                LOGGER.warn("Некорректные проценты у типа '{}' — тип пропущен", key);
                continue;
            }
            if (ownerShare < 0.0D || tax < 0.0D) {
                LOGGER.warn("Отрицательные проценты у типа '{}' — тип пропущен", key);
                continue;
            }
            if (ownerShare + tax > 100.0D + 1.0E-4D) {
                double maxTax = Math.max(0.0D, 100.0D - ownerShare);
                LOGGER.warn("Сумма долей типа '{}' больше 100% ({} + {}) — налог уменьшен до {}", key, ownerShare, tax, maxTax);
                tax = maxTax;
            }
            parsed.put(id, new BusinessType(id, displayName == null ? id : displayName, ownerShare, tax));
        }
        this.types = Map.copyOf(parsed);
    }

    public BusinessType get(String typeId) {
        if (typeId == null) {
            return null;
        }
        return types.get(typeId.toLowerCase(Locale.ROOT));
    }

    public Collection<BusinessType> all() {
        return types.values();
    }

    public int size() {
        return types.size();
    }

    /**
     * Снимок типов в виде YAML (собирается на вызывающем потоке).
     */
    public YamlConfiguration snapshot() {
        YamlConfiguration config = new YamlConfiguration();
        for (BusinessType type : types.values()) {
            String path = "types." + type.id();
            config.set(path + ".display-name", type.displayName());
            config.set(path + ".owner_share_percent", type.ownerSharePercent());
            config.set(path + ".tax_percent", type.taxPercent());
        }
        return config;
    }

    /**
     * Асинхронная запись типов. Вызывать только из основного потока.
     */
    public void saveAsync() {
        yamlFile.saveAsync(snapshot().saveToString());
    }

    /**
     * Синхронный сброс типов на диск (используется при выключении плагина).
     */
    public boolean flushSync() {
        return yamlFile.flush(snapshot().saveToString(), 5_000L);
    }
}
