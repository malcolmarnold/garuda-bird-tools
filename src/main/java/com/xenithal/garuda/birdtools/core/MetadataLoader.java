package com.xenithal.garuda.birdtools.core;

import org.apache.commons.csv.*;
import org.jooq.DSLContext;
import org.jooq.DataType;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

public class MetadataLoader {

    private static final Logger log = LoggerFactory.getLogger(MetadataLoader.class);

    private final PkColumnDeterminer pkColumnDeterminer;
    private final ColumnTypeDeterminer columnTypeDeterminer;
    private final NameSanitizer.Capiatalization capiatalization;

    public MetadataLoader() {
        this(new BirdPks(), new BirdColumnTypes(), NameSanitizer.Capiatalization.UNCHANGED);
    }

    public MetadataLoader(NameSanitizer.Capiatalization capiatalization) {
        this(new BirdPks(), new BirdColumnTypes(), capiatalization);
    }

    public MetadataLoader(PkColumnDeterminer pkColumnDeterminer,
                          ColumnTypeDeterminer columnTypeDeterminer,
                          NameSanitizer.Capiatalization capiatalization) {
        System.setProperty("org.jooq.no-logo", "true");
        System.setProperty("org.jooq.no-tips", "true");
        this.pkColumnDeterminer = pkColumnDeterminer;
        this.columnTypeDeterminer = columnTypeDeterminer;
        this.capiatalization = capiatalization;
    }

    private String getTableNameFromFile(Path csvFile) {
        String filename = csvFile.getFileName().toString();
        // Remove .csv extension and sanitize for SQL table name
        String tableName = filename.substring(0, filename.lastIndexOf('.'));
        // Replace any non-alphanumeric characters with underscores
        tableName = tableName.replaceAll("[^a-zA-Z0-9_]", "_");
        // Ensure it starts with a letter or underscore
        if (!tableName.matches("^[a-zA-Z_].*")) {
            tableName = "table_" + tableName;
        }
        return tableName;
    }
    
    
    private String sanitizeColumnName(String columnName) {
        return NameSanitizer.adaptCaseAndSanitizeIdentifier(columnName, capiatalization, 'c');
    }

    private String sanitizeTableName(String tableName) {
        return NameSanitizer.adaptCaseAndSanitizeIdentifier(tableName, capiatalization, 't');
    }

    private void loadCsvToTable(Connection conn, Path csvFile, String tableName) throws IOException {
        DSLContext dsl = DSL.using(conn);
        try (Reader reader = Files.newBufferedReader(csvFile)) {
            CSVFormat format = CSVFormat.DEFAULT.withFirstRecordAsHeader();
            CSVParser parser = format.parse(reader);

            String[] headers = parser.getHeaderNames().toArray(new String[0]);

            // Sample first N rows to detect column types and nullability
            List<CSVRecord> sampleRecords = new ArrayList<>();
            Iterator<CSVRecord> iterator = parser.iterator();
            int sampleSize = Math.min(1000, (int) Files.lines(csvFile).count() - 1); // -1 for header

            for (int i = 0; i < sampleSize && iterator.hasNext(); i++) {
                sampleRecords.add(iterator.next());
            }

            // Detect column metadata from sample
            ColumnMetadata[] columnMetadata = detectColumnMetadata(headers, sampleRecords);

            // Create table with detected metadata
            createTableWithMetadata(dsl, tableName, headers, columnMetadata);

            // Insert sample data
            insertRecords(dsl, tableName, headers, columnMetadata, sampleRecords);

            // Process remaining records with type fallback
            int remainingRecordCount = processRemainingRecords(dsl, tableName, headers, columnMetadata, iterator);

            log.info("Loaded {} records into table: {}", sampleRecords.size() + remainingRecordCount, tableName);
        }
    }

