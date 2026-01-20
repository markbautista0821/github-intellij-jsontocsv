package com.example.json2csv;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class CsvConverter {

    private final ObjectMapper mapper = new ObjectMapper();
    private static final String AAC_SYSTEM_ID = "http://ihis.sg/identifier/aac-center-id";

    // Formatter for filename: yyyyMMdd_HHmmss_SSS
    private static final DateTimeFormatter TIMESTAMP_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    public enum OutputFormat {
        CSV, XLSX
    }

    public void convertFolder(File inputDir, File outputDir, OutputFormat format, boolean aggregate, boolean sanitize,
            Consumer<String> logger,
            Consumer<Double> progressUpdater) {

        try (Stream<Path> walk = Files.walk(inputDir.toPath())) {
            List<Path> jsonFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().toLowerCase().endsWith(".json"))
                    .collect(Collectors.toList());

            if (jsonFiles.isEmpty()) {
                logger.accept("No JSON files found in " + inputDir);
                progressUpdater.accept(1.0);
                return;
            }

            Map<Path, List<Path>> filesByFolder = jsonFiles.stream()
                    .collect(Collectors.groupingBy(Path::getParent));

            int totalOperations = aggregate ? filesByFolder.size() : jsonFiles.size();
            int current = 0;

            for (Map.Entry<Path, List<Path>> entry : filesByFolder.entrySet()) {
                if (Thread.currentThread().isInterrupted()) {
                    logger.accept("Conversion cancelled.");
                    break;
                }

                Path folderPath = entry.getKey();
                List<Path> filesInFolder = entry.getValue();

                if (aggregate) {
                    try {
                        String relativeFolder = inputDir.toPath().relativize(folderPath).toString();
                        if (relativeFolder.isEmpty())
                            relativeFolder = folderPath.getFileName().toString();

                        logger.accept("Aggregating folder: " + relativeFolder);
                        convertFolderAggregated(folderPath, filesInFolder, outputDir, inputDir, format, sanitize);
                        logger.accept("Success: " + relativeFolder);
                    } catch (Exception e) {
                        logger.accept("Failed to aggregate folder " + folderPath + ": " + e.getMessage());
                        e.printStackTrace();
                    }
                    current++;
                    progressUpdater.accept((double) current / totalOperations);

                } else {
                    for (Path jsonFile : filesInFolder) {
                        if (Thread.currentThread().isInterrupted())
                            break;

                        String relativePath = inputDir.toPath().relativize(jsonFile).toString();
                        logger.accept("Processing: " + relativePath);
                        try {
                            convertFile(jsonFile, outputDir, inputDir, format, sanitize);
                            logger.accept("Success: " + relativePath);
                        } catch (Exception e) {
                            logger.accept("Failed: " + relativePath + " - " + e.getMessage());
                            e.printStackTrace();
                        }
                        current++;
                        progressUpdater.accept((double) current / totalOperations);
                    }
                }
            }

            logger.accept("All operations completed.");

        } catch (IOException e) {
            logger.accept("Error walking directory: " + e.getMessage());
        }
    }

    // Determine Headers based on Path keywords
    private Set<String> getHeadersForPath(String pathStr) {
        Set<String> headers = new LinkedHashSet<>();
        String lower = pathStr.toLowerCase();

        // Whitelist approach
        if (lower.contains("aac_report") ||
                lower.contains("event_report") ||
                lower.contains("resident_report") ||
                lower.contains("volunteerattendence_report") ||
                lower.contains("volunteer_attendance_report")) {

            headers.add("AAC_ID");
            headers.add("Raw_Resource");
        } else {
            headers.add("Raw_Resource");
        }
        return headers;
    }

    private String generateOutputFileName(String baseName, OutputFormat format) {
        String lower = baseName.toLowerCase();
        String prefix = "hsar_";
        String coreName = baseName;

        // Normalization Rules
        if (lower.contains("organisation_report")) {
            coreName = "organization";
        } else if (lower.contains("location_report")) {
            coreName = "location";
        } else if (lower.contains("event_reports") || lower.contains("event_report")) {
            coreName = "event_report";
        } else if (lower.contains("volunteerattendence_report") || lower.contains("volunteer_attendance_report")) {
            coreName = "volunteer_attendance_report";
        } else if (lower.contains("aac_report")) {
            coreName = "aac_report";
        } else if (lower.contains("resident_report")) {
            coreName = "resident_report";
        } else {
            // Default: just ensure lowercase
            coreName = lower.replace(".json", "");
        }

        // Construct Name: hsar_{core}_{yyyyMMdd}_{HHmmss}_{SSS}_{epoch}.ext
        LocalDateTime now = LocalDateTime.now();
        String timestamp = now.format(TIMESTAMP_FMT);
        long epoch = System.currentTimeMillis();

        String ext = format == OutputFormat.CSV ? ".csv" : ".xlsx";

        return prefix + coreName + "_" + timestamp + "_" + epoch + ext;
    }

    private void convertFolderAggregated(Path folderPath, List<Path> jsonFiles, File outputRoot, File inputRoot,
            OutputFormat format, boolean sanitize) throws IOException {
        List<Map<String, String>> allRecords = new ArrayList<>();

        // Determine headers
        Set<String> headers = getHeadersForPath(folderPath.toString());

        for (Path jsonFile : jsonFiles) {
            try {
                processJsonFile(jsonFile, allRecords, headers, sanitize);
            } catch (Exception e) {
                // log
            }
        }

        if (allRecords.isEmpty())
            return;

        // Generate NEW filename
        String folderName = folderPath.getFileName().toString();
        String outFileName = generateOutputFileName(folderName, format);

        // Flatten: Write directly to outputRoot
        Path outputPath = outputRoot.toPath().resolve(outFileName);
        // Files.createDirectories(outputPath.getParent()); // outputRoot already exists
        // or checked

        if (format == OutputFormat.CSV) {
            writeCsv(outputPath, headers, allRecords);
        } else {
            writeXlsx(outputPath, headers, allRecords);
        }
    }

    private void convertFile(Path jsonFile, File outputRoot, File inputRoot, OutputFormat format, boolean sanitize)
            throws IOException {
        List<Map<String, String>> records = new ArrayList<>();
        Set<String> headers = getHeadersForPath(jsonFile.toString());

        processJsonFile(jsonFile, records, headers, sanitize);

        // Generate NEW filename
        String originalName = jsonFile.getFileName().toString().replaceFirst("(?i)\\.json$", "");
        String outFileName = generateOutputFileName(originalName, format);

        // Flatten: Write directly to outputRoot
        Path outputPath = outputRoot.toPath().resolve(outFileName);

        // Files.createDirectories(outputPath.getParent());

        if (format == OutputFormat.CSV) {
            writeCsv(outputPath, headers, records);
        } else {
            writeXlsx(outputPath, headers, records);
        }
    }

    private void processJsonFile(Path jsonFile, List<Map<String, String>> recordCollector, Set<String> relevantHeaders,
            boolean sanitize) throws IOException {
        String jsonContent = readFileSafely(jsonFile);

        JsonNode rootNode = mapper.readTree(jsonContent);

        List<JsonNode> currentFileRecords = new ArrayList<>();
        if (rootNode.isArray()) {
            rootNode.forEach(currentFileRecords::add);
        } else if (rootNode.isObject()) {
            currentFileRecords.add(rootNode);
        } else {
            throw new IOException("JSON root is not an object or array");
        }

        for (JsonNode node : currentFileRecords) {
            if (node.isObject()) {
                Map<String, String> row = new HashMap<>();

                if (relevantHeaders.contains("AAC_ID")) {
                    String aacId = extractSpecificAacId(node);
                    row.put("AAC_ID", aacId);
                }

                if (relevantHeaders.contains("Raw_Resource")) {
                    String raw = node.toString();
                    raw = raw.trim();
                    if (sanitize) {
                        raw = raw.replace("\r", " ").replace("\n", " ").replace("\t", " ");
                    }
                    row.put("Raw_Resource", raw);
                }

                recordCollector.add(row);
            }
        }
    }

    private String extractSpecificAacId(JsonNode node) {
        String deepFound = findIdRecursive(node);
        if (!deepFound.isEmpty())
            return deepFound;

        if (node.has("AAC_ID"))
            return node.get("AAC_ID").asText("").trim();
        if (node.has("aac_id"))
            return node.get("aac_id").asText("").trim();
        if (node.has("aac"))
            return node.get("aac").asText("").trim();
        if (node.has("aacCenterId"))
            return node.get("aacCenterId").asText("").trim();

        return "";
    }

    private String findIdRecursive(JsonNode node) {
        if (node == null)
            return "";

        if (node.isObject() && isMatchingSystem(node)) {
            if (node.has("value")) {
                return node.get("value").asText("").trim();
            }
        }

        if (node.isObject()) {
            Iterator<JsonNode> elements = node.elements();
            while (elements.hasNext()) {
                String found = findIdRecursive(elements.next());
                if (!found.isEmpty())
                    return found;
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                String found = findIdRecursive(item);
                if (!found.isEmpty())
                    return found;
            }
        }

        return "";
    }

    private boolean isMatchingSystem(JsonNode node) {
        if (!node.has("system"))
            return false;
        String sys = node.get("system").asText("").trim();
        return AAC_SYSTEM_ID.equals(sys) || sys.endsWith("aac-center-id");
    }

    private String readFileSafely(Path p) throws IOException {
        byte[] bytes = Files.readAllBytes(p);
        try {
            int start = 0;
            if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                    && (bytes[2] & 0xFF) == 0xBF) {
                start = 3;
            }
            return new String(bytes, start, bytes.length - start, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // Fallback
        }
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private void writeCsv(Path path, Set<String> headers, List<Map<String, String>> records) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            writer.write("\ufeff");

            if (!headers.isEmpty()) {
                writer.write(String.join(",", headers));
                writer.write("\r\n");
            }

            for (Map<String, String> record : records) {
                List<String> rowValues = new ArrayList<>();
                for (String header : headers) {
                    String val = record.getOrDefault(header, "");
                    rowValues.add(escapeCsv(val));
                }
                writer.write(String.join(",", rowValues));
                writer.write("\r\n");
            }
        }
    }

    private void writeXlsx(Path path, Set<String> headers, List<Map<String, String>> records) throws IOException {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100)) {
            Sheet sheet = workbook.createSheet("Data");

            Row headerRow = sheet.createRow(0);
            int colIndex = 0;
            List<String> headerList = new ArrayList<>(headers);
            for (String header : headerList) {
                Cell cell = headerRow.createCell(colIndex++);
                cell.setCellValue(header);
            }

            int rowIndex = 1;
            for (Map<String, String> record : records) {
                Row row = sheet.createRow(rowIndex++);
                colIndex = 0;
                for (String header : headerList) {
                    Cell cell = row.createCell(colIndex++);
                    String val = record.getOrDefault(header, "");
                    // Excel limit
                    if (val.length() > 32767) {
                        val = val.substring(0, 32767);
                    }
                    cell.setCellValue(val);
                }
            }

            try (FileOutputStream fos = new FileOutputStream(path.toFile())) {
                workbook.write(fos);
            }
            workbook.dispose();
        }
    }

    private String escapeCsv(String value) {
        if (value == null)
            return "";
        boolean needsQuotes = value.contains(",") || value.contains("\"") || value.contains("\n")
                || value.contains("\r");
        if (needsQuotes) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
