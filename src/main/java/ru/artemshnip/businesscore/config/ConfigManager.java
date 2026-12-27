package ru.artemshnip.businesscore.config;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;

import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Загрузка и хранение настроек config.yml.
 */
public final class ConfigManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigManager.class);

    private static final double DEFAULT_TRADE_TAX = 5.0D;
    private static final int DEFAULT_AUTOSAVE_SECONDS = 300;
    private static final int DEFAULT_MAX_BUSINESSES_PER_PLAYER = 1;
    private static final int DEFAULT_INACTIVE_SELL_DAYS = 14;
    private static final int DEFAULT_INPUT_TIMEOUT_SECONDS = 30;
    private static final List<String> DEFAULT_CASINO_EVENT_CLASSES = List.of(
            "ru.stepanyaa.casinoRoulette.events.CasinoCommissionEvent",
            "ru.stepanyaa.casinoRoulette.api.event.CasinoCommissionEvent",
            "ru.stepanyaa.casinoRoulette.CasinoCommissionEvent");

    private final BusinessCore plugin;

    private volatile String taxAccount = "SERVER_TAX";
    private volatile double playerTradeTaxPercent = DEFAULT_TRADE_TAX;
    private volatile int autosaveIntervalSeconds = DEFAULT_AUTOSAVE_SECONDS;
    private volatile int maxBusinessesPerPlayer = DEFAULT_MAX_BUSINESSES_PER_PLAYER;
    private volatile int inactiveSellDays = DEFAULT_INACTIVE_SELL_DAYS;
    private volatile int chatInputTimeoutSeconds = DEFAULT_INPUT_TIMEOUT_SECONDS;
    private volatile int decimals = 2;
    private volatile String groupingSeparator = " ";
    private volatile int guiMainSize = 45;
    private volatile int guiBusinessSize = 27;
    private volatile Map<String, Material> guiIcons = Map.of("default", Material.CHEST);
    private volatile List<String> casinoEventClasses = DEFAULT_CASINO_EVENT_CLASSES;

    public ConfigManager(BusinessCore plugin) {
        this.plugin = plugin;
    }

    /**
     * Загружает (или перезагружает) config.yml, дополняя его новыми ключами из
     * ресурсов JAR.
     */
    public void load() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();

        YamlConfiguration defaults = YamlSupport.loadResource(plugin, "config.yml", LOGGER);
        FileConfiguration config = plugin.getConfig();
        if (YamlSupport.mergeMissing(config, defaults)) {
            plugin.saveConfig();
        }

        String rawTaxAccount = config.getString("tax_account", "SERVER_TAX");
        this.taxAccount = rawTaxAccount == null || rawTaxAccount.isBlank() ? "SERVER_TAX" : rawTaxAccount.trim();
        this.playerTradeTaxPercent = clamp(config.getDouble("player_trade_tax_percent", DEFAULT_TRADE_TAX), 0.0D,
                100.0D);
        this.autosaveIntervalSeconds = Math.max(30,
                config.getInt("autosave_interval_seconds", DEFAULT_AUTOSAVE_SECONDS));
        this.maxBusinessesPerPlayer = config.getInt("max_businesses_per_player", DEFAULT_MAX_BUSINESSES_PER_PLAYER);
        this.inactiveSellDays = Math.max(0, config.getInt("inactive_sell_days", DEFAULT_INACTIVE_SELL_DAYS));
        this.chatInputTimeoutSeconds = Math.max(5,
                config.getInt("chat_input_timeout_seconds", DEFAULT_INPUT_TIMEOUT_SECONDS));
        this.decimals = (int) clamp(config.getInt("number_format.decimals", 2), 0, 4);

        String separator = config.getString("number_format.grouping_separator", " ");
        this.groupingSeparator = separator == null ? "" : separator;

        this.guiMainSize = normalizeSize(config.getInt("gui.main_size", 45), 18);
        this.guiBusinessSize = normalizeSize(config.getInt("gui.business_size", 27), 27);

        Map<String, Material> icons = new HashMap<>();
        ConfigurationSection iconSection = config.getConfigurationSection("gui.icons");
        if (iconSection != null) {
            for (String key : iconSection.getKeys(false)) {
                String materialName = iconSection.getString(key, "");
                Material material = materialName == null ? null : Material.matchMaterial(materialName);
                if (material == null || !material.isItem()) {
                    LOGGER.warn("Неизвестный материал иконки GUI '{}' для ключа '{}' — использован CHEST", materialName,
                            key);
                    continue;
                }
                icons.put(key.toLowerCase(Locale.ROOT), material);
            }
        }
        icons.putIfAbsent("default", Material.CHEST);
        this.guiIcons = Map.copyOf(icons);

        List<String> eventClasses = new ArrayList<>();
        for (String name : config.getStringList("casino.event_classes")) {
            if (name != null && !name.isBlank()) {
                eventClasses.add(name.trim());
            }
        }
        this.casinoEventClasses = eventClasses.isEmpty() ? DEFAULT_CASINO_EVENT_CLASSES : List.copyOf(eventClasses);
    }

    private static int normalizeSize(int value, int min) {
        int clamped = Math.max(min, Math.min(54, value));
        int multiple = (clamped / 9) * 9;
        return multiple < min ? min : multiple;
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    public String getTaxAccount() {
        return taxAccount;
    }

    public double getPlayerTradeTaxPercent() {
        return playerTradeTaxPercent;
    }

    public int getAutosaveIntervalSeconds() {
        return autosaveIntervalSeconds;
    }

    /**
     * Максимум бизнесов у одного игрока. Значение {@code <= 0} означает отсутствие
     * ограничения.
     */
    public int getMaxBusinessesPerPlayer() {
        return maxBusinessesPerPlayer;
    }

    /**
     * Через сколько дней без забора прибыли из сейфа бизнес автоматически продаётся
     * серверу. Значение {@code <= 0} отключает автопродажу.
     */
    public int getInactiveSellDays() {
        return inactiveSellDays;
    }

    public int getChatInputTimeoutSeconds() {
        return chatInputTimeoutSeconds;
    }

    public int getDecimals() {
        return decimals;
    }

    public String getGroupingSeparator() {
        return groupingSeparator;
    }

    public int getGuiMainSize() {
        return guiMainSize;
    }

    public int getGuiBusinessSize() {
        return guiBusinessSize;
    }

    public List<String> getCasinoEventClasses() {
        return casinoEventClasses;
    }

    /**
     * Материал иконки для типа бизнеса (с запасным вариантом "default").
     */
    public Material getIcon(String typeId) {
        Material material = typeId == null ? null : guiIcons.get(typeId.toLowerCase(Locale.ROOT));
        if (material == null) {
            material = guiIcons.get("default");
        }
        return material == null ? Material.CHEST : material;
    }

    /**
     * Форматирует сумму для сообщений, GUI и плейсхолдеров.
     */
    public String formatAmount(double value) {
        if (!Double.isFinite(value)) {
            return "0";
        }
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setDecimalSeparator('.');
        symbols.setGroupingSeparator(groupingSeparator.isEmpty() ? ',' : groupingSeparator.charAt(0));

        StringBuilder pattern = new StringBuilder("#,##0");
        if (decimals > 0) {
            pattern.append('.');
            pattern.append("0".repeat(decimals));
        }
        DecimalFormat format = new DecimalFormat(pattern.toString(), symbols);
        format.setRoundingMode(RoundingMode.HALF_UP);
        format.setGroupingUsed(!groupingSeparator.isEmpty());
        return format.format(value);
    }
}
