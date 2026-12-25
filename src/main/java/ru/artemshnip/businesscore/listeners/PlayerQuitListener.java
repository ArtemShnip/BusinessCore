package ru.artemshnip.businesscore.listeners;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import ru.artemshnip.businesscore.BusinessCore;

/**
 * Сброс активного ввода цены при выходе игрока.
 */
public final class PlayerQuitListener implements Listener {

    private final BusinessCore plugin;

    public PlayerQuitListener(BusinessCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.getInputService().cancelOnQuit(event.getPlayer().getUniqueId());
    }
}
