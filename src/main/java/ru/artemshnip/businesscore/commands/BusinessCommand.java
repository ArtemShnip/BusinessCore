package ru.artemshnip.businesscore.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import ru.artemshnip.businesscore.BusinessCore;
import ru.artemshnip.businesscore.config.ConfigManager;
import ru.artemshnip.businesscore.config.LocaleManager;
import ru.artemshnip.businesscore.model.Business;
import ru.artemshnip.businesscore.model.BusinessType;
import ru.artemshnip.businesscore.services.InputService;
import ru.artemshnip.businesscore.storage.BusinessStorage;
import ru.artemshnip.businesscore.storage.TypeStorage;

import java.util.List;

/**
 * Команда /business через Paper Brigadier API.
 * Все сообщения берутся из lang/ru_RU.yml; права проверяются в обработчиках,
 * чтобы игрок без прав получал локализованный отказ.
 */
public final class BusinessCommand {

    public static final String PERMISSION_ADMIN = "business.admin";

    private final BusinessCore plugin;

    private final SuggestionProvider<CommandSourceStack> businessIdSuggestions = (context, builder) -> {
        for (Business business : storage().sorted()) {
            builder.suggest(business.getId());
        }
        return builder.buildFuture();
    };

    private final SuggestionProvider<CommandSourceStack> typeSuggestions = (context, builder) -> {
        for (BusinessType type : typeStorage().all()) {
            builder.suggest(type.id());
        }
        return builder.buildFuture();
    };

    private final SuggestionProvider<CommandSourceStack> playerSuggestions = (context, builder) -> {
        for (Player player : Bukkit.getOnlinePlayers()) {
            builder.suggest(player.getName());
        }
        return builder.buildFuture();
    };

    private final SuggestionProvider<CommandSourceStack> ownerSuggestions = (context, builder) -> {
        builder.suggest(Business.SERVER_OWNER);
        for (Player player : Bukkit.getOnlinePlayers()) {
            builder.suggest(player.getName());
        }
        return builder.buildFuture();
    };

    public BusinessCommand(BusinessCore plugin) {
        this.plugin = plugin;
    }

    /**
     * Регистрирует команду в диспетчере Paper Brigadier.
     */
    public void register(Commands commands) {
        String description = locale().plain("command.description", "Управление бизнесами");
        commands.register(build().build(), description);
    }