    private int processRemainingRecords(DSLContext dsl, String tableName, String[] headers,
                                         ColumnMetadata[] columnMetadata, Iterator<CSVRecord> iterator) {
        if (!iterator.hasNext()) {
            return 0; // No remaining records
        }

        Table<org.jooq.Record> table = DSL.table(DSL.name(tableName));
        int batchSize = 1000;
        int recordCount = 0;
        List<Map<String, Object>> batchRecords = new ArrayList<>();

        while (iterator.hasNext()) {
            CSVRecord record = iterator.next();
            Map<String, Object> recordValues = buildRecordValues(record, headers, columnMetadata, dsl, tableName);

            batchRecords.add(recordValues);
            recordCount++;

            // Execute batch periodically to avoid memory issues
            if (batchRecords.size() >= batchSize) {
                executeBatchInsert(dsl, table, headers, batchRecords);
                batchRecords.clear();
            }
        }

        // Execute any remaining records in the batch
        if (!batchRecords.isEmpty()) {
            executeBatchInsert(dsl, table, headers, batchRecords);
        }

        log.debug("Processed " + recordCount + " additional records");
        return recordCount;
    }

    private ColumnMetadata[] detectColumnMetadata(String[] headers, List<CSVRecord> sampleRecords) {
        ColumnMetadata[] metadata = new ColumnMetadata[headers.length];

        for (int col = 0; col < headers.length; col++) {
            String type;
            boolean nullable;

            String overrideVal = columnTypeDeterminer.getOverrideColumnType(headers[col]);
            if (overrideVal != null) {
                type = overrideVal;
                // When type is overridden, be conservative and allow nulls
                nullable = true;
            } else {
                ColumnTypeDetector detector = new ColumnTypeDetector();

                for (CSVRecord record : sampleRecords) {
                    if (col < record.size()) {
                        detector.addValue(record.get(col));
                    }
                }

                type = detector.getDetectedType();
                // Only set NOT NULL if we have a reasonable sample size and no empty values
                nullable = detector.hasEmptyValues() || sampleRecords.size() < 10;
            }

            metadata[col] = new ColumnMetadata(type, nullable);
        }

        return metadata;
    }

    private static class ColumnTypeDetector {
        private boolean canBeNumeric = true;
        private boolean canBeDate = true;
        private int totalValues = 0;
        private int emptyValues = 0;

        // Common date patterns to check
        private static final DateTimeFormatter[] DATE_FORMATTERS = {
                DateTimeFormatter.ofPattern("yyyy-MM-dd"),
                DateTimeFormatter.ofPattern("dd/MM/yyyy"),
                DateTimeFormatter.ofPattern("MM/dd/yyyy"),
                DateTimeFormatter.ofPattern("yyyy/MM/dd"),
                DateTimeFormatter.ofPattern("dd-MM-yyyy"),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ISO_LOCAL_DATE,
                DateTimeFormatter.ISO_LOCAL_DATE_TIME
        };

        public void addValue(String value) {
            totalValues++;

            if (value == null || value.trim().isEmpty()) {
                emptyValues++;
                return; // Empty values don't affect type detection
            }

            value = value.trim();

            // Check if it's numeric
            if (canBeNumeric) {
                try {
                    Double.parseDouble(value);
                } catch (NumberFormatException e) {
                    canBeNumeric = false;
                }
            }

            // Check if it's a date
            if (canBeDate) {
                boolean matchedDateFormat = false;
                for (DateTimeFormatter formatter : DATE_FORMATTERS) {
                    try {
                        formatter.parse(value);
                        matchedDateFormat = true;
                        break;
                    } catch (DateTimeParseException e) {
                        // Try next format
                    }
                }
                if (!matchedDateFormat) {
                    canBeDate = false;
                }
            }
        }

        public String getDetectedType() {
            // If all values are empty, default to TEXT
            if (totalValues == emptyValues) {
                return "TEXT";
            }
            if (canBeNumeric) {
                return "NUMERIC";
            } else if (canBeDate) {
                return "DATE";
            } else {
                return "TEXT";
            }
        }

        public boolean hasEmptyValues() {
            return emptyValues > 0;
        }
    }

    /**
     * Holds metadata about a column including type and nullability
     */
    private static class ColumnMetadata {
        private String type;
        private boolean nullable;

        public ColumnMetadata(String type, boolean nullable) {
            this.type = type;
            this.nullable = nullable;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public boolean isNullable() {
            return nullable;
        }

        public void setNullable(boolean nullable) {
            this.nullable = nullable;
        }
    }

