package com.example.minioj.leaderboard;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface LeaderboardMapper {

    @Select("""
            SELECT u.username AS username,
                   COUNT(DISTINCT CASE WHEN s.result = 'AC' AND p.is_public = 1 AND p.is_deleted = 0 THEN s.problem_id END) AS solved,
                   COUNT(CASE WHEN p.is_public = 1 AND p.is_deleted = 0 THEN s.id END) AS total_submissions,
                   MIN(CASE WHEN s.result = 'AC' AND p.is_public = 1 AND p.is_deleted = 0 THEN s.finished_at END) AS first_ac_at
            FROM users u
            LEFT JOIN submissions s ON s.user_id = u.id
            LEFT JOIN problems p ON p.id = s.problem_id
            WHERE u.role = 'USER'
            GROUP BY u.id, u.username
            ORDER BY solved DESC, total_submissions ASC, first_ac_at ASC, u.id ASC
            """)
    List<LeaderboardRow> selectLeaderboard();
}
