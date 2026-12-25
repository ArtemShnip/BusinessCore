package ru.artemshnip.businesscore.listeners;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.services.GuiService;

/**
 * Обработка кликов и перетаскивания в GUI бизнесов.
 */
public final class GuiListener implements Listener {

    private final BusinessCore plugin;

    public GuiListener(BusinessCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        plugin.getGuiService().handleClick(event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof GuiService.MenuHolder) {
            event.setCancelled(true);
        }
    }
}
