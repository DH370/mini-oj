CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(20) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(16) NOT NULL,
    created_at DATETIME(3) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS problems (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    description MEDIUMTEXT NOT NULL,
    difficulty VARCHAR(16) NOT NULL,
    time_limit_ms INT NOT NULL,
    memory_limit_mb INT NOT NULL,
    is_public TINYINT(1) NOT NULL DEFAULT 1,
    is_deleted TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS test_cases (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    problem_id BIGINT NOT NULL,
    input MEDIUMTEXT NOT NULL,
    expected_output MEDIUMTEXT NOT NULL,
    is_sample TINYINT(1) NOT NULL DEFAULT 0,
    order_no INT NOT NULL DEFAULT 1,
    INDEX idx_tc_problem (problem_id),
    UNIQUE KEY uk_tc_problem_order (problem_id, order_no),
    CONSTRAINT fk_tc_problem FOREIGN KEY (problem_id) REFERENCES problems(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS submissions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    problem_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    language VARCHAR(16) NOT NULL,
    source_code MEDIUMTEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    result VARCHAR(16) NULL,
    passed_cases INT NOT NULL DEFAULT 0,
    total_cases INT NOT NULL DEFAULT 0,
    time_used_ms INT NOT NULL DEFAULT 0,
    memory_used_kb INT NOT NULL DEFAULT 0,
    compile_output TEXT NULL,
    judge_token VARCHAR(36) NULL,
    judge_heartbeat_at DATETIME(3) NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    started_at DATETIME(3) NULL,
    finished_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL,
    INDEX idx_sub_status_id (status, id),
    INDEX idx_sub_problem_created (problem_id, created_at),
    INDEX idx_sub_user_created (user_id, created_at),
    INDEX idx_sub_user_id (user_id, id),
    INDEX idx_sub_problem_user_id (problem_id, user_id, id),
    CONSTRAINT fk_sub_problem FOREIGN KEY (problem_id) REFERENCES problems(id),
    CONSTRAINT fk_sub_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS submission_cases (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    submission_id BIGINT NOT NULL,
    case_no INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    time_ms INT NOT NULL DEFAULT 0,
    memory_kb INT NOT NULL DEFAULT 0,
    output_preview VARCHAR(500) NULL,
    INDEX idx_sc_submission (submission_id),
    UNIQUE KEY uk_sc_sub_case (submission_id, case_no),
    CONSTRAINT fk_sc_submission FOREIGN KEY (submission_id) REFERENCES submissions(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Existing databases created before these columns/indexes were added are migrated
-- by SchemaMigration (ApplicationRunner, @Order HIGHEST_PRECEDENCE) before seed data runs.
