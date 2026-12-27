package ru.artemshnip.businesscore.services;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.config.ConfigManager;
import ru.artemshnip.businesscore.config.LocaleManager;
import ru.artemshnip.businesscore.model.Business;
import ru.artemshnip.businesscore.model.BusinessIds;
import ru.artemshnip.businesscore.model.BusinessType;
import ru.artemshnip.businesscore.storage.BusinessStorage;
import ru.artemshnip.businesscore.storage.TypeStorage;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Основная бизнес-логика: сделки, смена владельца, начисление комиссии.
 * Все публичные методы, изменяющие данные, вызываются только на основном
 * потоке.
 */
public final class BusinessService {

    private static final Logger LOGGER = LoggerFactory.getLogger(BusinessService.class);

    public static final int MAX_NAME_LENGTH = 64;
    public static final double MAX_PRICE = Integer.MAX_VALUE;

    private final BusinessCore plugin;

    private final Set<String> warnedMissingBusinesses = ConcurrentHashMap.newKeySet();
    private final Set<String> warnedMissingTypes = ConcurrentHashMap.newKeySet();

    /** Накопленные дробные части налога (только основной поток). */
    private double taxRemainder;

    public BusinessService(BusinessCore plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------
    // Запросы
    // ------------------------------------------------------------------

    /**
     * Цена, по которой бизнес можно купить у текущего владельца.
     */
    public double currentPrice(Business business) {
        return business.isServerOwned() ? business.getServerBuyPrice() : business.getPlayerSellPrice();
    }

    public BusinessType typeOf(Business business) {
        return business == null ? null : typeStorage().get(business.getTypeId());
    }

    /**
     * Сброс кэшей предупреждений и накопленных дробей (вызывается при reload).
     */
    public void resetRuntimeState() {
        warnedMissingBusinesses.clear();
        warnedMissingTypes.clear();
        taxRemainder = 0.0D;
    }

    // ------------------------------------------------------------------
    // Игровые операции
    // ------------------------------------------------------------------

    /**
     * Забор прибыли из сейфа бизнеса (только владелец).
     */
    public boolean collect(Player player, String businessId) {
        Business business = requireBusiness(player, businessId);
        if (business == null) {
            return false;
        }
        if (business.isServerOwned() || !business.isOwner(player.getUniqueId())) {
            locale().send(player, "error.not-owner");
            return false;
        }
        double safe = business.getSafeBalance();
        int payout = (int) Math.floor(safe + 1.0E-9D);
        if (payout <= 0) {
            if (safe > 0.0D) {
                locale().send(player, "error.balance-too-small",
                        tag("business", business.getName()),
                        tag("balance", config().formatAmount(safe)));
            } else {
                locale().send(player, "error.nothing-to-collect", tag("business", business.getName()));
            }
            return false;
        }
        if (!economy().give(player.getUniqueId(), payout)) {
            locale().send(player, "error.payment-failed");
            return false;
        }
        business.setSafeBalance(Math.max(0.0D, safe - payout));
        business.setLastCollectAt(System.currentTimeMillis());
        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
        locale().send(player, "success.collected",
                tag("amount", config().formatAmount(payout)),
                tag("business", business.getName()));
        LOGGER.info("Игрок {} забрал {} из сейфа бизнеса '{}'.", player.getName(), payout, business.getId());
        return true;
    }

    /**
     * Покупка бизнеса у сервера.
     */
    public boolean buyFromServer(Player buyer, String businessId) {
        Business business = requireBusiness(buyer, businessId);
        if (business == null) {
            return false;
        }
        if (!business.isServerOwned()) {
            locale().send(buyer, "error.not-owned-by-server");
            return false;
        }
        if (!hasFreeBusinessSlot(buyer)) {
            return false;
        }
        int price = toPoints(business.getServerBuyPrice());
        if (price <= 0) {
            locale().send(buyer, "error.not-for-sale");
            return false;
        }
        int balance = economy().balance(buyer.getUniqueId());
        if (balance < price) {
            locale().send(buyer, "error.insufficient-funds",
                    tag("price", config().formatAmount(price)),
                    tag("balance", config().formatAmount(balance)));
            return false;
        }

        // 1-2. сейф старого владельца обнуляется (для сервера — просто очистка)
        if (!payoutSafeToOwner(business)) {
            locale().send(buyer, "error.payment-failed");
            return false;
        }
        // 3. финансовая сделка
        if (!economy().take(buyer.getUniqueId(), price)) {
            locale().send(buyer, "error.payment-failed");
            return false;
        }
        // 4-6. смена владельца
        applyOwner(business, buyer.getUniqueId(), buyer.getName());

        locale().send(buyer, "success.bought-from-server",
                tag("business", business.getName()),
                tag("price", config().formatAmount(price)));
        LOGGER.info("Бизнес '{}' куплен игроком {} за {}.", business.getId(), buyer.getName(), price);
        return true;
    }

    /**
     * Продажа бизнеса серверу.
     */
    public boolean sellToServer(Player seller, String businessId) {
        Business business = requireBusiness(seller, businessId);
        if (business == null) {
            return false;
        }
        if (business.isServerOwned()) {
            locale().send(seller, "error.not-for-sale");
            return false;
        }
        if (!business.isOwner(seller.getUniqueId())) {
            locale().send(seller, "error.not-owner");
            return false;
        }
        int price = toPoints(business.getServerSellPrice());
        if (price <= 0) {
            locale().send(seller, "error.server-not-buying");
            return false;
        }

        // 1-2. выплата сейфа старому владельцу (продавцу)
        if (!payoutSafeToOwner(business)) {
            locale().send(seller, "error.payment-failed");
            return false;
        }
        // 3. финансовая сделка
        if (!economy().give(seller.getUniqueId(), price)) {
            locale().send(seller, "error.payment-failed");
            return false;
        }
        // 4-6. смена владельца
        applyOwner(business, null, Business.SERVER_OWNER);

        locale().send(seller, "success.sold-to-server",
                tag("business", business.getName()),
                tag("price", config().formatAmount(price)));
        LOGGER.info("Бизнес '{}' продан серверу игроком {} за {}.", business.getId(), seller.getName(), price);
        return true;
    }

    /**
     * Покупка бизнеса у другого игрока (с налогом с продажи).
     */
    public boolean buyFromPlayer(Player buyer, String businessId) {
        Business business = requireBusiness(buyer, businessId);
        if (business == null) {
            return false;
        }
        if (business.isServerOwned()) {
            locale().send(buyer, "error.not-for-sale");
            return false;
        }
        if (business.isOwner(buyer.getUniqueId())) {
            locale().send(buyer, "error.already-owner");
            return false;
        }
        if (!hasFreeBusinessSlot(buyer)) {
            return false;
        }
        int price = toPoints(business.getPlayerSellPrice());
        if (price <= 0) {
            locale().send(buyer, "error.not-for-sale");
            return false;
        }
        int balance = economy().balance(buyer.getUniqueId());
        if (balance < price) {
            locale().send(buyer, "error.insufficient-funds",
                    tag("price", config().formatAmount(price)),
                    tag("balance", config().formatAmount(balance)));
            return false;
        }

        UUID sellerId = business.getOwner();
        String sellerName = business.getOwnerName();
        double taxPercent = config().getPlayerTradeTaxPercent();
        int tax = Math.max(0, Math.min(price, (int) Math.round(price * taxPercent / 100.0D)));
        int net = price - tax;

        // 1-2. выплата сейфа старому владельцу
        if (!payoutSafeToOwner(business)) {
            locale().send(buyer, "error.payment-failed");
            return false;
        }
        // 3. финансовая сделка с учётом налога
        if (!economy().take(buyer.getUniqueId(), price)) {
            locale().send(buyer, "error.payment-failed");
            return false;
        }
        if (!economy().give(sellerId, net)) {
            economy().give(buyer.getUniqueId(), price);
            LOGGER.error("Не удалось выплатить {} игроку {} за бизнес '{}' — платёж возвращён покупателю.",
                    net, sellerId, business.getId());
            locale().send(buyer, "error.payment-failed");
            return false;
        }
        if (tax > 0) {
            economy().creditTax(tax);
        }
        // 4-6. смена владельца
        applyOwner(business, buyer.getUniqueId(), buyer.getName());

        locale().send(buyer, "success.bought-from-player",
                tag("business", business.getName()),
                tag("seller", sellerName),
                tag("price", config().formatAmount(price)));
        Player seller = Bukkit.getPlayer(sellerId);
        if (seller != null) {
            locale().send(seller, "success.sold-to-player",
                    tag("business", business.getName()),
                    tag("buyer", buyer.getName()),
                    tag("price", config().formatAmount(price)),
                    tag("tax", config().formatAmount(tax)),
                    tag("net", config().formatAmount(net)));
        }
        LOGGER.info("Бизнес '{}' продан {} игроку {} за {} (налог {}).",
                business.getId(), sellerName, buyer.getName(), price, tax);
        return true;
    }

    /**
     * Установка цены продажи бизнеса другому игроку (ввод цены в чате).
     */
    public boolean setPlayerSellPrice(Player owner, String businessId, double price) {
        Business business = requireBusiness(owner, businessId);
        if (business == null) {
            return false;
        }
        if (!business.isOwner(owner.getUniqueId())) {
            locale().send(owner, "error.not-owner");
            return false;
        }
        if (!Double.isFinite(price) || price < 0.0D) {
            locale().send(owner, "error.negative-number");
            return false;
        }
        if (price > MAX_PRICE) {
            locale().send(owner, "error.price-too-high", tag("max", config().formatAmount(MAX_PRICE)));
            return false;
        }
        if (price <= 0.0D) {
            return removePrice(owner, business);
        }
        business.setPlayerSellPrice(price);
        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
        locale().send(owner, "success.price-set",
                tag("business", business.getName()),
                tag("price", config().formatAmount(price)));
        return true;
    }

    /**
     * Снятие бизнеса с продажи игрокам.
     */
    public boolean clearPlayerSellPrice(Player owner, String businessId) {
        Business business = requireBusiness(owner, businessId);
        if (business == null) {
            return false;
        }
        return removePrice(owner, business);
    }

    private boolean removePrice(Player owner, Business business) {
        if (!business.isOwner(owner.getUniqueId())) {
            locale().send(owner, "error.not-owner");
            return false;
        }
        if (business.getPlayerSellPrice() <= 0.0D) {
            locale().send(owner, "error.not-for-sale");
            return false;
        }
        business.setPlayerSellPrice(0.0D);
        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
        locale().send(owner, "success.price-removed", tag("business", business.getName()));
        return true;
    }

    // ------------------------------------------------------------------
    // Административные операции
    // ------------------------------------------------------------------

    public boolean createBusiness(CommandSender sender, String businessId, String typeId, String name) {
        if (!BusinessIds.isValid(businessId)) {
            locale().send(sender, "error.invalid-id", tag("id", String.valueOf(businessId)));
            return false;
        }
        if (storage().exists(businessId)) {
            locale().send(sender, "error.business-exists", tag("id", businessId));
            return false;
        }
        BusinessType type = typeStorage().get(typeId);
        if (type == null) {
            locale().send(sender, "error.type-not-found", tag("type", String.valueOf(typeId)));
            return false;
        }
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            locale().send(sender, "error.invalid-name");
            return false;
        }
        if (trimmedName.length() > MAX_NAME_LENGTH) {
            locale().send(sender, "error.name-too-long", tag("max", String.valueOf(MAX_NAME_LENGTH)));
            return false;
        }

        Business business = new Business(businessId, type.id(), trimmedName,
                null, Business.SERVER_OWNER, 0.0D, 0.0D, 0.0D, 0.0D, System.currentTimeMillis());
        storage().put(business);
        storage().markDirtyAndScheduleSave();
        locale().send(sender, "success.created", tag("id", businessId));
        LOGGER.info("Бизнес '{}' создан администратором {} (тип '{}').", businessId, sender.getName(), type.id());
        return true;
    }

