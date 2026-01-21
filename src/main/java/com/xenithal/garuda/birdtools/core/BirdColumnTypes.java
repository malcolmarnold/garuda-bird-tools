package com.xenithal.garuda.birdtools.core;

import java.util.HashMap;
import java.util.Map;

public class BirdColumnTypes implements ColumnTypeDeterminer {

    private static final Map<String, String> OVERRIDE_COLUMN_TYPES = new HashMap<>();

    static {
        OVERRIDE_COLUMN_TYPES.put("valid_from", "DATE");
        OVERRIDE_COLUMN_TYPES.put("valid_to", "DATE");
    }

    public String getOverrideColumnType(String header) {
        return OVERRIDE_COLUMN_TYPES.get(header.toLowerCase());
    }

}