package com.example.minioj.leaderboard;

import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class LeaderboardService {

    private final LeaderboardMapper leaderboardMapper;

    public LeaderboardService(LeaderboardMapper leaderboardMapper) {
        this.leaderboardMapper = leaderboardMapper;
    }

    public List<LeaderboardRow> rows() {
        return leaderboardMapper.selectLeaderboard();
    }
}
