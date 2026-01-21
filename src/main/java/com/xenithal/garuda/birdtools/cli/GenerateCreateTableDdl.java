package com.xenithal.garuda.birdtools.cli;

import org.apache.commons.cli.*;
import org.jooq.SQLDialect;
import com.xenithal.garuda.birdtools.core.MetadataToDdl;
import com.xenithal.garuda.birdtools.core.NameSanitizer;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class GenerateCreateTableDdl {

    private static final int DEFAULT_IDENTIFIER_MAX_LENGTH = 60;
    private static final int MIN_IDENTIFIER_MAX_LENGTH = 30;
    private static final String DEFAULT_SQL_DIALECT = "DEFAULT";

    private static void setupCommandLineOptions(Options options) {

        options.addOption("u", "zip-url", true, "URL from which to download ZIP containing metadata CSVs");
        options.addOption("z", "zip-path", true, "Path to local ZIP containing metadata CSVs");
        options.addOption("c", "csv-path", true, "Path to local directory containing metadata CSVs");
        options.addOption("o", "output-file", true, "File to output DDL (default STDOUT");
        options.addOption("m", "maintenance-agency", true, "Filter to a particular maintenance agency ID (eg SDD)");
        options.addOption("f", "framework", true, "Filter to a framework ID (eg BIRD)");
        options.addOption("cu", "cube", true, "Filter to a single cube ID (eg BIRD_INSTRMNT_EIL_1)");
        options.addOption("uc", "upper-case", false, "Convert all table and column names to upper case");
        options.addOption("lc", "lower-case", false, "Convert all table and column names to lower case");
        options.addOption("ic", "initial-case", false, "Convert all table and column names to initial (pascal) case, underscores removed");
        options.addOption("l", "identifier-max-length", true, "Maximum length of identifiers (default: 60)");
        options.addOption("d", "sql-dialect", true, "SQL dialect to use, valid options: DEFAULT, H2, HSQLDB, MARIADB, MYSQL, POSTGRES, SQLITE");
        options.addOption("h", "help", false, "Show this help message");

    }

    private static void printHelp(HelpFormatter formatter, Options options, String message) {
        if (message != null) System.err.println(message + '\n');
        formatter.printHelp("java " + GenerateCreateTableDdl.class.getCanonicalName(), options);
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
    }

    private static int getIdentifierMaxLength(Options options, CommandLine cmd, HelpFormatter formatter) {
        int i = DEFAULT_IDENTIFIER_MAX_LENGTH;
        if (cmd.hasOption("l")) {
            try {
                i = Integer.parseInt(cmd.getOptionValue("l"));
                if (i <= MIN_IDENTIFIER_MAX_LENGTH) {
                    printHelp(formatter, options, "Error: -l (--identifier-max-length) must be greater than " + MIN_IDENTIFIER_MAX_LENGTH);
                    System.exit(1);
                }
            } catch (NumberFormatException e) {
                printHelp(formatter, options, "Error: -l (--identifier-max-length) must be a number");
                System.exit(1);
            }
        }
        return i;
    }

    private static SQLDialect getSqlDialect(Options options, CommandLine cmd, HelpFormatter formatter) {
        String sqlDialectValue = cmd.hasOption("d") ? cmd.getOptionValue("d") : DEFAULT_SQL_DIALECT;
        try {
            return SQLDialect.valueOf(sqlDialectValue);
        } catch (IllegalArgumentException e) {
            printHelp(formatter, options,
                    "Error: -d (--sql-dialect) must be one of: DEFAULT, H2, HSQLDB, MARIADB, MYSQL, POSTGRES, SQLITE");
            System.exit(1);
            return null;
        }
    }

    private static PrintWriter getOutput(CommandLine cmd) throws IOException {
        PrintWriter output;
        if (cmd.hasOption("o")) {
            Path outputPath = Paths.get(cmd.getOptionValue("o"));
            if (Files.exists(outputPath)) {
                Files.delete(outputPath);
            }
            output = new PrintWriter(Files.newBufferedWriter(outputPath));
        } else {
            output = new PrintWriter(System.out);
        }
        return output;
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
            PrintWriter output = getOutput(cmd);
            NameSanitizer.Capiatalization capiatalization = MainHelper.getCapiatalization(cmd);
            String maintenanceAgency = cmd.getOptionValue("m");
            String framework = cmd.getOptionValue("f");
            String cube = cmd.getOptionValue("cu");
            int identifierMaxLength = getIdentifierMaxLength(options, cmd, formatter);
            SQLDialect sqlDialect = getSqlDialect(options, cmd, formatter);

            String h2JdbcUrl = "jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1";
            try (Connection connection = DriverManager.getConnection(h2JdbcUrl)) {

                MetadataToDdl metadataToDdl = new MetadataToDdl();
                metadataToDdl.outputCreateTableDdl(output, csvDirectory, connection, capiatalization,
                        maintenanceAgency, framework, cube, identifierMaxLength, sqlDialect);

            }
        } catch (ParseException e) {
            printHelp(formatter, options, "Error parsing command line: " + e.getMessage());
            System.exit(1);
        }
    }

}
