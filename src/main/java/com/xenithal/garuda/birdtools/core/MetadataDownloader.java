package com.xenithal.garuda.birdtools.core;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class MetadataDownloader {

    public static final String DEFAULT_DOWNLOAD_URL = "https://bird.ecb.europa.eu/excel/export/metadata";

    private static final String HTTP_REQUEST_BODY = "{\"entities\":[\"all\"],\"format\":\"csv\",\"tids\":null,\"validOn\":null}";

    public void download(Path targetPath, String urlString) throws IOException {

        URL url = new URL(urlString);

        // Open connection
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        // Set up the POST request
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "/");
        connection.setDoOutput(true);

        // Write request body
        try (OutputStream os = connection.getOutputStream()) {
            byte[] input = HTTP_REQUEST_BODY.getBytes(StandardCharsets.UTF_8);
            os.write(input, 0, input.length);
        }

        // Check response code
        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new IOException("HTTP request failed with response code: " + responseCode);
        }

        // Read response and save to file
        try (InputStream inputStream = connection.getInputStream();
             OutputStream outputStream = Files.newOutputStream(targetPath)) {
    
            byte[] buffer = new byte[4096];
            int bytesRead;
            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }
        }
    }
}
