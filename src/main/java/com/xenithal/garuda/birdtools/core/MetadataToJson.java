package com.xenithal.garuda.birdtools.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.StandardOpenOption;
import java.sql.ResultSetMetaData;
import java.util.Map;

public class MetadataToJson {

    // Inner classes for aggregate configuration
    public static class AggregateConfig {
        public List<TableConfig> roots;
    }

    public static class TableConfig {
        public String table;
        public String pk_column;
        public String join_column;
        public List<String> output_path;
        public List<String> sort_columns;
        public List<TableConfig> children;

        public TableConfig() {
            this.children = new ArrayList<>();
            this.output_path = new ArrayList<>();
            this.sort_columns = new ArrayList<>();
        }
    }

    private static final Logger log = LoggerFactory.getLogger(MetadataToJson.class);

    private static final Set<String> H2_INTERNAL_TABLES = Set.of("CONSTANTS", "ENUM_VALUES", "INDEXES", "INDEX_COLUMNS",
            "INFORMATION_SCHEMA_CATALOG_NAME", "IN_DOUBT", "LOCKS", "QUERY_STATISTICS", "RIGHTS", "ROLES", "SESSIONS",
            "SESSION_STATE", "SETTINGS", "SHARING_POLICY", "SYNONYMS", "TABLES", "TRIGGERS", "USERS");

    private static final String MAINTENANCE_AGENCY_COLUMN_NAME = "maintenance_agency_id";

    public void outputMetadataToJson(Path outputPath, Path csvPath, Connection connection) throws SQLException, IOException {
        
        if (!Files.isDirectory(outputPath)) {
            throw new IllegalArgumentException("Output path must be a directory: " + outputPath);
        }

        MetadataLoader loader = new MetadataLoader(NameSanitizer.Capiatalization.LOWER);

        loader.loadDatabaseFromCsvs(connection, csvPath, null);

        // Read and parse aggregates.json
        InputStream aggregatesStream = getClass().getClassLoader().getResourceAsStream("aggregates.json");
        if (aggregatesStream == null) {
            throw new IllegalStateException("Could not find aggregates.json in classpath");
        }

        ObjectMapper mapper = new ObjectMapper();
        AggregateConfig config = mapper.readValue(aggregatesStream, AggregateConfig.class);
        // Process each root table
        for (TableConfig rootTable : config.roots) {
            outputRootTableToJson(outputPath, connection, rootTable, mapper);
        }
    }

