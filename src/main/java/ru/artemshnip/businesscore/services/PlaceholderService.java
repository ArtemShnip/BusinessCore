package ru.artemshnip.businesscore.services;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.placeholder.BusinessPlaceholderExpansion;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Регистрация расширения PlaceholderAPI (мягкая зависимость).
 */
public final class PlaceholderService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaceholderService.class);
    private static final String PAPI_PLUGIN = "PlaceholderAPI";

    private final BusinessCore plugin;
    private final AtomicLong updates = new AtomicLong();

    private volatile BusinessPlaceholderExpansion expansion;

    public PlaceholderService(BusinessCore plugin) {
        this.plugin = plugin;
    }

    public void init() {
        if (!isPlaceholderApiPresent()) {
            LOGGER.info("PlaceholderAPI не найден — плейсхолдеры бизнесов недоступны.");
            return;
        }
        BusinessPlaceholderExpansion created = new BusinessPlaceholderExpansion(plugin);
        try {
            if (created.register()) {
                expansion = created;
                LOGGER.info("Расширение PlaceholderAPI 'business' зарегистрировано.");
            } else {
                LOGGER.error("Не удалось зарегистрировать расширение PlaceholderAPI 'business'.");
            }
        } catch (RuntimeException exception) {
            LOGGER.error("Ошибка регистрации расширения PlaceholderAPI.", exception);
        }
    }

    public void shutdown() {
        BusinessPlaceholderExpansion current = expansion;
        expansion = null;
        if (current != null) {
            try {
                current.unregister();
            } catch (RuntimeException exception) {
                LOGGER.error("Ошибка удаления расширения PlaceholderAPI.", exception);
            }
        }
    }

    /**
     * Вызывается после изменения данных бизнеса; кэш плейсхолдеров не используется,
     * поэтому достаточно зафиксировать обновление.
     */
    public void refresh() {
        updates.incrementAndGet();
    }

    public boolean isRegistered() {
        return expansion != null;
    }

    public long getUpdateCount() {
        return updates.get();
    }

    private static boolean isPlaceholderApiPresent() {
        Plugin papi = Bukkit.getPluginManager().getPlugin(PAPI_PLUGIN);
        return papi != null && papi.isEnabled();
    }
}