    public boolean deleteBusiness(CommandSender sender, String businessId) {
        Business business = requireBusiness(sender, businessId);
        if (business == null) {
            return false;
        }
        if (!payoutSafeToOwner(business)) {
            locale().send(sender, "error.payment-failed");
            return false;
        }
        storage().remove(businessId);
        storage().markDirtyAndScheduleSave();
        locale().send(sender, "success.deleted", tag("id", businessId));
        LOGGER.info("Бизнес '{}' удалён администратором {}.", businessId, sender.getName());
        return true;
    }

    /**
     * Смена владельца: {@code target} — имя игрока или {@code SERVER}.
     */
    public boolean setOwner(CommandSender sender, String businessId, String target) {
        Business business = requireBusiness(sender, businessId);
        if (business == null) {
            return false;
        }
        UUID newOwner;
        String newOwnerName;
        if (Business.SERVER_OWNER.equalsIgnoreCase(target)) {
            newOwner = null;
            newOwnerName = Business.SERVER_OWNER;
        } else {
            Player player = Bukkit.getPlayerExact(target);
            if (player == null) {
                locale().send(sender, "error.player-not-found", tag("player", String.valueOf(target)));
                return false;
            }
            newOwner = player.getUniqueId();
            newOwnerName = player.getName();
        }
        if (Objects.equals(business.getOwner(), newOwner)) {
            locale().send(sender, "error.same-owner");
            return false;
        }
        if (!payoutSafeToOwner(business)) {
            locale().send(sender, "error.payment-failed");
            return false;
        }
        applyOwner(business, newOwner, newOwnerName);
        locale().send(sender, "success.owner-set",
                tag("id", businessId),
                tag("owner", newOwnerName));
        LOGGER.info("Владелец бизнеса '{}' изменён на {} администратором {}.",
                businessId, newOwnerName, sender.getName());
        return true;
    }

