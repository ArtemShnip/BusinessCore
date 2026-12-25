package ru.artemshnip.businesscore.services;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.config.ConfigManager;
import ru.artemshnip.businesscore.config.LocaleManager;
import ru.artemshnip.businesscore.model.Business;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ввод цены через чат: игрок закрывает GUI, вводит сумму, ввод отменяется по
 * таймауту.
 * Состояние живёт только на основном потоке (Folia-совместимо).
 */
public final class InputService {

    private final BusinessCore plugin;
    private final Map<UUID, PendingInput> pending = new ConcurrentHashMap<>();

    public InputService(BusinessCore plugin) {
        this.plugin = plugin;
    }

    /**
     * Запускает ожидание ввода цены для бизнеса.
     */
    public void startPriceInput(Player player, Business business) {
        cancel(player.getUniqueId(), true);

        long timeoutSeconds = Math.max(1L, config().getChatInputTimeoutSeconds());
        ScheduledTask task = plugin.getServer().getGlobalRegionScheduler().runDelayed(plugin, ignored -> {
            pending.remove(player.getUniqueId());
            if (player.isOnline()) {
                locale().send(player, "error.input-timeout");
            }
        }, timeoutSeconds * 20L);

        pending.put(player.getUniqueId(), new PendingInput(business.getId(), task));

        locale().send(player, "success.price-input-start",
                tag("business", business.getName()),
                tag("seconds", String.valueOf(timeoutSeconds)));
    }

    /**
     * @return {@code true}, если игрок сейчас ожидает ввода цены
     */
    public boolean hasPending(UUID uuid) {
        return uuid != null && pending.containsKey(uuid);
    }

    /**
     * Обрабатывает сообщение чата игрока, ожидающего ввода.
     *
     * @return {@code true}, если сообщение было обработано как ввод цены
     */
    public boolean handleChat(Player player, String message) {
        PendingInput input = pending.remove(player.getUniqueId());
        if (input == null) {
            return false;
        }
        input.task().cancel();

        if (message.equalsIgnoreCase("отмена") || message.equalsIgnoreCase("cancel")) {
            locale().send(player, "success.price-input-cancelled");
            return true;
        }

        Business business = plugin.getBusinessStorage().get(input.businessId());
        if (business == null) {
            locale().send(player, "error.business-not-found", tag("id", input.businessId()));
            return true;
        }
        if (!business.isOwner(player.getUniqueId())) {
            locale().send(player, "error.not-owner");
            return true;
        }

        double price;
        try {
            price = parsePrice(message);
        } catch (NumberFormatException exception) {
            locale().send(player, "error.input-invalid");
            return true;
        }
        plugin.getBusinessService().setPlayerSellPrice(player, business.getId(), price);
        return true;
    }

    /**
     * Сбрасывает ввод при выходе игрока.
     */
    public void cancelOnQuit(UUID uuid) {
        cancel(uuid, true);
    }

    /**
     * Отменяет ожидание ввода (используется при отключении/рестарте).
     */
    public void cancelAll() {
        for (UUID uuid : pending.keySet()) {
            cancel(uuid, true);
        }
        pending.clear();
    }

    private void cancel(UUID uuid, boolean cancelTask) {
        PendingInput removed = pending.remove(uuid);
        if (removed != null && cancelTask) {
            removed.task().cancel();
        }
    }

    /**
     * Парсит сумму: допускает разделители разрядов и точку как десятичный
     * разделитель.
     */
    public static double parsePrice(@NotNull String raw) {
        String cleaned = raw.trim().replace(" ", "").replace("\u00A0", "").replace("_", "");
        if (cleaned.isEmpty()) {
            throw new NumberFormatException("empty input");
        }
        double value = Double.parseDouble(cleaned.replace(',', '.'));
        if (!Double.isFinite(value)) {
            throw new NumberFormatException("not a number");
        }
        return value;
    }

    private static net.kyori.adventure.text.minimessage.tag.resolver.TagResolver tag(String key, String value) {
        return net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed(key, value == null ? "" : value);
    }

    private ConfigManager config() {
        return plugin.getConfigManager();
    }

    private LocaleManager locale() {
        return plugin.getLocaleManager();
    }

    private record PendingInput(String businessId, ScheduledTask task) {
    }
}
