package com.faisal.outreach.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills {@code {{placeholder}}} and {@code {{placeholder|fallback}}} tokens.
 * A line that held only tokens which turned out empty is dropped, so an unset
 * phone number does not leave a hole in the signature.
 */
public final class TemplateRenderer {

    private static final Pattern TOKEN = Pattern.compile("\\{\\{\\s*([A-Za-z]+)\\s*(?:\\|([^{}]*))?}}");

    public record Rendered(String subject, String body, List<String> problems) {
    }

    public Rendered render(String subject, String body, Map<String, String> values) {
        Set<String> problems = new LinkedHashSet<>();
        String renderedSubject = Text.line(fill(subject, values, problems));

        List<String> lines = new ArrayList<>();
        for (String line : Text.block(body, 20_000).split("\n", -1)) {
            String filled = fill(line, values, problems);
            if (filled.isBlank() && !line.isBlank()) {
                continue;
            }
            lines.add(filled.stripTrailing());
        }
        String renderedBody = String.join("\n", lines).replaceAll("\n{3,}", "\n\n").strip();

        if (renderedSubject.isEmpty()) {
            problems.add("The subject is empty.");
        }
        if (renderedBody.isEmpty()) {
            problems.add("The message is empty.");
        }
        return new Rendered(renderedSubject, renderedBody, List.copyOf(problems));
    }

    private static String fill(String text, Map<String, String> values, Set<String> problems) {
        if (text == null) {
            return "";
        }
        Matcher m = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        int last = 0;
        while (m.find()) {
            literal.append(text, last, m.start());
            last = m.end();
            String key = m.group(1);
            String replacement;
            if (!values.containsKey(key)) {
                problems.add("Unknown placeholder {{" + key + "}}.");
                replacement = m.group();
            } else {
                replacement = values.get(key);
                if (Text.isBlank(replacement)) {
                    replacement = m.group(2) == null ? "" : m.group(2).trim();
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        literal.append(text.substring(last));
        // Checked against the template's own text, so braces inside a value are not flagged.
        if (literal.indexOf("{{") >= 0 || literal.indexOf("}}") >= 0) {
            problems.add("A placeholder is not closed properly.");
        }
        return out.toString();
    }
}