    private void executeBatchInsert(DSLContext dsl, Table<org.jooq.Record> table, String[] headers, List<Map<String, Object>> records) {
        if (records.isEmpty()) {
            return;
        }

        // Build field list
        Field<?>[] fields = new Field[headers.length];
        for (int i = 0; i < headers.length; i++) {
            fields[i] = DSL.field(DSL.name(headers[i]));
        }

        // Use batch insert
        dsl.batch(
            records.stream()
                .map(record -> {
                    Object[] values = new Object[headers.length];
                    for (int i = 0; i < headers.length; i++) {
                        values[i] = record.get(headers[i]);
                    }
                    return dsl.insertInto(table).columns(fields).values(values);
                })
                .toArray(org.jooq.Query[]::new)
        ).execute();
    }

    private Map<String, Object> buildRecordValues(CSVRecord record, String[] headers, ColumnMetadata[] columnMetadata,
                                                    DSLContext dsl, String tableName) {
        Map<String, Object> values = new LinkedHashMap<>();

        for (int i = 0; i < Math.min(record.size(), columnMetadata.length); i++) {
            String value = i < record.size() ? record.get(i) : "";
            boolean isNull = value == null || value.trim().isEmpty();

            // Check if we're trying to insert NULL into a NOT NULL column
            if (isNull && !columnMetadata[i].isNullable()) {
                log.debug("NULL value encountered in NOT NULL column {}, altering column to allow nulls", headers[i]);
                try {
                    alterColumnToNullable(dsl, tableName, headers[i]);
                    columnMetadata[i].setNullable(true);
                } catch (Exception e) {
                    log.warn("Warning: Could not alter column {} to nullable: {}", headers[i], e.getMessage());
                }
            }

            try {
                Object parsedValue = parseValueWithType(value, columnMetadata[i].getType());
                values.put(headers[i], parsedValue);
            } catch (Exception e) {
                if (!columnMetadata[i].getType().startsWith("TEXT")) {
                    // Type mismatch - need to alter column to TEXT
                    log.debug("Type mismatch in column {}, changing from {} to TEXT", headers[i], columnMetadata[i].getType());
                    alterColumnToText(dsl, tableName, headers[i]);
                    columnMetadata[i].setType("TEXT(2000)");
                    values.put(headers[i], value);
                } else {
                    values.put(headers[i], isNull ? null : value);
                }
            }
        }

        return values;
    }

    private Object parseValueWithType(String value, String columnType) throws SQLException {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }

        value = value.trim();

        switch (columnType) {
            case "NUMERIC":
                return new BigDecimal(value);
            case "DATE":
                return parseDate(value);
            default: // TEXT
                return value;
        }
    }

    private void createTableWithMetadata(DSLContext dsl, String tableName, String[] headers, ColumnMetadata[] metadata) {
        String sanitizedTableName = sanitizeTableName(tableName);

        // Build the CREATE TABLE statement using Jooq DDL
        List<Field<?>> fields = new ArrayList<>();
        for (int i = 0; i < headers.length; i++) {
            headers[i] = sanitizeColumnName(headers[i]);
            DataType<?> dataType = getJooqDataType(metadata[i].getType());

            // Create field with appropriate nullability
            if (!metadata[i].isNullable()) {
                dataType = dataType.nullable(false);
            }
            Field<?> field = DSL.field(DSL.name(headers[i]), dataType);

            fields.add(field);
        }

        // Use Jooq's createTableIfNotExists with columns
        var createStep = dsl.createTableIfNotExists(DSL.name(sanitizedTableName));
        for (int i = 0; i < fields.size(); i++) {
            createStep = createStep.column(fields.get(i));
        }
        log.trace("Create table statement: {}", createStep.getSQL());
        createStep.execute();

        log.debug("Created table: " + tableName + " with detected column types");
    }

    private DataType<?> getJooqDataType(String type) {
        switch (type) {
            case "NUMERIC":
                return SQLDataType.NUMERIC;
            case "DATE":
                return SQLDataType.DATE;
            default:
                return SQLDataType.VARCHAR;
        }
    }

    private void insertRecords(DSLContext dsl, String tableName, String[] headers, ColumnMetadata[] columnMetadata, List<CSVRecord> records) {
        Table<org.jooq.Record> table = DSL.table(DSL.name(tableName));
        List<Map<String, Object>> batchRecords = new ArrayList<>();

        for (CSVRecord record : records) {
            Map<String, Object> recordValues = buildRecordValues(record, headers, columnMetadata, dsl, tableName);
            batchRecords.add(recordValues);
        }

        if (!batchRecords.isEmpty()) {
            executeBatchInsert(dsl, table, headers, batchRecords);
        }
    }


