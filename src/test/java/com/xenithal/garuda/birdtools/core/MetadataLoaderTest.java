package com.xenithal.garuda.birdtools.core;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

class MetadataLoaderTest {

    private static final Set<String> H2_INTERNAL_TABLES = Set.of("CONSTANTS", "ENUM_VALUES", "INDEXES", "INDEX_COLUMNS",
            "INFORMATION_SCHEMA_CATALOG_NAME", "IN_DOUBT", "LOCKS", "QUERY_STATISTICS", "RIGHTS", "ROLES", "SESSIONS",
            "SESSION_STATE", "SETTINGS", "SHARING_POLICY", "SYNONYMS", "TABLES", "TRIGGERS", "USERS");

    @Test
    void testMetadataLoader() throws IOException, SQLException {
        // Copy ZIP file from classpath to temporary location
        Path tempZipFile = null;
        Path tempCsvDir = null;
        Connection conn = null;

        try {
            // Create temporary file for the ZIP
            tempZipFile = Files.createTempFile("bird-entities-", ".zip");

            // Copy ZIP file from classpath to temporary location
            try (InputStream inputStream = getClass().getClassLoader()
                    .getResourceAsStream("bird-entities-6.5.0.zip")) {
                assertNotNull(inputStream, "bird-entities-6.5.0.zip not found in classpath");
                Files.copy(inputStream, tempZipFile, StandardCopyOption.REPLACE_EXISTING);
            }

            // Extract ZIP to temporary directory
            tempCsvDir = Files.createTempDirectory("bird-csv-");
            extractZipFile(tempZipFile, tempCsvDir);

            // Create in-memory H2 database connection
            String h2JdbcUrl = "jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1";
            conn = DriverManager.getConnection(h2JdbcUrl);

            // Create MetadataLoader and load data
            MetadataLoader loader = new MetadataLoader();
            loader.loadDatabaseFromCsvs(conn, tempCsvDir, null);

            // Assert

            // Collect CSV files and count lines
            Map<String, Long> csvFileLineCounts  = Files.list(tempCsvDir)
                    .filter(path -> path.toString().endsWith(".csv"))
                    .collect(Collectors.toMap(
                            path -> path.getFileName().toString().replaceFirst(".csv$", ""),
                            path -> {
                                try (Reader reader = Files.newBufferedReader(path)) {
                                    CSVFormat format = CSVFormat.DEFAULT.withFirstRecordAsHeader();
                                    CSVParser parser = format.parse(reader);
                                    return (long) parser.getRecords().size();
                                } catch (IOException e) {
                                    throw new RuntimeException(e);
                                }
                            }
                    ));

            // Verify that tables were created and contain data
            try (ResultSet tables = conn.getMetaData().getTables(null, null, null, new String[]{"TABLE"})) {

                while (tables.next()) {
                    String tableName = tables.getString("TABLE_NAME");
                    if (H2_INTERNAL_TABLES.contains(tableName)) continue;

                    assertTrue(csvFileLineCounts.containsKey(tableName), "Table " + tableName + " erroneously created?!");

                    try (var stmt = conn.createStatement();
                         var rs = stmt.executeQuery("SELECT COUNT(*) FROM \"" + tableName + "\"")) {
                        if (rs.next()) {
                            int rowCount = rs.getInt(1);
                            assertEquals(csvFileLineCounts.get(tableName), rowCount, "Table " + tableName + " has incorrect row count");
                            System.out.println(tableName + ": " + rowCount + ", expected (CSV): " + csvFileLineCounts.get(tableName));
                        }
                    }

                    csvFileLineCounts.remove(tableName);
                }
            }

            assertTrue(csvFileLineCounts.isEmpty(), "Missing tables for CSV files: " + csvFileLineCounts.keySet());

        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (SQLException e) {
                    System.err.println("Error closing connection: " + e.getMessage());
                }
            }
            if (tempZipFile != null) {
                try {
                    Files.deleteIfExists(tempZipFile);
                } catch (IOException e) {
                    System.err.println("Error deleting temp ZIP file: " + e.getMessage());
                }
            }
            if (tempCsvDir != null) {
                try {
                    deleteDirectory(tempCsvDir);
                } catch (IOException e) {
                    System.err.println("Error deleting temp directory: " + e.getMessage());
                }
            }
        }
    }

    private void extractZipFile(Path zipFile, Path destDir) throws IOException {
        try (ZipInputStream zipIn = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry = zipIn.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory() && entry.getName().endsWith(".csv")) {
                    Path filePath = destDir.resolve(entry.getName());
                    // Ensure parent directories exist
                    Files.createDirectories(filePath.getParent());
                    Files.copy(zipIn, filePath, StandardCopyOption.REPLACE_EXISTING);
                }
                zipIn.closeEntry();
                entry = zipIn.getNextEntry();
            }
        }
    }

    private void deleteDirectory(Path directory) throws IOException {
        if (Files.exists(directory)) {
            Files.walk(directory)
                    .sorted((a, b) -> b.compareTo(a)) // Delete files before directories
                    .forEach(path -> {
                        try {
                            Files.delete(path);
                        } catch (IOException e) {
                            System.err.println("Failed to delete: " + path);
                        }
                    });
        }
    }
}
