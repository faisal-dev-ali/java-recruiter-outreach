package com.faisal.outreach.core;

import java.util.regex.Pattern;

/** Small input-cleaning helpers shared across the core. */
public final class Text {

    private static final Pattern UNSAFE_WHITESPACE = Pattern.compile("[\\s\\p{Cntrl}\\p{Zl}\\p{Zp}]+");
    private static final Pattern EMAIL = Pattern.compile(
            "^[^\\s@<>()\\[\\],;:\\\\\"]+@[^\\s@<>()\\[\\],;:\\\\\"]+\\.[^\\s@<>()\\[\\],;:\\\\\".]{2,}$");

    private Text() {
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Collapses newlines and control characters, so a value is safe inside a mail header. */
    public static String line(String value) {
        return value == null ? "" : UNSAFE_WHITESPACE.matcher(value).replaceAll(" ").trim();
    }

    /** Multi-line text with normalised line endings, cut to a maximum length. */
    public static String block(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.replace("\r\n", "\n").replace('\r', '\n').strip();
        return text.length() > max ? text.substring(0, max) : text;
    }

    public static boolean isEmail(String value) {
        return value != null && value.length() <= 254 && EMAIL.matcher(value).matches();
    }
}
