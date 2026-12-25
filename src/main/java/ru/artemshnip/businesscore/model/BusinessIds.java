package ru.artemshnip.businesscore.model;

import java.util.regex.Pattern;

/**
 * Валидация идентификаторов бизнесов.
 */
public final class BusinessIds {

    public static final int MAX_LENGTH = 32;

    private static final Pattern VALID_ID = Pattern.compile("^[a-z0-9_]{1," + MAX_LENGTH + "}$");

    private BusinessIds() {
    }

    /**
     * @param id идентификатор бизнеса
     * @return {@code true}, если ID состоит только из [a-z0-9_] и его длина 1-32
     */
    public static boolean isValid(String id) {
        return id != null && VALID_ID.matcher(id).matches();
    }
}
