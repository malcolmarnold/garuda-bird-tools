package com.xenithal.garuda.birdtools.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class BirdPks extends DefaultPks {

    private static final Map<String, Set<String>> PRIMARY_KEY_COLUMNS = new HashMap<>();

    static {
        PRIMARY_KEY_COLUMNS.put("cell_position",
                Set.of("cell_id", "axis_ordinate_id"));
        PRIMARY_KEY_COLUMNS.put("combination_item",
                Set.of("combination_id", "variable_id"));
        PRIMARY_KEY_COLUMNS.put("combination_mapping",
                Set.of("source_combination_id", "destination_combination_id"));
        PRIMARY_KEY_COLUMNS.put("cube_group_enumeration",
                Set.of("cube_id", "cube_group_id"));
        PRIMARY_KEY_COLUMNS.put("cube_hierarchy_node",
                Set.of("cube_group_id", "cube_hierarchy_id", "level"));
        PRIMARY_KEY_COLUMNS.put("cube_to_table",
                Set.of("cube_id", "table_id"));
        PRIMARY_KEY_COLUMNS.put("cube_to_combination",
                Set.of("cube_id", "combination_id"));
        PRIMARY_KEY_COLUMNS.put("framework_variable_set",
                Set.of("framework_id", "variable_set_id"));
        PRIMARY_KEY_COLUMNS.put("mapping_definition",
                Set.of("mapping_id"));
        PRIMARY_KEY_COLUMNS.put("mapping_to_cube",
                Set.of("mapping_id", "cube_mapping_id"));
        PRIMARY_KEY_COLUMNS.put("member_hierarchy_node",
                Set.of("member_id", "member_hierarchy_id", "level"));
        PRIMARY_KEY_COLUMNS.put("member_link",
                Set.of("cube_structure_item_link_id", "foreign_member_id", "primary_member_id"));
        PRIMARY_KEY_COLUMNS.put("ordinate_item",
                Set.of("axis_ordinate_id", "variable_id", "member_id"));
        PRIMARY_KEY_COLUMNS.put("table_cell",
                Set.of("cell_id"));
        PRIMARY_KEY_COLUMNS.put("transformation_to_variable",
                Set.of("variable_id", "semantic_transformation_rule_id"));
        PRIMARY_KEY_COLUMNS.put("variable_mapping_item",
                Set.of("variable_mapping_id", "variable_id"));
        PRIMARY_KEY_COLUMNS.put("variable_set_mapping",
                Set.of("source_mapping_id", "target_mapping_id"));
    }

    @Override
    public boolean isPrimaryKeyColumn(String tableName, String columnName) {
        if (super.isPrimaryKeyColumn(tableName, columnName)) return true;
        return PRIMARY_KEY_COLUMNS.getOrDefault(tableName, Set.of()).contains(columnName);
    }
}