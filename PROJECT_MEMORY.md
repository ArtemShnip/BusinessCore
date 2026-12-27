# Project Memory
Last updated: 2026-12-26

## Stack
- Java: 25 | Paper API: 26.2.build.135-stable | Build: Maven (mvn -q clean package)
- api-version в paper-plugin.yml: '26.2' (совпадает с paper-api)
- Зависимости: PlayerPoints 3.3.5 (required), PlaceholderAPI 2.11.6 (soft), CasinoRoulette (soft), Citizens (soft)
- Репозитории: papermc, https://repo.rosewooddev.io/repository/public/ (PlayerPoints), extendedclip (PAPI)
- Локальный Maven: C:\Tools\apache-maven-3.10.3\bin\mvn.cmd; JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot

## Modules
- BusinessCore (ru.artemshnip.businesscore) — универсальный плагин бизнесов: владельцы, сейфы, продажа между игроками

## Structure
- BusinessCore.java — главный класс: lifecycle, сервисы, планировщики, команды, слушатели, автосохранение
- commands/BusinessCommand.java — /business через Brigadier, suggestions, проверка прав в обработчиках
- listeners/GuiListener.java — клики и drag в GUI; ChatListener.java — ввод цены в чате
- listeners/PlayerQuitListener.java — сброс ввода; CasinoCommissionListener.java — рефлексивная привязка события комиссии
- config/ConfigManager.java — config.yml, валидация, formatAmount(double)
- config/LocaleManager.java — lang/ru_RU.yml, MiniMessage, автодополнение ключей, send(CommandSender, key, TagResolver...)
- config/YamlSupport.java — loadResource/loadFile, mergeMissing (без перезаписи правок админа)
- model/Business.java — volatile-поля, SERVER_OWNER="SERVER", setOwner/addSafeBalance
- model/BusinessIds.java — ^[a-z0-9_]{1,32}$; model/BusinessType.java — record(id, displayName, ownerSharePercent, taxPercent)
- storage/AsyncYamlFile.java — single-thread Executor + CompletableFuture, .tmp -> ATOMIC_MOVE, flushSync()
- storage/BusinessStorage.java / TypeStorage.java — ConcurrentHashMap, snapshot(), markDirtyAndScheduleSave(), flushSync()
- services/EconomyService.java — PlayerPoints (int-суммы), creditTax/flushPendingTax/ensureTaxAccount (async)
- services/BusinessService.java — сделки, 6-шаговая смена владельца, addCommission(businessId, amount), processInactiveBusinesses()/forceSellToServer()
- services/GuiService.java — 2-уровневое GUI, MenuHolder(type, businessId, page, realtor) implements InventoryHolder; openRealtorMenu()
- services/InputService.java — ввод цены в чат (AsyncChatEvent) + Folia-таймаут
- services/PlaceholderService.java — регистрация BusinessPlaceholderExpansion
- placeholder/BusinessPlaceholderExpansion.java — %business_<id>_owner|_balance|_price|_type|_name%


## Commands
- /business collect <id>, /business menu [id], /business realtor menu — игрокам
- /business realtor open <player> — только ConsoleCommandSender (через NPC Citizens)
- /business create|delete|list|info|setowner|setprice|reload|givemoney — permission business.admin

## Key Decisions
- [2026-12-27] Автопродажа бизнеса серверу: config.yml inactive_sell_days (по умолчанию 14, <=0 — отключено); Business.lastCollectAt (businesses.yml last_collect_at) обновляется при collect/смене владельца/создании; проверка раз в 5 минут (BusinessCore.startInactivityTask), выплата сейфа + server_sell_price владельцу
- [2026-12-27] Меню риелтора (/business realtor menu|open) отличается от /business menu флагом realtor в MenuHolder: внизу справа (size-1) иконка CLOCK с лором про 2 недели; кнопка next перенесена на size-3
- [2026-12-27] Кнопка «Забрать прибыль» полностью убрана из GUI (/business menu и меню риелтора); забор прибыли остаётся только командой /business collect <id>
- [2026-12-27] Лимит бизнесов на игрока: config.yml max_businesses_per_player (по умолчанию 1, <=0 — без лимита), проверка в BusinessService.buyFromServer/buyFromPlayer, сообщение error.business-limit-reached
- [2026-12-25] Paper 26: только getGlobalRegionScheduler()/getAsyncScheduler(), Bukkit.getScheduler() не используется
- [2026-12-26] CasinoRoulette теперь сам эмитит ru.stepanyaa.casinoRoulette.events.CasinoCommissionEvent при обмене фишек (buy/sell, ключ settings.business_id, по умолчанию casino_main); рефлексивная привязка по FQCN из config.yml (casino.event_classes) сохранена для совместимости
- [2026-12-25] PlayerPoints работает с int; дробная часть налога накапливается в BusinessService.taxRemainder
- [2026-12-25] Налоговый аккаунт создаётся вручную (/points account create SERVER_TAX); при отсутствии — отложенное перечисление + warn в лог
- [2026-12-25] События чата: io.papermc.paper.event.player.AsyncChatEvent (не PlayerChatEvent)
- [2026-12-25] Регистрация слушателя стороннего события: HandlerList.register(new RegisteredListener(...)) + bake()
- [2026-12-25] Ввод цены: AsyncChatEvent отменяется, обработка на main thread; "отмена"/"cancel" сбрасывает ввод
- [2026-12-25] Каждая сделка сначала проверяет payoutSafeToOwner() — при неудаче платёжа операция отменяется
- [2026-12-25] Класс события казино ищется во всех classloader'ах плагинов; повторная попытка по PluginEnableEvent

## Recent Changes
- [2026-12-27] Добавлена автопродажа бизнеса серверу через 14 дней без забора прибыли (inactive_sell_days, last_collect_at, задача раз в 5 минут)
- [2026-12-27] В меню риелтора добавлена иконка-подсказка внизу справа (size-1), next перенесён на size-3; флаг realtor возвращён в MenuHolder
- [2026-12-27] Кнопка «Забрать прибыль» убрана из обычного /business menu и меню риелтора (GuiService); /business collect сохранён
- [2026-12-27] Добавлен лимит бизнесов у игрока: max_businesses_per_player, BusinessStorage.countByOwner, error.business-limit-reached
- [2026-12-26] Интеграция с казино: CasinoRoulette эмитит CasinoCommissionEvent; BusinessCore получает комиссию через существующий CasinoCommissionListener

## Skill execution context
Base directory: C:\Users\tjoma\.koda\skills\minecraft
Use absolute paths only for terminal script execution.
Do not run relative commands like `python3 scripts/...` from the current working directory.
Read supporting files with `read_file` using the absolute paths listed below.
