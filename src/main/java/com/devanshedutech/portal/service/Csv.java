package com.devanshedutech.portal.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Reading and writing CSV text, to RFC 4180: quoted fields, doubled quotes, newlines inside quotes. */
public final class Csv {

    /** What pandas reads as a missing value by default. The data viewer and the notebook must agree. */
    public static final Set<String> MISSING = Set.of("", "NA", "N/A", "NaN", "nan", "null", "NULL", "None", "#N/A");

    private Csv() {}

    public static List<List<String>> parse(String text) {
        List<List<String>> rows = new ArrayList<>();
        if (text == null) return rows;
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false, any = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else quoted = false;
                } else field.append(c);
                continue;
            }
            if (c == '"') { quoted = true; any = true; }
            else if (c == ',') { row.add(field.toString()); field.setLength(0); any = true; }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                if (any || field.length() > 0) { row.add(field.toString()); rows.add(row); }
                row = new ArrayList<>();
                field.setLength(0);
                any = false;
            } else { field.append(c); any = true; }
        }
        if (any || field.length() > 0) { row.add(field.toString()); rows.add(row); }
        return rows;
    }

    public static String write(List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) out.append(',');
                out.append(quote(row.get(i)));
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static String quote(String v) {
        if (v == null) return "";
        if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) return v;
        return '"' + v.replace("\"", "\"\"") + '"';
    }

    /**
     * For a file a person will open in a spreadsheet: a cell that begins with =, +, - or @ would
     * be run as a formula, so it is written as text instead.
     */
    public static String safeForSpreadsheet(String v) {
        if (v == null || v.isEmpty()) return v;
        char first = v.charAt(0);
        boolean number = first == '-' || first == '+' ? Scoring.parseNumber(v) != null : false;
        return (first == '=' || first == '@' || first == '\t' || first == '\r' || ((first == '+' || first == '-') && !number)) ? "'" + v : v;
    }

    public static boolean isMissing(String v) {
        return v == null || MISSING.contains(v.trim());
    }
}
