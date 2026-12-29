package com.example.minioj.web;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Component("dateTimeFormat")
public class DateTimeFormat {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public String format(LocalDateTime value) {
        return value == null ? "" : FORMATTER.format(value);
    }
}
