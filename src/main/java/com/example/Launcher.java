package com.example;

import javafx.application.Application;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

public class Launcher {
    public static void main(String[] args) {
        try {
            String base = System.getenv("APPDATA");
            if (base == null) base = System.getProperty("user.home");
            Path logDir = Paths.get(base, "VIS Exam App");
            Files.createDirectories(logDir);
            PrintStream err = new PrintStream(
                    Files.newOutputStream(logDir.resolve("error.log"),
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND),
                    true, "UTF-8");
            System.setErr(err);
            err.println("=== Launch " + java.time.LocalDateTime.now() + " ===");
        } catch (Exception ignored) {
            // fall back to default stderr if we can't open the log
        }
        Application.launch(App.class, args);
    }
}