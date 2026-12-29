package com.example.minioj.submission;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SubmissionMapper extends BaseMapper<Submission> {

    @Select("SELECT id FROM submissions WHERE status = 'PENDING' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED")
    Long lockNextPendingId();

    @Update("UPDATE submissions SET status = 'JUDGING', judge_token = #{token}, started_at = NOW(3), judge_heartbeat_at = NOW(3), attempt_count = attempt_count + 1 WHERE id = #{id} AND status = 'PENDING'")
    int markJudging(@Param("id") long id, @Param("token") String token);

    @Update("UPDATE submissions SET judge_heartbeat_at = NOW(3) WHERE id = #{id} AND status = 'JUDGING' AND judge_token = #{token}")
    int touchHeartbeat(@Param("id") long id, @Param("token") String token);

    @Update("<script>UPDATE submissions SET status = 'PENDING', judge_token = NULL, started_at = NULL, judge_heartbeat_at = NULL "
            + "WHERE status = 'JUDGING' AND (judge_heartbeat_at IS NULL OR judge_heartbeat_at &lt; TIMESTAMPADD(MICROSECOND, -(#{staleTimeoutMs} * 1000), NOW(3))) "
            + "AND attempt_count &lt; #{maxAttempts}</script>")
    int recoverStale(@Param("maxAttempts") int maxAttempts, @Param("staleTimeoutMs") long staleTimeoutMs);

    @Update("<script>UPDATE submissions SET status = 'FINISHED', result = 'SE', finished_at = NOW(3), judge_token = NULL "
            + "WHERE status = 'JUDGING' AND (judge_heartbeat_at IS NULL OR judge_heartbeat_at &lt; TIMESTAMPADD(MICROSECOND, -(#{staleTimeoutMs} * 1000), NOW(3))) "
            + "AND attempt_count &gt;= #{maxAttempts}</script>")
    int failExhaustedStale(@Param("maxAttempts") int maxAttempts, @Param("staleTimeoutMs") long staleTimeoutMs);

    @Select("SELECT COUNT(*) FROM submissions WHERE user_id = #{userId} AND status IN ('PENDING', 'JUDGING')")
    long countActiveByUser(@Param("userId") long userId);

    @Update("UPDATE submissions SET status = 'FINISHED', result = #{result}, passed_cases = #{passedCases}, total_cases = #{totalCases}, time_used_ms = #{timeUsedMs}, memory_used_kb = #{memoryUsedKb}, compile_output = #{compileOutput}, finished_at = NOW(3) WHERE id = #{id} AND status = 'JUDGING' AND judge_token = #{token}")
    int finish(@Param("id") long id,
               @Param("token") String token,
               @Param("result") String result,
               @Param("passedCases") int passedCases,
               @Param("totalCases") int totalCases,
               @Param("timeUsedMs") long timeUsedMs,
               @Param("memoryUsedKb") long memoryUsedKb,
               @Param("compileOutput") String compileOutput);
}
