package ru.artemshnip.businesscore.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Бизнес. Мутации выполняются только на основном потоке сервера,
 * чтение (в том числе из PlaceholderAPI с других потоков) безопасно благодаря
 * volatile-полям.
 */
public final class Business {

    public static final String SERVER_OWNER = "SERVER";

    private final String id;
    private final String typeId;

    private volatile String name;
    /** UUID владельца или {@code null}, если владелец — сервер. */
    private volatile UUID owner;
    private volatile String ownerName;
    private volatile double serverBuyPrice;
    private volatile double serverSellPrice;
    private volatile double playerSellPrice;
    private volatile double safeBalance;
    /** Время последнего забора прибыли из сейфа (epoch millis). */
    private volatile long lastCollectAt;

    public Business(String id, String typeId, String name, UUID owner, String ownerName,
            double serverBuyPrice, double serverSellPrice, double playerSellPrice, double safeBalance,
            long lastCollectAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        this.name = Objects.requireNonNull(name, "name");
        this.owner = owner;
        this.ownerName = owner == null ? SERVER_OWNER : (ownerName == null ? owner.toString() : ownerName);
        this.serverBuyPrice = Math.max(0.0D, serverBuyPrice);
        this.serverSellPrice = Math.max(0.0D, serverSellPrice);
        this.playerSellPrice = Math.max(0.0D, playerSellPrice);
        this.safeBalance = Math.max(0.0D, safeBalance);
        this.lastCollectAt = Math.max(0L, lastCollectAt);
    }

    public String getId() {
        return id;
    }

    public String getTypeId() {
        return typeId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    public UUID getOwner() {
        return owner;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwner(UUID owner, String ownerName) {
        this.owner = owner;
        this.ownerName = owner == null ? SERVER_OWNER : (ownerName == null ? owner.toString() : ownerName);
    }

    public boolean isServerOwned() {
        return owner == null;
    }

    public boolean isOwner(UUID playerId) {
        return playerId != null && playerId.equals(owner);
    }

    public double getServerBuyPrice() {
        return serverBuyPrice;
    }

    public void setServerBuyPrice(double serverBuyPrice) {
        this.serverBuyPrice = Math.max(0.0D, serverBuyPrice);
    }

    public double getServerSellPrice() {
        return serverSellPrice;
    }

    public void setServerSellPrice(double serverSellPrice) {
        this.serverSellPrice = Math.max(0.0D, serverSellPrice);
    }

    public double getPlayerSellPrice() {
        return playerSellPrice;
    }

    public void setPlayerSellPrice(double playerSellPrice) {
        this.playerSellPrice = Math.max(0.0D, playerSellPrice);
    }

    public double getSafeBalance() {
        return safeBalance;
    }

    public void setSafeBalance(double safeBalance) {
        this.safeBalance = Math.max(0.0D, safeBalance);
    }

    public void addSafeBalance(double amount) {
        if (amount <= 0.0D || !Double.isFinite(amount)) {
            return;
        }
        this.safeBalance = Math.max(0.0D, this.safeBalance + amount);
    }

    public long getLastCollectAt() {
        return lastCollectAt;
    }

    public void setLastCollectAt(long lastCollectAt) {
        this.lastCollectAt = Math.max(0L, lastCollectAt);
    }
}
