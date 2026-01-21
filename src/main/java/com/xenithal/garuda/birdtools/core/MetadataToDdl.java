package com.xenithal.garuda.birdtools.core;

import org.jooq.*;
import org.jooq.conf.Settings;
import org.jooq.impl.DSL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.PrintWriter;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.jooq.impl.SQLDataType.*;
import static org.jooq.impl.SQLDataType.BOOLEAN;
import static org.jooq.impl.SQLDataType.VARCHAR;

public class MetadataToDdl {

    private static final Logger log = LoggerFactory.getLogger(MetadataToDdl.class);

    private static final DataType<?> DEFAULT_COLUMN_DATATYPE = VARCHAR;
    private static final Pattern STRING_DATA_TYPE_MATCHER = Pattern.compile("string\\((\\d*)\\)");

    private final NameSanitizer nameSanitizer = new NameSanitizer();
    private final List<String> allTableNames = new ArrayList<>();

    public MetadataToDdl() {
        System.setProperty("org.jooq.no-logo", "true");
        System.setProperty("org.jooq.no-tips", "true");
    }

    public void outputCreateTableDdl(PrintWriter output,
                                     Path csvPath,
                                     Connection connection,
                                     NameSanitizer.Capiatalization capiatalization,
                                     String maintenanceAgency,
                                     String framework,
                                     String cube,
                                     int identifierMaxLength,
                                     SQLDialect sqlDialect) throws SQLException, IOException {
        

        MetadataLoader loader = new MetadataLoader(NameSanitizer.Capiatalization.LOWER);

        loader.loadDatabaseFromCsvs(connection, csvPath,
                Set.of("cube", "cube_structure", "cube_structure_item", "variable", "domain"));

        StringBuilder cubeQuery = new StringBuilder("SELECT \"cube_id\", \"cube_structure_id\" FROM \"cube\" WHERE 1=1");
        if (maintenanceAgency != null) cubeQuery.append(" AND \"maintenance_agency_id\" = ?");
        if (framework != null) cubeQuery.append(" AND \"framework_id\" = ?");
        if (cube != null) cubeQuery.append(" AND \"cube_id\" = ?");
        cubeQuery.append(" ORDER BY \"cube_id\"");

        // First pass: collect all table names
        allTableNames.clear();
        try (var statement = connection.prepareStatement(cubeQuery.toString())) {
            int parameterIndex = 1;
            if (maintenanceAgency != null) {
                statement.setString(parameterIndex++, maintenanceAgency);
            }
            if (framework != null) {
                statement.setString(parameterIndex++, framework);
            }
            if (cube != null) {
                statement.setString(parameterIndex, cube);
            }
            log.trace("Executing query: {}", cubeQuery);
            statement.executeQuery();
            try (var resultSet = statement.getResultSet()) {
                while (resultSet.next()) {
                    String cubeId = resultSet.getString("cube_id");
                    String tableName = NameSanitizer.adaptCaseAndSanitizeIdentifier(cubeId, capiatalization, 't');
                    allTableNames.add(tableName);
                }
            }
        }

        // Truncate table names with duplicate detection
        Map<String, String> tableNameMapping = nameSanitizer.truncateWithDuplicateDetection(allTableNames, identifierMaxLength);

        // Second pass: generate DDL with truncated names
        try (var statement = connection.prepareStatement(cubeQuery.toString())) {
            int parameterIndex = 1;
            if (maintenanceAgency != null) {
                statement.setString(parameterIndex++, maintenanceAgency);
            }
            if (framework != null) {
                statement.setString(parameterIndex++, framework);
            }
            if (cube != null) {
                statement.setString(parameterIndex, cube);
            }
            log.debug("Executing query: {}", cubeQuery);
            statement.executeQuery();
            try (var resultSet = statement.getResultSet()) {

                while (resultSet.next()) {
                    String cubeId = resultSet.getString("cube_id");
                    String cubeStructureId = resultSet.getString("cube_structure_id");
                    String sanitizedName = NameSanitizer.adaptCaseAndSanitizeIdentifier(cubeId, capiatalization, 't');
                    String truncatedTableName = tableNameMapping.get(sanitizedName);

                    generateDdlForCube(output, connection, cubeId, cubeStructureId, truncatedTableName,
                            capiatalization, identifierMaxLength, sqlDialect);
                }
            }
        }
        output.flush();
    }