    private LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("business")
                .executes(context -> help(context.getSource().getSender()))
                .then(Commands.literal("menu")
                        .executes(context -> openMainMenu(context.getSource().getSender()))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests(businessIdSuggestions)
                                .executes(context -> openBusinessMenu(context.getSource().getSender(),
                                        StringArgumentType.getString(context, "id")))))
                .then(Commands.literal("collect")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests(businessIdSuggestions)
                                .executes(context -> collect(context.getSource().getSender(),
                                        StringArgumentType.getString(context, "id")))))
                .then(Commands.literal("realtor")
                        .then(Commands.literal("menu")
                                .executes(context -> openRealtorMenu(context.getSource().getSender())))
                        .then(Commands.literal("open")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests(playerSuggestions)
                                        .executes(context -> realtorOpen(context.getSource().getSender(),
                                                StringArgumentType.getString(context, "player"))))))
                .then(createCommand())
                .then(deleteCommand())
                .then(listCommand())
                .then(infoCommand())
                .then(setOwnerCommand())
                .then(setPriceCommand())
                .then(giveMoneyCommand())
                .then(reloadCommand());
    }

    // ------------------------------------------------------------------
    // Административные ветки
    // ------------------------------------------------------------------

    private LiteralArgumentBuilder<CommandSourceStack> createCommand() {
        return Commands.literal("create")
                .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("type", StringArgumentType.word())
                                .suggests(typeSuggestions)
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            CommandSender sender = context.getSource().getSender();
                                            if (!requireAdmin(sender)) {
                                                return 0;
                                            }
                                            plugin.getBusinessService().createBusiness(sender,
                                                    StringArgumentType.getString(context, "id"),
                                                    StringArgumentType.getString(context, "type"),
                                                    StringArgumentType.getString(context, "name"));
                                            return Command.SINGLE_SUCCESS;
                                        }))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> deleteCommand() {
        return Commands.literal("delete")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests(businessIdSuggestions)
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            if (!requireAdmin(sender)) {
                                return 0;
                            }
                            plugin.getBusinessService().deleteBusiness(sender,
                                    StringArgumentType.getString(context, "id"));
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    private LiteralArgumentBuilder<CommandSourceStack> listCommand() {
        return Commands.literal("list")
                .executes(context -> {
                    CommandSender sender = context.getSource().getSender();
                    if (!requireAdmin(sender)) {
                        return 0;
                    }
                    list(sender);
                    return Command.SINGLE_SUCCESS;
                });
    }

    private LiteralArgumentBuilder<CommandSourceStack> infoCommand() {
        return Commands.literal("info")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests(businessIdSuggestions)
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            if (!requireAdmin(sender)) {
                                return 0;
                            }
                            info(sender, StringArgumentType.getString(context, "id"));
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    private LiteralArgumentBuilder<CommandSourceStack> setOwnerCommand() {
        return Commands.literal("setowner")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests(businessIdSuggestions)
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(ownerSuggestions)
                                .executes(context -> {
                                    CommandSender sender = context.getSource().getSender();
                                    if (!requireAdmin(sender)) {
                                        return 0;
                                    }
                                    plugin.getBusinessService().setOwner(sender,
                                            StringArgumentType.getString(context, "id"),
                                            StringArgumentType.getString(context, "player"));
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private LiteralArgumentBuilder<CommandSourceStack> setPriceCommand() {
        return Commands.literal("setprice")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests(businessIdSuggestions)
                        .then(Commands.argument("kind", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    builder.suggest("buy");
                                    builder.suggest("sell");
                                    return builder.buildFuture();
                                })
                                .then(Commands.argument("amount", StringArgumentType.word())
                                        .executes(context -> {
                                            CommandSender sender = context.getSource().getSender();
                                            if (!requireAdmin(sender)) {
                                                return 0;
                                            }
                                            String kind = StringArgumentType.getString(context, "kind");
                                            boolean buy;
                                            if ("buy".equalsIgnoreCase(kind)) {
                                                buy = true;
                                            } else if ("sell".equalsIgnoreCase(kind)) {
                                                buy = false;
                                            } else {
                                                locale().send(sender, "error.invalid-price-kind");
                                                return 0;
                                            }
                                            String rawAmount = StringArgumentType.getString(context, "amount");
                                            double amount;
                                            try {
                                                amount = InputService.parsePrice(rawAmount);
                                            } catch (NumberFormatException exception) {
                                                locale().send(sender, "error.invalid-number",
                                                        tag("value", rawAmount));
                                                return 0;
                                            }
                                            plugin.getBusinessService().setServerPrice(sender,
                                                    StringArgumentType.getString(context, "id"), buy, amount);
                                            return Command.SINGLE_SUCCESS;
                                        }))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> giveMoneyCommand() {
        return Commands.literal("givemoney")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests(businessIdSuggestions)
                        .then(Commands.argument("amount", StringArgumentType.word())
                                .executes(context -> {
                                    CommandSender sender = context.getSource().getSender();
                                    if (!requireAdmin(sender)) {
                                        return 0;
                                    }
                                    String rawAmount = StringArgumentType.getString(context, "amount");
                                    double amount;
                                    try {
                                        amount = InputService.parsePrice(rawAmount);
                                    } catch (NumberFormatException exception) {
                                        locale().send(sender, "error.invalid-number", tag("value", rawAmount));
                                        return 0;
                                    }
                                    plugin.getBusinessService().giveMoney(sender,
                                            StringArgumentType.getString(context, "id"), amount);
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private LiteralArgumentBuilder<CommandSourceStack> reloadCommand() {
        return Commands.literal("reload")
                .executes(context -> {
                    CommandSender sender = context.getSource().getSender();
                    if (!requireAdmin(sender)) {
                        return 0;
                    }
                    plugin.reloadAll();
                    locale().send(sender, "success.reloaded");
                    return Command.SINGLE_SUCCESS;
                });
    }

    // ------------------------------------------------------------------
    // Обработчики
    // ------------------------------------------------------------------

    private int help(CommandSender sender) {
        locale().sendRaw(sender, "help.header");
        locale().sendRaw(sender, "help.player-menu");
        locale().sendRaw(sender, "help.player-realtor");
        locale().sendRaw(sender, "help.player-collect");
        if (sender.hasPermission(PERMISSION_ADMIN)) {
            locale().sendRaw(sender, "help.admin-header");
            locale().sendRaw(sender, "help.admin-create");
            locale().sendRaw(sender, "help.admin-delete");
            locale().sendRaw(sender, "help.admin-list");
            locale().sendRaw(sender, "help.admin-info");
            locale().sendRaw(sender, "help.admin-setowner");
            locale().sendRaw(sender, "help.admin-setprice");
            locale().sendRaw(sender, "help.admin-givemoney");
            locale().sendRaw(sender, "help.admin-reload");
        }
        return Command.SINGLE_SUCCESS;
    }

    private int openMainMenu(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            locale().send(sender, "error.player-only");
            return 0;
        }
        plugin.getGuiService().openMainMenu(player, 0);
        return Command.SINGLE_SUCCESS;
    }

    private int openRealtorMenu(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            locale().send(sender, "error.player-only");
            return 0;
        }
        plugin.getGuiService().openRealtorMenu(player, 0);
        return Command.SINGLE_SUCCESS;
    }

    private int openBusinessMenu(CommandSender sender, String businessId) {
        if (!(sender instanceof Player player)) {
            locale().send(sender, "error.player-only");
            return 0;
        }
        plugin.getGuiService().openBusinessMenu(player, businessId);
        return Command.SINGLE_SUCCESS;
    }

    private int collect(CommandSender sender, String businessId) {
        if (!(sender instanceof Player player)) {
            locale().send(sender, "error.player-only");
            return 0;
        }
        plugin.getBusinessService().collect(player, businessId);
        return Command.SINGLE_SUCCESS;
    }

    private int realtorOpen(CommandSender sender, String targetName) {
        if (!(sender instanceof ConsoleCommandSender)) {
            locale().send(sender, "error.console-only");
            return 0;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            locale().send(sender, "error.player-not-found", tag("player", targetName));
            return 0;
        }
        plugin.getGuiService().openRealtorMenu(target, 0);
        return Command.SINGLE_SUCCESS;
    }

    private void list(CommandSender sender) {
        List<Business> businesses = storage().sorted();
        if (businesses.isEmpty()) {
            locale().send(sender, "list.empty");
            return;
        }
        locale().sendRaw(sender, "list.header", tag("count", String.valueOf(businesses.size())));
        for (Business business : businesses) {
            BusinessType type = typeStorage().get(business.getTypeId());
            locale().sendRaw(sender, "list.entry",
                    tag("id", business.getId()),
                    tag("name", business.getName()),
                    tag("type", type == null ? business.getTypeId() : type.displayName()),
                    tag("owner", business.getOwnerName()),
                    tag("balance", config().formatAmount(business.getSafeBalance())));
        }
    }

    private void info(CommandSender sender, String businessId) {
        Business business = storage().get(businessId);
        if (business == null) {
            locale().send(sender, "error.business-not-found", tag("id", String.valueOf(businessId)));
            return;
        }
        BusinessType type = typeStorage().get(business.getTypeId());
        double ownerShare = type == null ? 0.0D : type.ownerSharePercent();
        double tax = type == null ? 0.0D : type.taxPercent();

        locale().sendRaw(sender, "info.header", tag("id", business.getId()));
        locale().sendRaw(sender, "info.type", tag("type", type == null ? business.getTypeId() : type.displayName()));
        locale().sendRaw(sender, "info.name", tag("name", business.getName()));
        locale().sendRaw(sender, "info.owner", tag("owner", business.getOwnerName()));
        locale().sendRaw(sender, "info.balance", tag("balance", config().formatAmount(business.getSafeBalance())));
        locale().sendRaw(sender, "info.server-buy-price",
                tag("price", config().formatAmount(business.getServerBuyPrice())));
        locale().sendRaw(sender, "info.server-sell-price",
                tag("price", config().formatAmount(business.getServerSellPrice())));
        locale().sendRaw(sender, "info.player-sell-price",
                tag("price", config().formatAmount(business.getPlayerSellPrice())));
        locale().sendRaw(sender, "info.share",
                tag("owner_share", percent(ownerShare)),
                tag("tax", percent(tax)));
        locale().sendRaw(sender, business.getPlayerSellPrice() > 0.0D
                ? "info.status-for-sale"
                : "info.status-not-for-sale");
    }

    private boolean requireAdmin(CommandSender sender) {
        if (sender.hasPermission(PERMISSION_ADMIN)) {
            return true;
        }
        locale().send(sender, "error.no-permission");
        return false;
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

    private ConfigManager config() {
        return plugin.getConfigManager();
    }

    private LocaleManager locale() {
        return plugin.getLocaleManager();
    }
}
