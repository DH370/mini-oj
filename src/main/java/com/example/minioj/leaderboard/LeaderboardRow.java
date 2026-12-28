package com.example.minioj.leaderboard;

import java.time.LocalDateTime;

public class LeaderboardRow {

    private String username;
    private int solved;
    private int totalSubmissions;
    private LocalDateTime firstAcAt;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public int getSolved() {
        return solved;
    }

    public void setSolved(int solved) {
        this.solved = solved;
    }

    public int getTotalSubmissions() {
        return totalSubmissions;
    }

    public void setTotalSubmissions(int totalSubmissions) {
        this.totalSubmissions = totalSubmissions;
    }

    public LocalDateTime getFirstAcAt() {
        return firstAcAt;
    }

    public void setFirstAcAt(LocalDateTime firstAcAt) {
        this.firstAcAt = firstAcAt;
    }
}
