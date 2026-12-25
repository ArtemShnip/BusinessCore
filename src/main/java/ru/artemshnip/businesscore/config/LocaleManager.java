package ru.artemshnip.businesscore.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Локализация на MiniMessage. Файл lang/ru_RU.yml при загрузке автоматически дополняется
 * новыми ключами из ресурсов JAR без перезаписи изменений администратора.
 */
public final class LocaleManager {

    public static final String DEFAULT_LANGUAGE = "ru_RU";

    private static final Logger LOGGER = LoggerFactory.getLogger(LocaleManager.class);
    private static final String RESOURCE_PATH = "lang/" + DEFAULT_LANGUAGE + ".yml";

    private final BusinessCore plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private volatile YamlConfiguration messages = new YamlConfiguration();
    private volatile Component prefix = Component.empty();

    public LocaleManager(BusinessCore plugin) {
        this.plugin = plugin;
    }

    /**
     * Загружает (или перезагружает) файл локализации.
     */
    public void load() {
        Path file = plugin.getDataFolder().toPath().resolve("lang").resolve(DEFAULT_LANGUAGE + ".yml");
        YamlConfiguration defaults = YamlSupport.loadResource(plugin, RESOURCE_PATH, LOGGER);
        boolean existed = Files.exists(file);
        YamlConfiguration current = existed ? YamlSupport.loadFile(file, LOGGER) : new YamlConfiguration();

        boolean changed = YamlSupport.mergeMissing(current, defaults);
        if (!existed || changed) {
            try {
                Files.createDirectories(file.getParent());
                if (existed) {
                    Path backup = file.resolveSibling(DEFAULT_LANGUAGE + ".yml.bak");
                    Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
                    LOGGER.info("Файл локализации дополнен новыми ключами, резервная копия: {}", backup.getFileName());
                }
                current.save(file.toFile());
            } catch (IOException e) {
                LOGGER.error("Не удалось сохранить файл локализации {}", file, e);
            }
        }

        this.messages = current;
        this.prefix = parse(current.getString("prefix", ""));
    }

    /**
     * @return сырая строка сообщения (MiniMessage) или {@code null}
     */
    public String raw(String key) {
        if (key == null) {
            return null;
        }
        return messages.getString(key);
    }

    /**
     * @return обычный текст (например, для описания команды) или {@code fallback}
     */
    public String plain(String key, String fallback) {
        String value = raw(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * Сообщение без префикса.
     */
    public Component get(String key, TagResolver... resolvers) {
        String raw = raw(key);
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        return miniMessage.deserialize(raw, resolvers);
    }

    /**
     * Список строк (лор GUI) без префикса.
     */
    public List<Component> getList(String key, TagResolver... resolvers) {
        List<String> lines = messages.getStringList(key);
        if (lines.isEmpty()) {
            String single = raw(key);
            if (single == null) {
                return List.of();
            }
            lines = List.of(single);
        }
        List<Component> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line == null || line.isEmpty()) {
                result.add(Component.empty());
            } else {
                result.add(miniMessage.deserialize(line, resolvers));
            }
        }
        return result;
    }

    /**
     * Отправляет сообщение с префиксом. Пустые сообщения не отправляются.
     */
    public void send(CommandSender sender, String key, TagResolver... resolvers) {
        if (sender == null) {
            return;
        }
        String raw = raw(key);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        Component message = miniMessage.deserialize(raw, resolvers);
        sender.sendMessage(Component.text().append(prefix).append(message).build());
    }

    /**
     * Отправляет сообщение без префикса. Пустые сообщения не отправляются.
     */
    public void sendRaw(CommandSender sender, String key, TagResolver... resolvers) {
        if (sender == null) {
            return;
        }
        String raw = raw(key);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        sender.sendMessage(miniMessage.deserialize(raw, resolvers));
    }

    private Component parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        return miniMessage.deserialize(raw);
    }
}