    private java.sql.Date parseDate(String value) throws SQLException {

        DateTimeFormatter[] DATE_FORMATTERS = {
                DateTimeFormatter.ofPattern("yyyy-MM-dd"),
                DateTimeFormatter.ofPattern("dd/MM/yyyy"),
                DateTimeFormatter.ofPattern("MM/dd/yyyy"),
                DateTimeFormatter.ofPattern("yyyy/MM/dd"),
                DateTimeFormatter.ofPattern("dd-MM-yyyy"),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ISO_LOCAL_DATE,
                DateTimeFormatter.ISO_LOCAL_DATE_TIME
        };

        for (DateTimeFormatter formatter : DATE_FORMATTERS) {
            try {
                LocalDate localDate = LocalDate.parse(value, formatter);
                return java.sql.Date.valueOf(localDate);
            } catch (DateTimeParseException e) {
                // Try next format
            }
        }

        throw new SQLException("Could not parse date: " + value);
    }

    private void alterColumnToText(DSLContext dsl, String tableName, String columnName) {
        try {
            dsl.alterTable(DSL.name(sanitizeTableName(tableName)))
                    .alterColumn(DSL.name(sanitizeColumnName(columnName)))
                    .set(SQLDataType.VARCHAR)
                    .execute();
        } catch (Exception e) {
            // Some databases might not support this syntax, try to proceed
            log.warn("Warning: Could not alter column type (this may be normal for some databases): {}", e.getMessage());
        }
    }

    private void alterColumnToNullable(DSLContext dsl, String tableName, String columnName) {
        try {
            dsl.alterTable(DSL.name(sanitizeTableName(tableName)))
                    .alterColumn(DSL.name(sanitizeColumnName(columnName)))
                    .dropNotNull()
                    .execute();
        } catch (Exception e) {
            log.warn("Warning: Could not alter column nullability (this may be normal for some databases): {}", e.getMessage());
        }
    }

    /**
     * Creates primary keys and foreign key constraints after all tables have been created and loaded
     */
    private void createPrimaryKeysAndForeignKeys(Connection conn, Set<String> tableNames) throws SQLException {
        DSLContext dsl = DSL.using(conn);
        log.info("Creating primary keys and foreign key constraints...");

        // Create primary keys first
        Map<String, String> primaryKeys = new HashMap<>();
        for (String tableName : tableNames) {
            Set<String> primaryKeyColumns = findPrimaryKeyColumn(conn, tableName);
            if (!primaryKeyColumns.isEmpty()) {
                if (createPrimaryKey(dsl, tableName, primaryKeyColumns)) {
                    // For now, only create FKs on single column PKs
                    if (primaryKeyColumns.size() == 1) {
                        primaryKeys.put(tableName, primaryKeyColumns.stream().findFirst().get());
                    }
                    log.info("Created primary key on {}, columns: {}", tableName, primaryKeyColumns);
                }
            }
        }

        // Create foreign key constraints
        createForeignKeys(dsl, conn, tableNames, primaryKeys);
    }

    /**
     * Finds the primary key columns for a table
     */
    private Set<String> findPrimaryKeyColumn(Connection conn, String tableName) throws SQLException {

        DatabaseMetaData metaData = conn.getMetaData();
        Set<String> ret = new HashSet<>();
        try (ResultSet columns = metaData.getColumns(null, null, tableName, null)) {
            while (columns.next()) {
                String columnName = columns.getString("COLUMN_NAME").toLowerCase();
                if (pkColumnDeterminer.isPrimaryKeyColumn(tableName, columnName)) {
                    ret.add(columns.getString("COLUMN_NAME")); // Return original case
                }
            }
        }

        return ret;
    }

