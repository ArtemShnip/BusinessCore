package ru.artemshnip.businesscore.model;

import java.util.Objects;

/**
 * Тип бизнеса из types.yml.
 *
 * @param id                идентификатор типа
 * @param displayName       отображаемое название (поддерживает MiniMessage)
 * @param ownerSharePercent доля комиссии владельцу, %
 * @param taxPercent        доля комиссии в налоговый аккаунт, %
 */
public record BusinessType(String id, String displayName, double ownerSharePercent, double taxPercent) {

    public BusinessType {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
    }
}
