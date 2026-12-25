package ru.artemshnip.businesscore.placeholder;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.model.Business;
import ru.artemshnip.businesscore.model.BusinessType;

/**
 * Расширение PlaceholderAPI: {@code %business_<id>_owner|_balance|_price|_type|_name%}.
 * Данные читаются напрямую из хранилища, поэтому всегда актуальны.
 */
public final class BusinessPlaceholderExpansion extends PlaceholderExpansion {

    private static final String[] SUFFIXES = {"_owner", "_balance", "_price", "_type", "_name"};

    private final BusinessCore plugin;

    public BusinessPlaceholderExpansion(BusinessCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "business";
    }

    @Override
    public @NotNull String getAuthor() {
        return "stepanyaa";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        String resolved = resolve(params);
        return resolved == null ? "" : resolved;
    }

    /**
     * Разбирает параметр плейсхолдера. Идентификатор бизнеса может содержать подчёркивания,
     * поэтому суффикс ищется в конце строки.
     *
     * @return значение плейсхолдера или {@code null}, если запрос не распознан
     */
    public String resolve(String params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        String normalized = params.toLowerCase(java.util.Locale.ROOT);
        for (String suffix : SUFFIXES) {
            if (normalized.endsWith(suffix) && normalized.length() > suffix.length()) {
                String businessId = normalized.substring(0, normalized.length() - suffix.length());
                return value(businessId, suffix);
            }
        }
        return null;
    }

    private String value(String businessId, String suffix) {
        Business business = plugin.getBusinessStorage().get(businessId);
        if (business == null) {
            return null;
        }
        return switch (suffix) {
            case "_owner" -> business.getOwnerName();
            case "_balance" -> plugin.getConfigManager().formatAmount(business.getSafeBalance());
            case "_price" -> plugin.getConfigManager()
                    .formatAmount(plugin.getBusinessService().currentPrice(business));
            case "_type" -> typeName(business);
            case "_name" -> business.getName();
            default -> null;
        };
    }

    private String typeName(Business business) {
        BusinessType type = plugin.getTypeStorage().get(business.getTypeId());
        return type == null ? business.getTypeId() : type.displayName();
    }
}