    /**
     * Creates a primary key constraint on the specified table and column
     */
    private boolean createPrimaryKey(DSLContext dsl, String tableName, Set<String> columnNames) {
        if (columnNames == null || columnNames.isEmpty()) {
            log.warn("Warning: No columns provided for primary key on table " + tableName);
            return false;
        }

        try {
            Field<?>[] fields = columnNames.stream()
                    .map(col -> DSL.field(DSL.name(col)))
                    .toArray(Field<?>[]::new);

            dsl.alterTable(DSL.name(tableName))
                    .add(DSL.constraint("pk_" + tableName).primaryKey(fields))
                    .execute();
            return true;
        } catch (Exception e) {
            log.warn("Warning: Could not create primary key on " + tableName + "." + columnNames +
                    ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Creates foreign key constraints between tables
     */
    private void createForeignKeys(DSLContext dsl, Connection conn, Set<String> tableNames, Map<String, String> primaryKeys) {
        for (String tableName : tableNames) {
            try {
                Set<String> columnNames = getColumnNames(conn, tableName);

                for (String columnName : columnNames) {
                    // Check if this column name ends with any primary key column from other tables
                    for (Map.Entry<String, String> pkEntry : primaryKeys.entrySet()) {
                        String pkTableName = pkEntry.getKey();
                        String pkColumnName = pkEntry.getValue();

                        // Skip if it's the same table
                        if (pkTableName.equals(tableName)) {
                            continue;
                        }

                        if (columnName.endsWith(pkColumnName)) {
                            createForeignKey(dsl, tableName, columnName, pkTableName, pkColumnName);
                        }
                    }
                }
            } catch (SQLException e) {
                log.warn("Warning: Could not process foreign keys for table {}: {}", tableName, e.getMessage());
            }
        }
    }

    /**
     * Gets all column names for a table
     */
    private Set<String> getColumnNames(Connection conn, String tableName) throws SQLException {
        Set<String> columnNames = new HashSet<>();
        DatabaseMetaData metaData = conn.getMetaData();

        try (ResultSet columns = metaData.getColumns(null, null, tableName, null)) {
            while (columns.next()) {
                columnNames.add(columns.getString("COLUMN_NAME"));
            }
        }

        return columnNames;
    }

    /**
     * Creates a foreign key constraint
     */
    private void createForeignKey(DSLContext dsl, String tableName, String columnName,
                                     String referencedTable, String referencedColumn) {
        String constraintName = "fk_" + tableName + "_" + columnName;

        try {
            dsl.alterTable(DSL.name(tableName))
                    .add(DSL.constraint(constraintName)
                            .foreignKey(DSL.field(DSL.name(columnName)))
                            .references(DSL.table(DSL.name(referencedTable)), DSL.field(DSL.name(referencedColumn))))
                    .execute();
            log.info("Created foreign key: {}.{} -> {}.{}", tableName, columnName, referencedTable, referencedColumn);

            // Create an index on the foreign key column
            // Some databases automatically create this, so handle errors gracefully
            createIndexOnForeignKeyColumn(dsl, tableName, columnName);

        } catch (Exception e) {
            log.warn("Warning: Could not create foreign key {}.{} -> {}.{}: {}", tableName, columnName, referencedTable, referencedColumn, e.getMessage());
        }
    }

    /**
     * Creates an index on a foreign key column.
     * Gracefully handles errors since some databases automatically create such indexes.
     */
    private void createIndexOnForeignKeyColumn(DSLContext dsl, String tableName, String columnName) {
        String indexName = "idx_" + tableName + "_" + columnName;

        try {
            dsl.createIndex(indexName)
                    .on(DSL.table(DSL.name(tableName)), DSL.field(DSL.name(columnName)))
                    .execute();
            log.debug("Created index on foreign key column: {}.{}", tableName, columnName);
        } catch (Exception e) {
            // Many databases automatically create indexes on foreign key columns (e.g., MySQL with InnoDB)
            // or may already have an index on these columns. We log but don't fail.
            log.warn("Info: Could not create index on {}.{} (may already exist or be auto-created): {}", tableName, columnName, e.getMessage());
        }
    }

    public void loadDatabaseFromCsvs(Connection conn, Path csvDir, Set<String> tableNames) throws SQLException, IOException {

        Set<String> createdTables = new HashSet<>();

        // Process all CSV files in the extracted directory
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(csvDir, "*.csv")) {
            for (Path csvFile : stream) {
                String tableName = getTableNameFromFile(csvFile);
                if (tableNames != null && !tableNames.contains(tableName)) continue;
                log.info("Processing CSV file: {} -> table: {}", csvFile.getFileName(), tableName);
                loadCsvToTable(conn, csvFile, tableName);
                createdTables.add(tableName);
            }
        }

        // Create primary keys and foreign key constraints only for the tables we just created
        if (!createdTables.isEmpty()) {
            createPrimaryKeysAndForeignKeys(conn, createdTables);
        }
    }
}