-- 已有库补上实验协作表和工程师账号。可重复执行，不删除预约。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS experiment_plan (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    plan_no          VARCHAR(32)   NOT NULL,
    reservation_id   BIGINT        NOT NULL,
    author_user_id   BIGINT        NOT NULL,
    department       VARCHAR(64)   NOT NULL,
    equipment        VARCHAR(200)  NOT NULL,
    principle        VARCHAR(800)  NOT NULL,
    steps            VARCHAR(1500) NOT NULL,
    due_at           DATETIME(3)   NOT NULL,
    lead_status      VARCHAR(16)   NOT NULL,
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_no (plan_no),
    UNIQUE KEY uk_plan_reservation (reservation_id),
    CONSTRAINT fk_plan_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT fk_plan_author FOREIGN KEY (author_user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS experiment_result (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    result_no        VARCHAR(32)   NOT NULL,
    reservation_id   BIGINT        NOT NULL,
    author_user_id   BIGINT        NOT NULL,
    title            VARCHAR(80)   NOT NULL,
    summary          VARCHAR(1000) NOT NULL,
    storage_kind     VARCHAR(16)   NOT NULL,
    object_key       VARCHAR(255)  NOT NULL,
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_result_no (result_no),
    KEY idx_result_reservation (reservation_id, id),
    CONSTRAINT fk_result_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT fk_result_author FOREIGN KEY (author_user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO `user` (user_no, username, password_hash, role, training_status)
SELECT 'U-ENGINEER01', 'engineer01', '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO', 'ENGINEER', 'NOT_APPLICABLE'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `user` WHERE username = 'engineer01');
