package dev.opencollab.paletter.tools.importer.behaviour;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * The value classes of the components ({@code Movable.MovementType}, {@code Rarity.Value}, ...) that type behaviour keys:
 * {@code of(String)} gives the value of an add-on JSON string, {@code value()} the string back. By reflection, so a key
 * retyped with another value class needs nothing here.
 */
public final class ValueClasses {
    private ValueClasses() {
    }

    /** @return whether the type is a value class: a public static {@code of(String)} that returns it, and {@code value()} */
    public static boolean is(Class<?> type) {
        try {
            Method of = type.getMethod("of", String.class);
            return Modifier.isStatic(of.getModifiers()) && of.getReturnType() == type && type.getMethod("value").getReturnType() == String.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    /** @return the value of an add-on JSON string: the constant of a documented value, else an open value */
    public static Object of(Class<?> type, String value) {
        try {
            return type.getMethod("of", String.class).invoke(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException(type + " is no component value class", e);
        }
    }

    /** @return the add-on JSON string of a value */
    public static String value(Object value) {
        return (String) call(value, "value");
    }

    /** @return whether a value is one the documentation lists */
    public static boolean known(Object value) {
        return (Boolean) call(value, "isKnown");
    }

    private static Object call(Object target, String method) {
        try {
            return target.getClass().getMethod(method).invoke(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException(target.getClass() + " is no component value class", e);
        }
    }
}
