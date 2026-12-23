package com.taskflow.mcp;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import tools.jackson.databind.JsonNode;

/**
 * Typed accessors over the JSON arguments of an MCP tool call. Failures are
 * reported as {@link McpToolInputException} so the agent can correct itself.
 */
public final class ToolArgs {

    private final JsonNode node;

    public ToolArgs(JsonNode node) {
        this.node = node;
    }

    public JsonNode raw() {
        return node;
    }

    /** True when the key is present with a non-null value. */
    public boolean has(String name) {
        JsonNode value = node.get(name);
        return value != null && !value.isNull();
    }

    /** True when the key is present and explicitly set to {@code null}. */
    public boolean hasExplicitNull(String name) {
        JsonNode value = node.get(name);
        return value != null && value.isNull();
    }

    public String requiredString(String name, int minLength, int maxLength) {
        String value = optionalString(name);
        if (value == null) {
            throw invalid("'" + name + "' is required.");
        }
        value = value.trim();
        if (value.length() < minLength || value.length() > maxLength) {
            throw invalid("'" + name + "' must be between " + minLength + " and "
                    + maxLength + " characters.");
        }
        return value;
    }

    public String optionalString(String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid("'" + name + "' must be a string.");
        }
        return value.asString();
    }

    public String optionalString(String name, int maxLength) {
        String value = optionalString(name);
        if (value != null && value.length() > maxLength) {
            throw invalid("'" + name + "' must be at most " + maxLength + " characters.");
        }
        return value;
    }

    public Long requiredLong(String name) {
        Long value = optionalLong(name, 1, Long.MAX_VALUE);
        if (value == null) {
            throw invalid("'" + name + "' is required.");
        }
        return value;
    }

    public Long optionalLong(String name, long min, long max) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber()) {
            throw invalid("'" + name + "' must be an integer.");
        }
        long parsed = value.longValue();
        if (parsed < min || parsed > max) {
            throw invalid("'" + name + "' must be between " + min + " and " + max + ".");
        }
        return parsed;
    }

    public int optionalInt(String name, int min, int max, int defaultValue) {
        Long value = optionalLong(name, min, max);
        return value == null ? defaultValue : value.intValue();
    }

    public boolean optionalBoolean(String name, boolean defaultValue) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return defaultValue;
        }
        if (!value.isBoolean()) {
            throw invalid("'" + name + "' must be a boolean.");
        }
        return value.booleanValue();
    }

    public LocalDate optionalDate(String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid("'" + name + "' must be an ISO date such as 2026-03-31.");
        }
        try {
            return LocalDate.parse(value.asString());
        } catch (DateTimeParseException ex) {
            throw invalid("'" + name + "' must be an ISO date such as 2026-03-31.");
        }
    }

    public LocalDate requiredDate(String name) {
        if (optionalDate(name) == null) {
            throw invalid("'" + name + "' is required.");
        }
        return optionalDate(name);
    }

    public <E extends Enum<E>> E optionalEnum(String name, Class<E> type) {
        String value = optionalString(name);
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ex) {
            String allowed = Arrays.stream(type.getEnumConstants())
                    .map(Enum::name)
                    .collect(Collectors.joining(", "));
            throw invalid("'" + name + "' must be one of: " + allowed + ".");
        }
    }

    public JsonNode requiredArray(String name, int minItems, int maxItems) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            throw invalid("'" + name + "' is required.");
        }
        if (!value.isArray()) {
            throw invalid("'" + name + "' must be an array.");
        }
        if (value.size() < minItems || value.size() > maxItems) {
            throw invalid("'" + name + "' must contain between " + minItems + " and "
                    + maxItems + " items.");
        }
        return value;
    }

    public List<Long> requiredLongArray(String name, int minItems, int maxItems) {
        JsonNode array = requiredArray(name, minItems, maxItems);
        List<Long> values = new ArrayList<>();
        int index = 0;
        for (JsonNode item : array) {
            index++;
            if (!item.isIntegralNumber()) {
                throw invalid("'" + name + "' item " + index + " must be an integer.");
            }
            long value = item.longValue();
            if (value < 1) {
                throw invalid("'" + name + "' item " + index + " must be a positive id.");
            }
            values.add(value);
        }
        return values;
    }

    private McpToolInputException invalid(String message) {
        return new McpToolInputException(message);
    }
}
