package com.xenithal.garuda.birdtools.cli;

import org.apache.commons.cli.CommandLine;
import com.xenithal.garuda.birdtools.core.MetadataDownloader;
import com.xenithal.garuda.birdtools.core.NameSanitizer;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainHelper {

    public static Path getCsvDirectory(CommandLine cmd) throws IOException {

        if (cmd.hasOption("c")) {
            return Paths.get(cmd.getOptionValue("c"));
        } else {

            Path zipFile;
            if (cmd.hasOption("z")) {
                zipFile = Paths.get(cmd.getOptionValue("z"));
            } else {
                zipFile = Files.createTempFile("bird_metadata_", "zip");
                MetadataDownloader downloader = new MetadataDownloader();
                downloader.download(zipFile, cmd.getOptionValue("u", MetadataDownloader.DEFAULT_DOWNLOAD_URL));
                zipFile.toFile().deleteOnExit();
            }

            Path csvDirectory = Files.createTempDirectory("bird_metadata_-");
            csvDirectory.toFile().deleteOnExit();

            try (InputStream is = Files.newInputStream(zipFile);
                 ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {

                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    Path entryPath = csvDirectory.resolve(entry.getName());
                    Files.copy(zis, entryPath);
                    zis.closeEntry();
                }
            }

            return csvDirectory;
        }
    }

    public static NameSanitizer.Capiatalization getCapiatalization(CommandLine cmd) {

        if (cmd.hasOption("uc")) {
            return NameSanitizer.Capiatalization.UPPER;
        } else if (cmd.hasOption("lc")) {
           return NameSanitizer.Capiatalization.LOWER;
        } else if (cmd.hasOption("ic")) {
            return NameSanitizer.Capiatalization.PASCAL;
        }
        return NameSanitizer.Capiatalization.UNCHANGED;
    }

    public static Connection connectToDatabase(CommandLine cmd) throws SQLException {
        return connectToDatabase(cmd.getOptionValue("d"), cmd.getOptionValue("U"), cmd.getOptionValue("P"),
                cmd.getOptionValue("s"));
    }

    public static Connection connectToDatabase(String database, String username, String password, String schema) throws SQLException {

            Connection conn;
        if (username != null && password != null) {
            conn = DriverManager.getConnection(database, username, password);
        } else if (username != null) {
            // Some databases might allow username without a password!
            Properties props = new Properties();
            props.setProperty("user", username);
            conn = DriverManager.getConnection(database, props);
        } else {
            conn = DriverManager.getConnection(database);
        }

        // Set schema if specified
        if (schema != null && !schema.trim().isEmpty()) {
            conn.setSchema(schema);
        }

        return conn;
    }
}
