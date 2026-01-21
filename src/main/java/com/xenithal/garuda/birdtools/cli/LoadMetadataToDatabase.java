package com.xenithal.garuda.birdtools.cli;

import com.xenithal.garuda.birdtools.core.*;
import org.apache.commons.cli.*;
import com.xenithal.garuda.birdtools.core.*;

import java.io.*;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

public class LoadMetadataToDatabase {

    private static void setupCommandLineOptions(Options options) {

        options.addOption("u", "zip-url", true, "URL from which to download ZIP containing metadata CSVs");
        options.addOption("z", "zip-path", true, "Path to local ZIP containing metadata CSVs");
        options.addOption("c", "csv-path", true, "Path to local directory containing metadata CSVs");
        options.addOption("d", "database-url", true, "Database connection URL");
        options.addOption("U", "username", true, "Database username (if required)");
        options.addOption("P", "password", true, "Database password (if required)");
        options.addOption("s", "schema", true, "Database schema to use (if required)");
        options.addOption("bpk", "bird-primary-keys", true, "Create primary keys customised for BIRD metamodel (default)");
        options.addOption("dpk", "default-primary-keys", true, "Create primary keys by default strategy");
        options.addOption("npk", "no-primary-keys", false, "Don't create primary keys");
        options.addOption("bct", "bird-column-types", false, "Determine column types customised for BIRD metamodel (default)");
        options.addOption("dct", "default-column-types", false, "Determine column types by default strategy");
        options.addOption("uc", "upper-case", false, "Convert all table and column names to upper case");
        options.addOption("lc", "lower-case", false, "Convert all table and column names to lower case");
        options.addOption("ic", "initial-case", false, "Convert all table and column names to initial case, underscores removed");
        options.addOption("h", "help", false, "Show this help message");

    }

    private static void printHelp(HelpFormatter formatter, Options options, String message) {
        if (message != null) System.err.println(message + '\n');
        formatter.printHelp("java " + LoadMetadataToDatabase.class.getCanonicalName(), options);
    }

    private static void validateOptions(Options options, CommandLine cmd, HelpFormatter formatter) {
    
        // Check that exactly one source option is provided
        int sourceOptionsSelected = 0;
        if (cmd.hasOption("u")) sourceOptionsSelected++;
        if (cmd.hasOption("z")) sourceOptionsSelected++;
        if (cmd.hasOption("c")) sourceOptionsSelected++;
        if (sourceOptionsSelected != 1) {
            printHelp(formatter, options, "Error: Exactly one source option must be specified (-u, -z, or -c)");
            System.exit(1);
        }

        sourceOptionsSelected = 0;
        if (cmd.hasOption("uc")) sourceOptionsSelected++;
        if (cmd.hasOption("lc")) sourceOptionsSelected++;
        if (cmd.hasOption("ic")) sourceOptionsSelected++;
        if (sourceOptionsSelected > 1) {
            printHelp(formatter, options, "Error: Exactly one, or no capitalisation option must be specified (-ic, -uc, or -ic)");
            System.exit(1);
        }

        sourceOptionsSelected = 0;
        if (cmd.hasOption("bpk")) sourceOptionsSelected++;
        if (cmd.hasOption("dpk")) sourceOptionsSelected++;
        if (cmd.hasOption("npk")) sourceOptionsSelected++;
        if (sourceOptionsSelected > 1) {
            printHelp(formatter, options, "Error: Exactly one, or no primary key option must be specified (-bpk, -dpk, -npk)");
            System.exit(1);
        }

        sourceOptionsSelected = 0;
        if (cmd.hasOption("bct")) sourceOptionsSelected++;
        if (cmd.hasOption("dct")) sourceOptionsSelected++;
        if (sourceOptionsSelected > 1) {
            printHelp(formatter, options, "Error: Exactly one, or no column type option must be specified (-bct, -dct)");
            System.exit(1);
        }

        if (cmd.getOptionValue("d") == null || !cmd.getOptionValue("d").startsWith("jdbc:")) {
            printHelp(formatter, options, "Error: -d (--database) parameter must be provided and a JDBC URL");
            System.exit(1);
        }
    }

    public static void main(String[] args) throws SQLException, IOException {

        Options options = new Options();
        setupCommandLineOptions(options);

        CommandLineParser parser = new DefaultParser();
        HelpFormatter formatter = new HelpFormatter();

        try {
            CommandLine cmd = parser.parse(options, args);

            if (cmd.hasOption("h")) {
                printHelp(formatter, options, null);
                return;
            }
            
            validateOptions(options, cmd, formatter);

            Path csvDirectory = MainHelper.getCsvDirectory(cmd);

            NameSanitizer.Capiatalization capiatalization = MainHelper.getCapiatalization(cmd);

            try (Connection connection = MainHelper.connectToDatabase(cmd)) {

                PkColumnDeterminer pkColumnDeterminer;
                if (cmd.hasOption("npk")) {
                    pkColumnDeterminer = new NoPks();
                } else if (cmd.hasOption("dpk")) {
                    pkColumnDeterminer = new DefaultPks();
                } else {
                    pkColumnDeterminer = new BirdPks();
                }

                ColumnTypeDeterminer columnTypeDeterminer;
                if (cmd.hasOption("dct")) {
                    columnTypeDeterminer = new DefaultColumnTypes();
                } else {
                    columnTypeDeterminer = new BirdColumnTypes();
                }

                MetadataLoader loader = new MetadataLoader(pkColumnDeterminer, columnTypeDeterminer, capiatalization);
                loader.loadDatabaseFromCsvs(connection, csvDirectory, null);

            }
        } catch (ParseException e) {
            printHelp(formatter, options, "Error parsing command line: " + e.getMessage());
            System.exit(1);
        }
    }




}
