package com.example.minioj.judge;

public record CompileResult(boolean success, boolean dockerError, String output) {
}
