package com.faisal.outreach.core;

final class Csv {

    private Csv() {
    }

    /** Quotes a value and defuses spreadsheet formulas such as {@code =HYPERLINK(...)}. */
    static String cell(String value) {
        if (value == null) {
            return "\"\"";
        }
        String safe = value.replace('\r', ' ').replace('\n', ' ');
        if (!safe.isEmpty() && "=+-@\t".indexOf(safe.charAt(0)) >= 0) {
            safe = "'" + safe;
        }
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }
}