    private void generateDdlForCube(PrintWriter output,
                                    Connection connection,
                                    String cubeId,
                                    String cubeStructureId,
                                    String tableName,
                                    NameSanitizer.Capiatalization capiatalization,
                                    int identifierMaxLength,
                                    SQLDialect sqlDialect) throws SQLException {

        String cubeStructureQuery = """
                SELECT v."variable_id", d."data_type"
                FROM "cube_structure" cs
                INNER JOIN "cube_structure_item" csi ON csi."cube_structure_id" = cs."cube_structure_id"
                INNER JOIN "variable" v ON v."variable_id" = csi."variable_id"
                INNER JOIN "domain" d ON d."domain_id" = v."domain_id"
                WHERE csi."cube_structure_id" = ?
                ORDER BY csi."order\"""";
        log.debug("Executing query: {}", cubeStructureQuery);

        // Collect all column names for truncation with duplicate detection
        List<String> columnNames = new ArrayList<>();
        List<String> dataTypes = new ArrayList<>();
        try (var statement = connection.prepareStatement(cubeStructureQuery)) {
            statement.setString(1, cubeStructureId);
            statement.executeQuery();
            try (var resultSet = statement.getResultSet()) {
                while (resultSet.next()) {
                    String columnName = NameSanitizer.adaptCaseAndSanitizeIdentifier(
                            resultSet.getString("variable_id"), capiatalization, 'c');
                    columnNames.add(columnName);
                    dataTypes.add(resultSet.getString("data_type"));
                }
            }
        }

        // Truncate column names (no duplicate detection needed per requirement)
        List<String> truncatedColumnNames = new ArrayList<>();
        for (String columnName : columnNames) {
            if (columnName.length() > identifierMaxLength) {
                truncatedColumnNames.add(columnName.substring(0, identifierMaxLength));
            } else {
                truncatedColumnNames.add(columnName);
            }
        }

        // Build fields with truncated column names
        List<Field<?>> fields = new ArrayList<>();
        for (int i = 0; i < truncatedColumnNames.size(); i++) {
            DataType<?> dataType = getColumnDatatype(dataTypes.get(i));
            fields.add(DSL.field(DSL.quotedName(truncatedColumnNames.get(i)), dataType));
        }

        DDLQuery ddlQuery = DSL.using(sqlDialect, new Settings().withRenderFormatted(true))
                .createTable(tableName).columns(fields);

        output.print("-- Create table for cube " + cubeId + "\n");
        output.print(ddlQuery.getSQL());
        output.print(";\n\n");
    }

    public static DataType<?> getColumnDatatype(String domainDataType) {

        if (domainDataType == null) return DEFAULT_COLUMN_DATATYPE;
        String birdDataType = domainDataType.toLowerCase();
        if (birdDataType.equals("string")) {
            return VARCHAR;
        } else if (birdDataType.equals("number") || birdDataType.startsWith("integer") ||
                birdDataType.equals("percent") || birdDataType.equals("monetary")) {
            return NUMERIC;
        } else if (birdDataType.equals("date")) {
            return DATE;
        } else if (birdDataType.equals("boolean")) {
            return BOOLEAN;
        } else if (birdDataType.contains("string(")) {
            Matcher m = STRING_DATA_TYPE_MATCHER.matcher(birdDataType);
            if (m.matches()) {
                int length = Integer.parseInt(m.group(1));
                return VARCHAR.length(length);
            } else {
                log.warn("Unrecognised string datatype: {}", birdDataType);
                return VARCHAR;
            }
        }
        return DEFAULT_COLUMN_DATATYPE;
    }
}