    public boolean setServerPrice(CommandSender sender, String businessId, boolean buy, double amount) {
        Business business = requireBusiness(sender, businessId);
        if (business == null) {
            return false;
        }
        if (!Double.isFinite(amount) || amount < 0.0D) {
            locale().send(sender, "error.negative-number");
            return false;
        }
        if (amount > MAX_PRICE) {
            locale().send(sender, "error.price-too-high", tag("max", config().formatAmount(MAX_PRICE)));
            return false;
        }
        if (buy) {
            business.setServerBuyPrice(amount);
        } else {
            business.setServerSellPrice(amount);
        }
        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
        locale().send(sender, "success.price-changed",
                tag("kind", locale().plain(buy ? "word.buy" : "word.sell", buy ? "buy" : "sell")),
                tag("id", businessId),
                tag("amount", config().formatAmount(amount)));
        return true;
    }

    public boolean giveMoney(CommandSender sender, String businessId, double amount) {
        Business business = requireBusiness(sender, businessId);
        if (business == null) {
            return false;
        }
        if (!Double.isFinite(amount) || amount <= 0.0D) {
            locale().send(sender, "error.negative-number");
            return false;
        }
        if (amount > MAX_PRICE) {
            locale().send(sender, "error.price-too-high", tag("max", config().formatAmount(MAX_PRICE)));
            return false;
        }
        business.addSafeBalance(amount);
        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
        locale().send(sender, "success.money-added",
                tag("id", businessId),
                tag("amount", config().formatAmount(amount)),
                tag("balance", config().formatAmount(business.getSafeBalance())));
        LOGGER.info("Администратор {} добавил {} в сейф бизнеса '{}'.", sender.getName(), amount, businessId);
        return true;
    }

