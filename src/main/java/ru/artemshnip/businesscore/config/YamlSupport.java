package ru.artemshnip.businesscore.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Вспомогательные методы для работы с YAML-файлами.
 */
public final class YamlSupport {

    private YamlSupport() {
    }

    /**
     * Загружает YAML из ресурсов JAR.
     *
     * @return конфигурация или {@code null}, если ресурс отсутствует/не читается
     */
    public static YamlConfiguration loadResource(Plugin plugin, String resource, Logger logger) {
        try (InputStream in = plugin.getResource(resource)) {
            if (in == null) {
                return null;
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            logger.error("Не удалось прочитать ресурс {}", resource, e);
            return null;
        }
    }

    /**
     * Загружает YAML с диска. Если файла нет или он повреждён, возвращается пустая конфигурация.
     */
    public static YamlConfiguration loadFile(Path file, Logger logger) {
        YamlConfiguration config = new YamlConfiguration();
        if (!Files.exists(file)) {
            return config;
        }
        try {
            config.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            logger.error("Не удалось загрузить файл {}", file, e);
        }
        return config;
    }

    /**
     * Дописывает в {@code target} отсутствующие ключи из {@code defaults}, не перезаписывая существующие значения.
     *
     * @return {@code true}, если были добавлены новые ключи
     */
    public static boolean mergeMissing(ConfigurationSection target, ConfigurationSection defaults) {
        if (target == null || defaults == null) {
            return false;
        }
        boolean changed = false;
        for (String key : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(key)) {
                continue;
            }
            if (!target.contains(key)) {
                target.set(key, defaults.get(key));
                changed = true;
            }
        }
        return changed;
    }
}
