package com.xenithal.garuda.birdtools.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NameSanitizer {

    public enum Capiatalization {
        UNCHANGED, LOWER, UPPER, PASCAL
    }

    private static final Pattern LOWER_AFTER_UNDERSCORE_PATTERN = Pattern.compile("_([a-z0-9])");
    private static final Pattern FIRST_CHARACTER_LOWER = Pattern.compile("^([a-z])");

    static String sanitizeIdentifier(String unsanitisedIdentifier, Character defaultStartChar) {
        String ret = unsanitisedIdentifier.replaceAll("[^a-zA-Z0-9_]", "_");
        if (!ret.matches("^[a-zA-Z].*")) {
            ret = defaultStartChar + "_" + ret;
        }
        ret = ret.replaceAll("_{2,}", "_");
        return ret;
    }

    static String adaptCase(String identifier, Capiatalization capiatalization) {
        return switch (capiatalization) {
            case LOWER -> identifier.toLowerCase();
            case UPPER -> identifier.toUpperCase();
            case PASCAL -> {
                String temp = identifier.toLowerCase();

                Matcher m = LOWER_AFTER_UNDERSCORE_PATTERN.matcher(temp);
                while (m.find()) {
                    temp = temp.replaceAll("_" + m.group(1), m.group(1).toUpperCase());
                    m = LOWER_AFTER_UNDERSCORE_PATTERN.matcher(temp);
                }
                if (FIRST_CHARACTER_LOWER.matcher(temp).find()) {
                    yield Character.toUpperCase(temp.charAt(0)) + temp.substring(1);
                }
                yield temp;
            }
            case UNCHANGED -> identifier;
        };
    }

    public static String adaptCaseAndSanitizeIdentifier(String unsanitisedIdentifier,
                                                        Capiatalization capiatalization,
                                                        Character defaultStartChar) {
        return adaptCase(sanitizeIdentifier(unsanitisedIdentifier, defaultStartChar), capiatalization);
    }

    /**
     * Truncates identifiers to the specified maximum length, detecting and resolving duplicates
     * by adding numeric suffixes. This is useful for database identifiers that have length limits.
     *
     * Rules:
     * 1. No output identifier is longer than maxLength
     * 2. Every input identifier maps to exactly one output identifier
     * 3. Input identifiers are assumed to be unique
     * 4. When an input identifier is longer than maxLength, its output is exactly maxLength
     *
     * @param identifiers List of identifiers to truncate (assumed unique)
     * @param maxLength Maximum length for each identifier
     * @return Map from original identifier to truncated identifier
     */
    public Map<String, String> truncateWithDuplicateDetection(List<String> identifiers, int maxLength) {
        Map<String, String> result = new HashMap<>();
        Map<String, Integer> usedNames = new HashMap<>();

        for (String identifier : identifiers) {
            // Skip if already processed (handles duplicate inputs per rule 3)
            if (result.containsKey(identifier)) {
                continue;
            }

            String truncated;
            if (identifier.length() <= maxLength) {
                truncated = identifier;
            } else {
                // Rule 4: if longer than maxLength, output is exactly maxLength
                truncated = identifier.substring(0, maxLength);
            }

            // Resolve conflicts by adding suffixes
            String resolved = resolveConflict(truncated, usedNames, maxLength);
            result.put(identifier, resolved);
        }

        return result;
    }

    private String resolveConflict(String candidate, Map<String, Integer> usedNames, int maxLength) {
        if (!usedNames.containsKey(candidate)) {
            // No conflict, use as-is
            usedNames.put(candidate, 1);
            return candidate;
        }

        // Conflict detected - add numeric suffix
        int count = usedNames.get(candidate);
        usedNames.put(candidate, count + 1);

        String suffix = "_" + count;
        int targetBaseLength = maxLength - suffix.length();

        if (targetBaseLength <= 0) {
            throw new IllegalArgumentException("maxLength too small to accommodate suffix");
        }

        // Truncate base to make room for suffix, remove trailing underscores
        String base = candidate.substring(0, Math.min(candidate.length(), targetBaseLength));
        base = base.replaceAll("_+$", "");
        String resolved = base + suffix;

        // Recursively check if this new name also conflicts
        return resolveConflict(resolved, usedNames, maxLength);
    }
}
