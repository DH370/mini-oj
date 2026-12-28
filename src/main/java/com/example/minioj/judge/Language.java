package com.example.minioj.judge;

public enum Language {
    JAVA("eclipse-temurin:17-jdk", "Main.java", 2.0),
    PYTHON("python:3.12-slim", "main.py", 2.0);

    private final String image;
    private final String sourceFileName;
    private final double timeFactor;

    Language(String image, String sourceFileName, double timeFactor) {
        this.image = image;
        this.sourceFileName = sourceFileName;
        this.timeFactor = timeFactor;
    }

    public String image() {
        return image;
    }

    public String sourceFileName() {
        return sourceFileName;
    }

    public double timeFactor() {
        return timeFactor;
    }
}
