package br.com.tecsus.sigaubs.utils;

public final class ValidationUtils {

    private ValidationUtils() {
    }

    public static boolean attrIsNotNull(Object attr) {
        return attr instanceof String s ? !s.isEmpty() : attr != null;
    }

}
