package ru.artemshnip.businesscore.listeners;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.artemshnip.businesscore.BusinessCore;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Рефлексивная привязка к событию комиссии CasinoRoulette (мягкая зависимость).
 * Класс события может находиться в разных пакетах, поэтому его имя берётся из
 * {@code casino.event_classes} в config.yml. Событие может вызываться
 * асинхронно —
 * начисление комиссии всегда переносится на основной поток через глобальный
 * планировщик.
 */
public final class CasinoCommissionListener implements Listener {

    private static final Logger LOGGER = LoggerFactory.getLogger(CasinoCommissionListener.class);

    private static final String[] BUSINESS_ID_METHODS = { "getBusinessId", "businessId" };
    private static final String[] AMOUNT_METHODS = { "getCommissionAmount", "commissionAmount" };

    private final BusinessCore plugin;
    private final List<Registration> registrations = new ArrayList<>();

    private volatile boolean registered;
    private boolean loggedMissing;

    public CasinoCommissionListener(BusinessCore plugin) {
        this.plugin = plugin;
    }

    /**
     * Пытается найти и зарегистрировать событие комиссии. Если плагин казино ещё не
     * включён
     * или класс события не найден — попытка повторится при включении плагинов
     * (см. {@link #onPluginEnable(PluginEnableEvent)}).
     *
     * @return {@code true}, если слушатель события комиссии зарегистрирован
     */
    public boolean register() {
        if (registered) {
            return true;
        }
        for (String className : plugin.getConfigManager().getCasinoEventClasses()) {
            Class<?> eventClass = loadClass(className);
            if (eventClass == null) {
                continue;
            }
            if (!Event.class.isAssignableFrom(eventClass)) {
                LOGGER.warn("Класс '{}' из casino.event_classes не является событием Bukkit — пропущен.", className);
                continue;
            }
            Method businessIdMethod = findMethod(eventClass, BUSINESS_ID_METHODS);
            Method amountMethod = findMethod(eventClass, AMOUNT_METHODS);
            if (businessIdMethod == null || amountMethod == null) {
                LOGGER.warn("В классе '{}' не найдены методы businessId/commissionAmount — пропущен.", className);
                continue;
            }
            if (registerEvent(eventClass, businessIdMethod, amountMethod)) {
                registered = true;
                LOGGER.info("Привязано событие комиссии казино: {}", eventClass.getName());
                return true;
            }
        }
        if (!loggedMissing) {
            loggedMissing = true;
            LOGGER.info("Событие комиссии казино не найдено — доход бизнесов от казино пока отключён.");
        }
        return false;
    }

    /**
     * Плагин казино мог включиться позже BusinessCore — пробуем привязаться
     * повторно.
     */
    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        if (!registered) {
            register();
        }
    }

    private boolean registerEvent(Class<?> eventClass, Method businessIdMethod, Method amountMethod) {
        try {
            Method handlerListMethod = eventClass.getMethod("getHandlerList");
            Object rawHandlerList = handlerListMethod.invoke(null);
            if (!(rawHandlerList instanceof HandlerList handlerList)) {
                return false;
            }
            EventExecutor executor = (listener, event) -> handleEvent(event, businessIdMethod, amountMethod);
            RegisteredListener registered = new RegisteredListener(
                    this, executor, EventPriority.MONITOR, plugin, true);
            handlerList.register(registered);
            handlerList.bake();
            registrations.add(new Registration(handlerList, registered));
            return true;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            LOGGER.error("Не удалось зарегистрировать слушатель события '{}'.", eventClass.getName(), exception);
            return false;
        }
    }

    private void handleEvent(Event event, Method businessIdMethod, Method amountMethod) {
        try {
            Object idRaw = businessIdMethod.invoke(event);
            Object amountRaw = amountMethod.invoke(event);
            if (!(idRaw instanceof String businessId) || businessId.isEmpty()) {
                return;
            }
            if (!(amountRaw instanceof Number number)) {
                return;
            }
            double amount = number.doubleValue();
            if (!Double.isFinite(amount) || amount <= 0.0D) {
                return;
            }
            plugin.getServer().getGlobalRegionScheduler().run(plugin,
                    task -> plugin.getBusinessService().addCommission(businessId, amount));
        } catch (ReflectiveOperationException exception) {
            LOGGER.error("Ошибка чтения данных события комиссии CasinoRoulette.", exception);
        }
    }

    /**
     * Снимает зарегистрированные слушатели (вызывается при выключении плагина).
     */
    public void unregister() {
        registered = false;
        for (Registration registration : registrations) {
            try {
                registration.handlerList().unregister(registration.registered());
            } catch (RuntimeException exception) {
                LOGGER.warn("Не удалось снять слушатель события комиссии.", exception);
            }
        }
        registrations.clear();
    }

    /**
     * Ищет класс события в classloader BusinessCore, а затем в classloader'ах всех
     * загруженных плагинов — так плагину казино не обязательно попадать в
     * join-classpath.
     */
    private Class<?> loadClass(String className) {
        if (className == null || className.isBlank()) {
            return null;
        }
        String name = className.trim();
        ClassLoader own = plugin.getClass().getClassLoader();
        Class<?> found = tryLoad(own, name);
        if (found != null) {
            return found;
        }
        for (Plugin other : Bukkit.getPluginManager().getPlugins()) {
            ClassLoader loader = other.getClass().getClassLoader();
            if (loader == null || loader == own) {
                continue;
            }
            found = tryLoad(loader, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static Class<?> tryLoad(ClassLoader loader, String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError exception) {
            return null;
        }
    }

    private static Method findMethod(Class<?> eventClass, String[] names) {
        for (String name : names) {
            try {
                Method method = eventClass.getMethod(name);
                if (method.getParameterCount() == 0) {
                    return method;
                }
            } catch (NoSuchMethodException ignored) {
                // пробуем следующее имя
            }
        }
        return null;
    }

    private record Registration(HandlerList handlerList, RegisteredListener registered) {
    }
}
