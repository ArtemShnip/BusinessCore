package ru.artemshnip.businesscore.listeners;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import ru.artemshnip.businesscore.BusinessCore;

/**
 * Ввод цены в чате: событие чата в Paper асинхронное, поэтому само сообщение
 * отменяется, а обработка переносится на основной поток через глобальный планировщик.
 */
public final class ChatListener implements Listener {

    private final BusinessCore plugin;

    public ChatListener(BusinessCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!plugin.getInputService().hasPending(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        String message = PlainTextComponentSerializer.plainText().serialize(event.message());
        plugin.getServer().getGlobalRegionScheduler().run(plugin, task -> {
            if (player.isOnline()) {
                plugin.getInputService().handleChat(player, message);
            }
        });
    }
}
