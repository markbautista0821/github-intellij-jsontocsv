package com.example.json2csv;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

import java.io.File;
import java.util.function.Consumer;

public class MainApp extends Application {

    private TextField inputField;
    private TextField outputField;
    private ComboBox<CsvConverter.OutputFormat> formatComboBox;
    private CheckBox aggregateCheckBox;
    private CheckBox sanitizeCheckBox;
    private TextArea logArea;
    private ProgressBar progressBar;
    private Button convertButton;
    private Label statusLabel;

    private final CsvConverter converter = new CsvConverter();

    private boolean isRunning = false;

    @Override
    public void start(Stage primaryStage) {
        primaryStage.setTitle("AAC KPI JSON Converter V6 (Minimal)");

        // Input
        Label inputLabel = new Label("Input Folder (Recursive *.json):");
        inputField = new TextField();
        inputField.setEditable(false);
        inputField.setPromptText("Select folder containing JSON files...");
        Button inputBtn = new Button("Browse...");
        inputBtn.setOnAction(e -> chooseDirectory(primaryStage, inputField));
        HBox inputBox = new HBox(10, inputField, inputBtn);
        HBox.setHgrow(inputField, Priority.ALWAYS);

        // Output
        Label outputLabel = new Label("Output Folder:");
        outputField = new TextField();
        outputField.setEditable(false);
        outputField.setPromptText("Select destination folder...");
        Button outputBtn = new Button("Browse...");
        outputBtn.setOnAction(e -> chooseDirectory(primaryStage, outputField));
        HBox outputBox = new HBox(10, outputField, outputBtn);
        HBox.setHgrow(outputField, Priority.ALWAYS);

        // Options Row 1
        Label formatLabel = new Label("Output Format:");
        formatComboBox = new ComboBox<>();
        formatComboBox.getItems().setAll(CsvConverter.OutputFormat.values());
        formatComboBox.setValue(CsvConverter.OutputFormat.CSV);

        aggregateCheckBox = new CheckBox("Aggregate by folder");
        aggregateCheckBox.setSelected(true);

        HBox optionsBox1 = new HBox(20, formatLabel, aggregateCheckBox);

        // Options Row 2
        sanitizeCheckBox = new CheckBox("Sanitize Values (Trim & Replace Control Chars)");
        sanitizeCheckBox.setSelected(true);

        HBox optionsBox2 = new HBox(20, sanitizeCheckBox);

        // Controls
        convertButton = new Button("Convert");
        convertButton.setMaxWidth(Double.MAX_VALUE);
        convertButton.setOnAction(e -> startConversion());

        progressBar = new ProgressBar(0);
        progressBar.setMaxWidth(Double.MAX_VALUE);

        statusLabel = new Label("Ready");

        logArea = new TextArea();
        logArea.setEditable(false);
        logArea.setPrefHeight(200);

        // Layout
        VBox root = new VBox(15);
        root.setPadding(new Insets(20));
        root.getChildren().addAll(
                inputLabel, inputBox,
                outputLabel, outputBox,
                optionsBox1,
                optionsBox2,
                convertButton,
                statusLabel,
                progressBar,
                new Label("Logs:"),
                logArea);

        Scene scene = new Scene(root, 700, 600);
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void chooseDirectory(Stage stage, TextField targetField) {
        DirectoryChooser chooser = new DirectoryChooser();
        File selected = chooser.showDialog(stage);
        if (selected != null) {
            targetField.setText(selected.getAbsolutePath());
        }
    }

    private void startConversion() {
        if (isRunning)
            return;

        String inputPath = inputField.getText();
        String outputPath = outputField.getText();

        if (inputPath.isEmpty() || outputPath.isEmpty()) {
            log("Error: Please select both input and output directories.");
            return;
        }

        File inputDir = new File(inputPath);
        File outputDir = new File(outputPath);

        CsvConverter.OutputFormat selectedFormat = formatComboBox.getValue();
        boolean aggregate = aggregateCheckBox.isSelected();
        boolean sanitize = sanitizeCheckBox.isSelected();

        if (!inputDir.exists() || !inputDir.isDirectory()) {
            log("Error: Input path is not a valid directory.");
            return;
        }

        isRunning = true;
        setUIEnabled(false);
        progressBar.setProgress(0);
        log("Starting conversion...");
        statusLabel.setText("Converting...");

        Task<Void> conversionTask = new Task<>() {
            @Override
            protected Void call() throws Exception {
                Consumer<String> logger = msg -> Platform.runLater(() -> log(msg));
                Consumer<Double> progressUpdater = p -> updateProgress(p, 1.0);

                converter.convertFolder(inputDir, outputDir, selectedFormat, aggregate, sanitize, logger,
                        progressUpdater);
                return null;
            }
        };

        conversionTask.setOnSucceeded(e -> {
            log("Conversion finished successfully.");
            statusLabel.setText("Completed");
            cleanup();
            progressBar.setProgress(1.0);
        });

        conversionTask.setOnFailed(e -> {
            log("Conversion failed: " + conversionTask.getException().getMessage());
            statusLabel.setText("Failed");
            cleanup();
        });

        progressBar.progressProperty().bind(conversionTask.progressProperty());

        new Thread(conversionTask).start();
    }

    private void log(String message) {
        logArea.appendText(message + "\n");
    }

    private void setUIEnabled(boolean enabled) {
        inputField.getParent().setDisable(!enabled);
        outputField.getParent().setDisable(!enabled);
        formatComboBox.setDisable(!enabled);
        aggregateCheckBox.setDisable(!enabled);
        sanitizeCheckBox.setDisable(!enabled);
        convertButton.setDisable(!enabled);
    }

    private void cleanup() {
        isRunning = false;
        setUIEnabled(true);
        progressBar.progressProperty().unbind();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
