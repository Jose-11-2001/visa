package com.example;

import com.example.screens.LandingScreen;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.io.*;
import java.net.URISyntaxException;
import java.nio.file.*;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public class App extends Application {

    private static final String MODEL_NAME = "vosk-model-small-en-us-0.15";

    private static Stage primaryStage;

    @Override
    public void start(Stage stage) {
        // Extract Vosk model BEFORE building the UI
        ensureModelExtracted();

        primaryStage = stage;
        stage.setTitle("VIS Exam App");
        stage.setScene(new Scene(new LandingScreen().build(), 900, 650));
        stage.show();
    }

    public static void navigate(javafx.scene.Parent root) {
        primaryStage.setScene(new Scene(root, 900, 650));
    }

    public static void main(String[] args) {
        launch(args);
    }

    /**
     * Copies the bundled Vosk model from inside the jar to
     * %APPDATA%\VIS Exam App\models\vosk-model-small-en-us-0.15\
     * on first launch. Does nothing on subsequent launches if
     * the folder already exists.
     */
    private static void ensureModelExtracted() {
        try {
            String appData = System.getenv("APPDATA");
            if (appData == null) {
                appData = System.getProperty("user.home");
            }
            Path targetDir = Paths.get(appData, "VIS Exam App", "models", MODEL_NAME);
            if (Files.exists(targetDir)) {
                System.out.println(">>> Model already present at: " + targetDir);
                return;
            }

            System.out.println(">>> First launch: extracting Vosk model…");

            // Find where we're running from (jar vs IDE)
            Path jarPath = getJarPath();
            if (jarPath != null && Files.exists(jarPath)) {
                extractModelFromJar(jarPath, targetDir);
            } else {
                // Running from IDE (target/classes): copy from resources dir
                copyFromResourcesDir(targetDir);
            }

            System.out.println(">>> Model extracted to: " + targetDir);
        } catch (Exception e) {
            System.err.println(">>> Model extraction failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /** Path of the current jar file, or null if running from classes. */
    private static Path getJarPath() {
        try {
            return Paths.get(App.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** Extract the model from the jar (production / installer). */
    private static void extractModelFromJar(Path jarPath, Path targetDir) throws IOException {
        String prefix = "models/" + MODEL_NAME + "/";
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            byte[] buf = new byte[8192];
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.startsWith(prefix) || name.equals(prefix))
                    continue;

                String relPath = name.substring(prefix.length());
                Path out = targetDir.resolve(relPath);
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (InputStream in = jar.getInputStream(entry);
                            OutputStream os = Files.newOutputStream(out)) {
                        int n;
                        while ((n = in.read(buf)) > 0)
                            os.write(buf, 0, n);
                    }
                }
            }
        }
    }

    /** Copy from src/main/resources when running inside the IDE. */
    private static void copyFromResourcesDir(Path targetDir) throws IOException {
        Path src = Paths.get("src", "main", "resources", "models", MODEL_NAME);
        if (!Files.exists(src)) {
            throw new IOException("Model not found in resources: " + src.toAbsolutePath());
        }
        try (java.util.stream.Stream<Path> stream = Files.walk(src)) {
            stream.forEach(p -> {
                try {
                    Path rel = src.relativize(p);
                    Path dest = targetDir.resolve(rel);
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(dest);
                    } else {
                        Files.createDirectories(dest.getParent());
                        Files.copy(p, dest, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }
}