    // ------------------------------------------------------------------
    // Доход от CasinoRoulette
    // ------------------------------------------------------------------

    /**
     * Начисление комиссии: {@code owner_share_percent} уходит в сейф владельца,
     * {@code tax_percent} — в налоговый аккаунт. Комиссия начисляется всегда,
     * даже если владелец сам играет.
     */
    public void addCommission(String businessId, double commissionAmount) {
        if (!Double.isFinite(commissionAmount) || commissionAmount <= 0.0D) {
            return;
        }
        Business business = storage().get(businessId);
        if (business == null) {
            if (warnedMissingBusinesses.add(businessId)) {
                LOGGER.warn("Комиссия {} для неизвестного бизнеса '{}' проигнорирована.",
                        commissionAmount, businessId);
            }
            return;
        }
        BusinessType type = typeStorage().get(business.getTypeId());
        if (type == null) {
            if (warnedMissingTypes.add(business.getTypeId())) {
                LOGGER.warn("Тип '{}' бизнеса '{}' не найден в types.yml — комиссия проигнорирована.",
                        business.getTypeId(), businessId);
            }
            return;
        }

        double ownerShare = commissionAmount * type.ownerSharePercent() / 100.0D;
        double taxShare = commissionAmount * type.taxPercent() / 100.0D;
        if (ownerShare > 0.0D) {
            business.addSafeBalance(ownerShare);
        }

        // дробные части налога накапливаются, чтобы не терять копейки
        taxRemainder += taxShare;
        int taxPoints = (int) Math.floor(taxRemainder + 1.0E-9D);
        taxRemainder -= taxPoints;
        if (taxPoints > 0) {
            economy().creditTax(taxPoints);
        }

        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
        LOGGER.debug("Комиссия {} для '{}': {} в сейф, {} налога.",
                commissionAmount, businessId, ownerShare, taxPoints);
    }

    // ------------------------------------------------------------------
    // Автопродажа неактивных бизнесов
    // ------------------------------------------------------------------

    /**
     * Проверяет бизнесы, владельцы которых не забирали прибыль из сейфа дольше
     * настроенного срока, и автоматически продаёт такие бизнесы серверу.
     * Вызывается только на основном потоке (по таймеру).
     */
    public void processInactiveBusinesses() {
        int days = config().getInactiveSellDays();
        if (days <= 0) {
            return;
        }
        long threshold = days * 24L * 60L * 60L * 1000L;
        long now = System.currentTimeMillis();
        for (Business business : storage().all()) {
            if (business.isServerOwned()) {
                continue;
            }
            long lastCollectAt = business.getLastCollectAt();
            if (lastCollectAt <= 0L) {
                business.setLastCollectAt(now);
                storage().markDirtyAndScheduleSave();
                continue;
            }
            if (now - lastCollectAt < threshold) {
                continue;
            }
            forceSellToServer(business, days);
        }
    }

