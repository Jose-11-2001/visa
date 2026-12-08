package com.example.screens;

import com.example.App;
import com.example.components.BigButton;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

import java.util.function.Supplier;

public class LandingScreen {

    public Parent build() {
        Label title = new Label("VIS Exam App");
        title.setFont(Font.font("Arial", FontWeight.BOLD, 48));

        Label subtitle = new Label(
                "Accessible learning and exams for visually impaired students");
        subtitle.setFont(Font.font("Arial", 20));
        subtitle.setStyle("-fx-text-fill: #555;");

        BigButton studyBtn = new BigButton("Study Notes (Read PDF)");
        studyBtn.setOnAction(e -> safeNavigate(() -> new StudyScreen().build()));

        BigButton studentBtn = new BigButton("Take Exam");
        studentBtn.setOnAction(e -> safeNavigate(() -> new StudentScreen().build()));

        BigButton teacherBtn = BigButton.accent("I am a Teacher");
        teacherBtn.setOnAction(e -> safeNavigate(() -> new TeacherScreen().build()));

        VBox root = new VBox(20, title, subtitle, studyBtn, studentBtn, teacherBtn);
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(60));
        root.setStyle("-fx-background-color: white;");
        return root;
    }

    private void safeNavigate(Supplier<Parent> factory) {
        try {
            App.navigate(factory.get());
        } catch (Throwable t) {
            t.printStackTrace(); // also goes to error.log via Launcher redirect
            Alert a = new Alert(Alert.AlertType.ERROR);
            a.setHeaderText("Could not open this screen");
            a.setContentText(t.getClass().getSimpleName()
                    + (t.getMessage() != null ? ": " + t.getMessage() : ""));
            a.showAndWait();
        }
    }
}