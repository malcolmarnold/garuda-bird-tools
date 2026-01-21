package com.xenithal.garuda.birdtools.cli;

import org.apache.commons.cli.*;
import com.xenithal.garuda.birdtools.core.MetadataToJson;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class OutputMetadataToJson {

    private static void setupCommandLineOptions(Options options) {

        options.addOption("u", "zip-url", true, "URL from which to download ZIP containing metadata CSVs");
        options.addOption("z", "zip-path", true, "Path to local ZIP containing metadata CSVs");
        options.addOption("c", "csv-path", true, "Path to local directory containing metadata CSVs");
        options.addOption("d", "output-path", true, "Path to local directory to output JSON");
        //options.addOption("ma", "maintenance-agency", true, "Filter to a particular maintenance agency (eg SDD)");
        options.addOption("h", "help", false, "Show this help message");

    }

    private static void printHelp(HelpFormatter formatter, Options options, String message) {
        if (message != null) System.err.println(message + '\n');
        formatter.printHelp("java " + OutputMetadataToJson.class.getCanonicalName(), options);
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

        if (!cmd.hasOption("d")) {
            printHelp(formatter, options, "Error: Must provide an output directory (-d)");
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

            String h2JdbcUrl = "jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1";

            try (Connection connection = DriverManager.getConnection(h2JdbcUrl)) {

                Path outputDirectory = Paths.get(cmd.getOptionValue("d"));
                MetadataToJson metadataToJson = new MetadataToJson();
                metadataToJson.outputMetadataToJson(outputDirectory, csvDirectory, connection);

            }
        } catch (ParseException e) {
            printHelp(formatter, options, "Error parsing command line: " + e.getMessage());
            System.exit(1);
        }
    }




}
