package ru.artemshnip.businesscore.services;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.config.ConfigManager;
import ru.artemshnip.businesscore.config.LocaleManager;
import ru.artemshnip.businesscore.model.Business;
import ru.artemshnip.businesscore.model.BusinessType;
import ru.artemshnip.businesscore.storage.BusinessStorage;
import ru.artemshnip.businesscore.storage.TypeStorage;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Двухуровневое GUI: список бизнесов и адаптивное меню конкретного бизнеса.
 */
public final class GuiService {

    private static final int NAV_ROW = 9;
    private static final int NAV_SLOT_NEXT = 3;
    private static final int NAV_SLOT_REALTOR_INFO = 1;
    private static final int SLOT_BACK = 5;
    private static final int SLOT_INFO = 4;
    private static final int SLOT_PRIMARY = 10;
    private static final int SLOT_SECONDARY = 12;
    private static final int SLOT_TERTIARY = 14;
    private static final int SLOT_QUATERNARY = 16;

    private final BusinessCore plugin;

    public GuiService(BusinessCore plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------
    // Уровень 1 — список бизнесов
    // ------------------------------------------------------------------

    public void openMainMenu(Player player, int page) {
        openMainMenu(player, page, false);
    }

    /**
     * Меню риелтора: тот же список бизнесов, но с информационной иконкой
     * в правом нижнем углу.
     */
    public void openRealtorMenu(Player player, int page) {
        openMainMenu(player, page, true);
    }

    private void openMainMenu(Player player, int page, boolean realtor) {
        List<Business> businesses = storage().sorted();
        int size = config().getGuiMainSize();
        int contentSlots = size - NAV_ROW;
        int pages = Math.max(1, (int) Math.ceil(businesses.size() / (double) contentSlots));
        int safePage = Math.max(0, Math.min(page, pages - 1));

        MenuHolder holder = new MenuHolder(MenuType.MAIN, null, safePage, realtor);
        Component title = locale().get("gui.main.title",
                tag("page", String.valueOf(safePage + 1)),
                tag("pages", String.valueOf(pages)));
        Inventory inventory = Bukkit.createInventory(holder, size, title);
        holder.setInventory(inventory);
        fill(inventory, size);

        int start = safePage * contentSlots;
        for (int slot = 0; slot < contentSlots && start + slot < businesses.size(); slot++) {
            Business business = businesses.get(start + slot);
            inventory.setItem(slot, businessItem(business));
            holder.bind(slot, business.getId());
        }

        if (safePage > 0) {
            inventory.setItem(size - NAV_ROW,
                    button(Material.ARROW, "gui.main.button.prev.name", "gui.main.button.prev.lore"));
        }
        inventory.setItem(size - 5, pageIndicator(safePage + 1, pages, businesses.size()));
        if (safePage + 1 < pages) {
            inventory.setItem(size - NAV_SLOT_NEXT,
                    button(Material.ARROW, "gui.main.button.next.name", "gui.main.button.next.lore"));
        }
        if (realtor) {
            inventory.setItem(size - NAV_SLOT_REALTOR_INFO, realtorInfoItem());
        }

        player.openInventory(inventory);
    }

    // ------------------------------------------------------------------
    // Уровень 2 — меню бизнеса
    // ------------------------------------------------------------------

    public void openBusinessMenu(Player player, String businessId) {
        openBusinessMenu(player, businessId, false);
    }

    public void openBusinessMenu(Player player, String businessId, boolean realtor) {
        Business business = storage().get(businessId);
        if (business == null) {
            locale().send(player, "error.business-not-found", tag("id", String.valueOf(businessId)));
            return;
        }
        int size = config().getGuiBusinessSize();
        MenuHolder holder = new MenuHolder(MenuType.BUSINESS, business.getId(), 0, realtor);
        Component title = locale().get("gui.business.title", tag("business", business.getName()));
        Inventory inventory = Bukkit.createInventory(holder, size, title);
        holder.setInventory(inventory);
        fill(inventory, size);

        inventory.setItem(SLOT_INFO, infoItem(business));

        boolean serverOwned = business.isServerOwned();
        boolean viewerIsOwner = business.isOwner(player.getUniqueId());

        if (serverOwned) {
            if (business.getServerBuyPrice() > 0.0D) {
                inventory.setItem(SLOT_PRIMARY, buyServerItem(business, player));
            } else {
                inventory.setItem(SLOT_PRIMARY, unavailableItem("gui.business.unavailable-buy"));
            }
            inventory.setItem(SLOT_SECONDARY, typeInfoItem(business));
        } else if (viewerIsOwner) {
            inventory.setItem(SLOT_SECONDARY, setPriceItem(business));
            if (business.getServerSellPrice() > 0.0D) {
                inventory.setItem(SLOT_TERTIARY, sellServerItem(business));
            } else {
                inventory.setItem(SLOT_TERTIARY, unavailableItem("gui.business.unavailable-sell"));
            }
            if (business.getPlayerSellPrice() > 0.0D) {
                inventory.setItem(SLOT_QUATERNARY, removeSaleItem());
            }
        } else {
            if (business.getPlayerSellPrice() > 0.0D) {
                inventory.setItem(SLOT_PRIMARY, buyPlayerItem(business, player));
            } else {
                inventory.setItem(SLOT_PRIMARY, unavailableItem("gui.business.unavailable-player"));
            }
            inventory.setItem(SLOT_SECONDARY, typeInfoItem(business));
        }

        inventory.setItem(size - SLOT_BACK,
                button(Material.OAK_DOOR, "gui.main.button.back.name", "gui.main.button.back.lore"));

        player.openInventory(inventory);
    }

    // ------------------------------------------------------------------
    // Обработка кликов
    // ------------------------------------------------------------------

    public void handleClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof MenuHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getClickedInventory() instanceof Inventory clicked) || !clicked.equals(top)) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        if (holder.getType() == MenuType.MAIN) {
            handleMainClick(player, holder, slot, top.getSize());
        } else {
            handleBusinessClick(player, holder, slot, top.getSize());
        }
    }

    private void handleMainClick(Player player, MenuHolder holder, int slot, int size) {
        if (slot == size - NAV_ROW) {
            if (holder.getPage() > 0) {
                openMainMenu(player, holder.getPage() - 1, holder.isRealtor());
            }
            return;
        }
        if (slot == size - NAV_SLOT_NEXT) {
            openMainMenu(player, holder.getPage() + 1, holder.isRealtor());
            return;
        }
        if (slot == size - NAV_SLOT_REALTOR_INFO) {
            return;
        }
        String businessId = holder.getBinding(slot);
        if (businessId != null) {
            openBusinessMenu(player, businessId, holder.isRealtor());
        }
    }

    private void handleBusinessClick(Player player, MenuHolder holder, int slot, int size) {
        String businessId = holder.getBusinessId();
        Business business = storage().get(businessId);
        if (business == null) {
            locale().send(player, "error.business-not-found", tag("id", String.valueOf(businessId)));
            return;
        }
        if (slot == size - SLOT_BACK) {
            openMainMenu(player, 0, holder.isRealtor());
            return;
        }

        boolean serverOwned = business.isServerOwned();
        boolean viewerIsOwner = business.isOwner(player.getUniqueId());

        if (slot == SLOT_PRIMARY) {
            if (serverOwned) {
                if (business.getServerBuyPrice() > 0.0D) {
                    plugin.getBusinessService().buyFromServer(player, businessId);
                    reopen(player, businessId, holder.isRealtor());
                }
            } else if (!viewerIsOwner && business.getPlayerSellPrice() > 0.0D) {
                plugin.getBusinessService().buyFromPlayer(player, businessId);
                reopen(player, businessId, holder.isRealtor());
            }
            return;
        }
        if (slot == SLOT_SECONDARY) {
            if (!serverOwned && viewerIsOwner) {
                player.closeInventory();
                plugin.getInputService().startPriceInput(player, business);
            }
            return;
        }
        if (slot == SLOT_TERTIARY) {
            if (!serverOwned && viewerIsOwner && business.getServerSellPrice() > 0.0D) {
                plugin.getBusinessService().sellToServer(player, businessId);
                reopen(player, businessId, holder.isRealtor());
            }
            return;
        }
        if (slot == SLOT_QUATERNARY) {
            if (!serverOwned && viewerIsOwner && business.getPlayerSellPrice() > 0.0D) {
                plugin.getBusinessService().clearPlayerSellPrice(player, businessId);
                reopen(player, businessId, holder.isRealtor());
            }
        }
    }

    private void reopen(Player player, String businessId, boolean realtor) {
        if (!player.isOnline()) {
            return;
        }
        plugin.getServer().getGlobalRegionScheduler().run(plugin, task -> {
            if (!player.isOnline()) {
                return;
            }
            if (storage().get(businessId) != null) {
                openBusinessMenu(player, businessId, realtor);
            } else {
                openMainMenu(player, 0, realtor);
            }
        });
    }

    // ------------------------------------------------------------------
    // Предметы
    // ------------------------------------------------------------------

    private void fill(Inventory inventory, int size) {
        ItemStack filler = filler();
        for (int slot = 0; slot < size; slot++) {
            inventory.setItem(slot, filler);
        }
    }

    private ItemStack filler() {
        ItemStack item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.filler-name"));
            meta.lore(List.of());
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack businessItem(Business business) {
        BusinessType type = typeStorage().get(business.getTypeId());
        String typeName = type == null ? business.getTypeId() : type.displayName();
        ItemStack item = new ItemStack(config().getIcon(business.getTypeId()));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.main.item.name", tag("business", business.getName())));
            meta.lore(locale().getList("gui.main.item.lore",
                    tag("business", business.getName()),
                    tag("id", business.getId()),
                    tag("type", typeName),
                    tag("owner", business.getOwnerName()),
                    tag("balance", config().formatAmount(business.getSafeBalance())),
                    tag("price", config().formatAmount(plugin.getBusinessService().currentPrice(business)))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack infoItem(Business business) {
        BusinessType type = typeStorage().get(business.getTypeId());
        String typeName = type == null ? business.getTypeId() : type.displayName();
        double ownerShare = type == null ? 0.0D : type.ownerSharePercent();
        double tax = type == null ? 0.0D : type.taxPercent();

        ItemStack item = new ItemStack(config().getIcon(business.getTypeId()));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.info.name", tag("business", business.getName())));
            meta.lore(locale().getList("gui.business.info.lore",
                    tag("business", business.getName()),
                    tag("id", business.getId()),
                    tag("type", typeName),
                    tag("owner", business.getOwnerName()),
                    tag("balance", config().formatAmount(business.getSafeBalance())),
                    tag("server_buy", priceLabel(business.getServerBuyPrice())),
                    tag("server_sell", priceLabel(business.getServerSellPrice())),
                    tag("player_sell", priceLabel(business.getPlayerSellPrice())),
                    tag("owner_share", percent(ownerShare)),
                    tag("tax", percent(tax))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack typeInfoItem(Business business) {
        BusinessType type = typeStorage().get(business.getTypeId());
        String typeName = type == null ? business.getTypeId() : type.displayName();
        double ownerShare = type == null ? 0.0D : type.ownerSharePercent();
        double tax = type == null ? 0.0D : type.taxPercent();

        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.type-info.name", tag("type", typeName)));
            meta.lore(locale().getList("gui.business.type-info.lore",
                    tag("type", typeName),
                    tag("owner_share", percent(ownerShare)),
                    tag("tax", percent(tax))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buyServerItem(Business business, Player player) {
        ItemStack item = new ItemStack(Material.EMERALD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.buy-server.name"));
            meta.lore(locale().getList("gui.business.buy-server.lore",
                    tag("price", config().formatAmount(business.getServerBuyPrice())),
                    tag("balance", config().formatAmount(economy().balance(player.getUniqueId())))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buyPlayerItem(Business business, Player player) {
        int price = BusinessService.toPoints(business.getPlayerSellPrice());
        int tax = Math.max(0, Math.min(price,
                (int) Math.round(price * config().getPlayerTradeTaxPercent() / 100.0D)));

        ItemStack item = new ItemStack(Material.EMERALD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.buy-player.name"));
            meta.lore(locale().getList("gui.business.buy-player.lore",
                    tag("owner", business.getOwnerName()),
                    tag("price", config().formatAmount(price)),
                    tag("tax_percent", percent(config().getPlayerTradeTaxPercent())),
                    tag("tax", config().formatAmount(tax)),
                    tag("balance", config().formatAmount(economy().balance(player.getUniqueId())))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack setPriceItem(Business business) {
        ItemStack item = new ItemStack(Material.NAME_TAG);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.set-price.name"));
            meta.lore(locale().getList("gui.business.set-price.lore",
                    tag("price", priceLabel(business.getPlayerSellPrice()))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack sellServerItem(Business business) {
        ItemStack item = new ItemStack(Material.GOLD_INGOT);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.sell-server.name"));
            meta.lore(locale().getList("gui.business.sell-server.lore",
                    tag("price", config().formatAmount(business.getServerSellPrice()))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack removeSaleItem() {
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.business.remove-sale.name"));
            meta.lore(locale().getList("gui.business.remove-sale.lore"));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack unavailableItem(String nameKey) {
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get(nameKey + ".name"));
            meta.lore(locale().getList(nameKey + ".lore"));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack realtorInfoItem() {
        ItemStack item = new ItemStack(Material.CLOCK);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.main.realtor-info.name"));
            meta.lore(locale().getList("gui.main.realtor-info.lore",
                    tag("days", String.valueOf(config().getInactiveSellDays()))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack pageIndicator(int page, int pages, int count) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get("gui.main.page-info.name",
                    tag("page", String.valueOf(page)),
                    tag("pages", String.valueOf(pages))));
            meta.lore(locale().getList("gui.main.page-info.lore", tag("count", String.valueOf(count))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack button(Material material, String nameKey, String loreKey) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(locale().get(nameKey));
            meta.lore(locale().getList(loreKey));
            item.setItemMeta(meta);
        }
        return item;
    }

    private String priceLabel(double price) {
        return price > 0.0D ? config().formatAmount(price) : "—";
    }

    private static String percent(double value) {
        if (value == Math.rint(value)) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    private static TagResolver tag(String key, String value) {
        return Placeholder.unparsed(key, value == null ? "" : value);
    }

    private BusinessStorage storage() {
        return plugin.getBusinessStorage();
    }

    private TypeStorage typeStorage() {
        return plugin.getTypeStorage();
    }

    private EconomyService economy() {
        return plugin.getEconomyService();
    }

    private ConfigManager config() {
        return plugin.getConfigManager();
    }

    private LocaleManager locale() {
        return plugin.getLocaleManager();
    }

    // ------------------------------------------------------------------
    // Хранитель меню
    // ------------------------------------------------------------------

    public enum MenuType {
        MAIN,
        BUSINESS
    }

    public static final class MenuHolder implements InventoryHolder {

        private final MenuType type;
        private final String businessId;
        private final int page;
        private final boolean realtor;
        private final Map<Integer, String> bindings = new HashMap<>();
        private Inventory inventory;

        public MenuHolder(MenuType type, String businessId, int page, boolean realtor) {
            this.type = type;
            this.businessId = businessId;
            this.page = page;
            this.realtor = realtor;
        }

        public void setInventory(@NotNull Inventory inventory) {
            this.inventory = inventory;
        }

        public void bind(int slot, String businessId) {
            bindings.put(slot, businessId);
        }

        public String getBinding(int slot) {
            return bindings.get(slot);
        }

        public MenuType getType() {
            return type;
        }

        public String getBusinessId() {
            return businessId;
        }

        public int getPage() {
            return page;
        }

        public boolean isRealtor() {
            return realtor;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