    private void outputRootTableToJson(Path outputPath, Connection connection, TableConfig rootTable, ObjectMapper mapper) throws IOException, SQLException {
        String tableName = rootTable.table;
        List<String> pkColumnNames = getPkColumnNames(connection, tableName);

        StringBuilder query = new StringBuilder("SELECT * FROM \"").append(tableName).append("\"");

        if (!pkColumnNames.isEmpty()) {
            query.append(" ORDER BY ");
            for (int i = 0; i < pkColumnNames.size(); i++) {
                if (i > 0) query.append(", ");
                query.append("\"").append(pkColumnNames.get(i)).append("\"");
            }
        }

        try (var statement = connection.createStatement();
             var resultSet = statement.executeQuery(query.toString())) {

            ResultSetMetaData metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount();
            int rowCount = 0;

            while (resultSet.next()) {
                ObjectNode rootObject = mapper.createObjectNode();

                // Add root table columns
                for (int i = 1; i <= columnCount; i++) {
                    String columnName = metaData.getColumnName(i);
                    Object value = resultSet.getObject(i);
                    addValueToJson(rootObject, columnName, value);
                }

                // Add child data recursively
                Map<String, Object> rootRow = new java.util.HashMap<>();
                for (int i = 1; i <= columnCount; i++) {
                    rootRow.put(metaData.getColumnName(i), resultSet.getObject(i));
                }

                for (TableConfig childTable : rootTable.children) {
                    ArrayNode childArray = collectChildRecords(connection, childTable, rootRow, rootTable, mapper);
                    rootObject.set(childTable.table, childArray);
                }

                // Create subdirectory path from output_path columns
                Path targetDirectory = createOutputDirectory(outputPath, rootTable.table, rootTable.output_path, rootRow);

                // Create filename from primary key values
                String filename = createFilename(resultSet, pkColumnNames, tableName);

                Path outputFile = targetDirectory.resolve(filename + ".json");
                Files.writeString(outputFile, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(rootObject),
                                 StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

                rowCount++;
            }

            log.info("Exported {} rows from root table {} as hierarchical JSON files", rowCount, tableName);
        }
    }

    private void outputTableToJson(Path outputPath, Connection connection, String tableName) throws IOException, SQLException {
        
        List<String> pkColumnName = getPkColumnNames(connection, tableName);
        boolean hasMaintenanceAgency = tableHasMaintenanceAgency(connection, tableName);

        StringBuilder query = new StringBuilder("SELECT * FROM \"").append(tableName).append("\"");

        if (!pkColumnName.isEmpty()) {
            query.append(" ORDER BY ");
            for (int i = 0; i < pkColumnName.size(); i++) {
                if (i > 0) query.append(", ");
                query.append("\"").append(pkColumnName.get(i)).append("\"");
            }
        }

        ObjectMapper mapper = new ObjectMapper();
        
        try (var statement = connection.createStatement();
             var resultSet = statement.executeQuery(query.toString())) {

            ResultSetMetaData metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount();

            if (pkColumnName.isEmpty()) {
                // No primary key - output whole table as JSON array
                outputWholeTableToOneFile(outputPath, tableName, mapper, resultSet, columnCount, metaData);
            } else {
                // Has primary key - output each row as separate JSON file
                outputEachRowToOneFile(outputPath, tableName, resultSet, mapper, columnCount, metaData, pkColumnName);
            }
        }
    }

    private void outputEachRowToOneFile(Path outputPath, String tableName, ResultSet resultSet, ObjectMapper mapper, int columnCount, ResultSetMetaData metaData, List<String> pkColumnName) throws SQLException, IOException {
        int rowCount = 0;

        while (resultSet.next()) {
            ObjectNode rowObject = mapper.createObjectNode();
            for (int i = 1; i <= columnCount; i++) {
                String columnName = metaData.getColumnName(i);
                Object value = resultSet.getObject(i);
                addValueToJson(rowObject, columnName, value);
            }

            // Create filename from primary key values
            StringBuilder filename = new StringBuilder();
            for (int i = 0; i < pkColumnName.size(); i++) {
                if (i > 0) filename.append("-");

                Object pkValue = resultSet.getObject(pkColumnName.get(i));
                String sanitizedValue = sanitizeFilename(pkValue != null ? pkValue.toString() : "null");
                filename.append(sanitizedValue);
            }

            Path outputFile = outputPath.resolve(tableName + "_" + filename + ".json");
            Files.writeString(outputFile, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(rowObject),
                             StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            if (tableName.contains("table")) {
                log.info("Exported row {} to individual JSON file: {}", rowCount, outputFile);
            }
            rowCount++;
        }

        log.info("Exported {} rows from table {} as individual JSON files", rowCount, tableName);
    }

    private void outputWholeTableToOneFile(Path outputPath, String tableName, ObjectMapper mapper, ResultSet resultSet, int columnCount, ResultSetMetaData metaData) throws SQLException, IOException {
        ArrayNode tableArray = mapper.createArrayNode();
        int rowCount = 0;

        while (resultSet.next()) {
            ObjectNode rowObject = mapper.createObjectNode();
            for (int i = 1; i <= columnCount; i++) {
                String columnName = metaData.getColumnName(i);
                Object value = resultSet.getObject(i);
                addValueToJson(rowObject, columnName, value);
            }
            tableArray.add(rowObject);
            rowCount++;
        }

        Path outputFile = outputPath.resolve(tableName + ".json");
        Files.writeString(outputFile, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(tableArray),
                         StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

        log.info("Exported {} rows from table {} as single JSON array", rowCount, tableName);
    }

    private void addValueToJson(ObjectNode jsonObject, String columnName, Object value) {
        if (value == null) {
            jsonObject.putNull(columnName);
        } else if (value instanceof String) {
            jsonObject.put(columnName, (String) value);
        } else if (value instanceof Integer) {
            jsonObject.put(columnName, (Integer) value);
        } else if (value instanceof Long) {
            jsonObject.put(columnName, (Long) value);
        } else if (value instanceof Double) {
            jsonObject.put(columnName, (Double) value);
        } else if (value instanceof Float) {
            jsonObject.put(columnName, (Float) value);
        } else if (value instanceof Boolean) {
            jsonObject.put(columnName, (Boolean) value);
        } else if (value instanceof java.sql.Date || value instanceof java.sql.Timestamp) {
            jsonObject.put(columnName, value.toString());
        } else {
            // For any other type, convert to string
            jsonObject.put(columnName, value.toString());
        }
    }

    private ArrayNode collectChildRecords(Connection connection, TableConfig childTable, Map<String, Object> parentRow, 
                                         TableConfig parentTable, ObjectMapper mapper) throws SQLException {

        log.debug("collectChildRecords childTable: {}, parentTable: {}", childTable.table, parentTable.table);
        ArrayNode childArray = mapper.createArrayNode();

        if (childTable.join_column == null || childTable.join_column.trim().isEmpty()) {
            return childArray; // No join column means no children
        }

        // Use the parent table's pk_column from configuration
        String parentKeyColumn = parentTable.pk_column;
        if (parentKeyColumn == null || parentKeyColumn.trim().isEmpty()) {
            return childArray; // No parent key column defined
        }

        Object parentKeyValue = parentRow.get(parentKeyColumn);

        if (parentKeyValue == null) {
            return childArray;
        }

        StringBuilder childQuery = new StringBuilder("SELECT * FROM \"")
                .append(childTable.table)
                .append("\" WHERE \"")
                .append(childTable.join_column)
                .append("\" = ?");

        // Add ORDER BY clause if sort_columns are specified
        if (childTable.sort_columns != null && !childTable.sort_columns.isEmpty()) {
            childQuery.append(" ORDER BY ");
            for (int i = 0; i < childTable.sort_columns.size(); i++) {
                if (i > 0) childQuery.append(", ");
                childQuery.append("\"").append(childTable.sort_columns.get(i)).append("\"");
            }
        }

        try (var preparedStatement = connection.prepareStatement(childQuery.toString())) {
            preparedStatement.setObject(1, parentKeyValue);

            try (var childResultSet = preparedStatement.executeQuery()) {
                ResultSetMetaData childMetaData = childResultSet.getMetaData();
                int childColumnCount = childMetaData.getColumnCount();

                while (childResultSet.next()) {
                    ObjectNode childObject = mapper.createObjectNode();

                    // Add child table columns
                    Map<String, Object> childRow = new java.util.HashMap<>();
                    for (int i = 1; i <= childColumnCount; i++) {
                        String columnName = childMetaData.getColumnName(i);
                        Object value = childResultSet.getObject(i);
                        addValueToJson(childObject, columnName, value);
                        childRow.put(columnName, value);
                    }

                    // Recursively add grandchild data
                    for (TableConfig grandChildTable : childTable.children) {
                        ArrayNode grandChildArray = collectChildRecords(connection, grandChildTable, childRow, childTable, mapper);
                        childObject.set(grandChildTable.table, grandChildArray);
                    }

                    childArray.add(childObject);
                }
            }
        }

        return childArray;
    }

    private Path createOutputDirectory(Path baseOutputPath, String tableName, List<String> outputPathColumns, Map<String, Object> rowData) throws IOException {
        Path targetDirectory = baseOutputPath;

        if (outputPathColumns != null && !outputPathColumns.isEmpty()) {
            for (String columnName : outputPathColumns) {
                Object columnValue = rowData.get(columnName);
                String sanitizedValue = sanitizeFilename(columnValue != null ? columnValue.toString() : "null");
                targetDirectory = targetDirectory.resolve(sanitizedValue);
            }
        }
        targetDirectory = targetDirectory.resolve(tableName);

        // Create the directory if it doesn't exist
        if (!Files.exists(targetDirectory)) {
            Files.createDirectories(targetDirectory);
        }

        return targetDirectory;
    }

    private String createFilename(ResultSet resultSet, List<String> pkColumnNames, String tableName) throws SQLException {
        StringBuilder filename = new StringBuilder(tableName);

        if (!pkColumnNames.isEmpty()) {
            filename.append("_");
            for (int i = 0; i < pkColumnNames.size(); i++) {
                if (i > 0) filename.append("-");

                Object pkValue = resultSet.getObject(pkColumnNames.get(i));
                String sanitizedValue = sanitizeFilename(pkValue != null ? pkValue.toString() : "null");
                filename.append(sanitizedValue);
            }
        }

        // Truncate to max 250 characters (leaving room for .json extension)
        String result = filename.toString();
        if (result.length() > 246) { // 250 - 4 chars for ".json"
            result = result.substring(0, 246);
        }

        return result;
    }

    private String sanitizeFilename(String filename) {
        // Replace characters that are not safe for filenames
        return filename.replaceAll("[^a-zA-Z0-9._-]", "_")
                      .replaceAll("_{2,}", "_")  // Collapse multiple underscores
                      .replaceAll("^_+|_+$", ""); // Remove leading/trailing underscores
    }

    private boolean tableHasMaintenanceAgency(Connection connection, String tableName) throws SQLException {

        ResultSet columns = connection.getMetaData().getColumns(null, null, tableName, null);
        while (columns.next()) {
            String columnName = columns.getString("COLUMN_NAME");
            if (columnName.equalsIgnoreCase(MAINTENANCE_AGENCY_COLUMN_NAME)) {
                return true;
            }
        }
        return false;
    }

    private List<String> getPkColumnNames(Connection connection, String tableName) throws SQLException {
        
        List<String> pkColumns = new ArrayList<>();
        ResultSet primaryKeys = connection.getMetaData().getPrimaryKeys(null, null, tableName);
        while (primaryKeys.next()) {
            pkColumns.add(primaryKeys.getString("COLUMN_NAME"));
        }
       
        return pkColumns;
    }
}