    /**
     * Принудительная продажа бизнеса серверу (за неактивность владельца):
     * владельцу выплачивается сейф и цена выкупа сервером (если установлена),
     * бизнес переходит серверу.
     */
    private void forceSellToServer(Business business, int days) {
        UUID owner = business.getOwner();
        if (owner == null) {
            return;
        }
        String ownerName = business.getOwnerName();

        // 1-2. выплата сейфа владельцу
        if (!payoutSafeToOwner(business)) {
            LOGGER.warn("Автопродажа бизнеса '{}' отложена: не удалось выплатить сейф владельцу {}.",
                    business.getId(), owner);
            return;
        }
        // 3. выплата цены выкупа сервером (если установлена)
        int price = toPoints(business.getServerSellPrice());
        if (price > 0 && !economy().give(owner, price)) {
            LOGGER.warn("Не удалось выплатить {} за автопродажу бизнеса '{}' владельцу {}.",
                    price, business.getId(), owner);
        }
        // 4-6. смена владельца
        applyOwner(business, null, Business.SERVER_OWNER);

        Player onlineOwner = Bukkit.getPlayer(owner);
        if (onlineOwner != null) {
            locale().send(onlineOwner, "success.auto-sold-inactive",
                    tag("business", business.getName()),
                    tag("days", String.valueOf(days)));
        }
        LOGGER.info("Бизнес '{}' автоматически продан серверу: владелец {} ({}) не забирал прибыль {} дн.",
                business.getId(), ownerName, owner, days);
    }

    // ------------------------------------------------------------------
    // Смена владельца
    // ------------------------------------------------------------------

    /**
     * Шаги1-2 смены владельца: выплата сейфа старому владельцу и его обнуление.
     * Для серверного владельца сейф просто обнуляется.
     *
     * @return {@code true}, если сейф удалось опустошить
     */
    private boolean payoutSafeToOwner(Business business) {
        double safe = business.getSafeBalance();
        UUID owner = business.getOwner();
        if (owner == null) {
            business.setSafeBalance(0.0D);
            return true;
        }
        int payout = (int) Math.floor(safe + 1.0E-9D);
        if (payout <= 0) {
            business.setSafeBalance(0.0D);
            return true;
        }
        if (!economy().give(owner, payout)) {
            LOGGER.error("Не удалось выплатить {} из сейфа бизнеса '{}' владельцу {}", payout, business.getId(), owner);
            return false;
        }
        business.setSafeBalance(0.0D);
        Player onlineOwner = Bukkit.getPlayer(owner);
        if (onlineOwner != null) {
            locale().send(onlineOwner, "success.safe-paid",
                    tag("amount", config().formatAmount(payout)),
                    tag("business", business.getName()));
        }
        return true;
    }

    /**
     * Шаги4-6 смены владельца: обновить владельца, сбросить цену продажи игроку,
     * обновить плейсхолдеры.
     */
    private void applyOwner(Business business, UUID owner, String ownerName) {
        business.setOwner(owner, ownerName);
        business.setPlayerSellPrice(0.0D);
        business.setLastCollectAt(System.currentTimeMillis());
        refreshPlaceholders(business);
        storage().markDirtyAndScheduleSave();
    }

    private void refreshPlaceholders(Business business) {
        plugin.getPlaceholderService().refresh();
    }

    /**
     * Проверяет лимит бизнесов у игрока. При превышении отправляет сообщение об
     * ошибке.
     */
    private boolean hasFreeBusinessSlot(Player player) {
        int limit = config().getMaxBusinessesPerPlayer();
        if (limit <= 0) {
            return true;
        }
        int owned = storage().countByOwner(player.getUniqueId());
        if (owned >= limit) {
            locale().send(player, "error.business-limit-reached", tag("max", String.valueOf(limit)));
            return false;
        }
        return true;
    }

    private Business requireBusiness(CommandSender sender, String businessId) {
        Business business = storage().get(businessId);
        if (business == null) {
            locale().send(sender, "error.business-not-found", tag("id", String.valueOf(businessId)));
            return null;
        }
        return business;
    }

    // ------------------------------------------------------------------
    // Утилиты
    // ------------------------------------------------------------------

    /**
     * Переводит цену в целое число поинтов PlayerPoints.
     */
    public static int toPoints(double price) {
        if (!Double.isFinite(price) || price <= 0.0D) {
            return 0;
        }
        double rounded = Math.rint(price);
        return rounded >= MAX_PRICE ? (int) MAX_PRICE : (int) rounded;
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
}
