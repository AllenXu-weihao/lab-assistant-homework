-- 校园实验室智能服务平台
-- 时区 Asia/Shanghai。预约按整点、整间实验室独占。
-- 同一实验室同一小时由 reservation_slot 的唯一键保证不重复占用。

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS agent_trace;
DROP TABLE IF EXISTS action_execution;
DROP TABLE IF EXISTS knowledge_chunk;
DROP TABLE IF EXISTS knowledge_document;
DROP TABLE IF EXISTS repair_ticket;
DROP TABLE IF EXISTS reservation_slot;
DROP TABLE IF EXISTS reservation;
DROP TABLE IF EXISTS lab;
DROP TABLE IF EXISTS `user`;

SET FOREIGN_KEY_CHECKS = 1;

CREATE TABLE `user` (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    user_no          VARCHAR(32)  NOT NULL COMMENT '用户编号',
    username         VARCHAR(64)  NOT NULL COMMENT '登录账号',
    password_hash    VARCHAR(100) NOT NULL COMMENT '密码摘要，禁止明文',
    role             VARCHAR(16)  NOT NULL COMMENT 'STUDENT 或 ADMIN',
    training_status  VARCHAR(20)  NOT NULL COMMENT 'PASSED、NOT_PASSED、NOT_APPLICABLE',
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_no (user_no),
    UNIQUE KEY uk_user_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE lab (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    lab_code          VARCHAR(32)  NOT NULL COMMENT '实验室编号，如 LAB-A301',
    name              VARCHAR(64)  NOT NULL,
    capacity          INT          NOT NULL,
    equipment_desc    VARCHAR(255) NOT NULL COMMENT '主要设备',
    open_start        TIME         NOT NULL COMMENT '工作日开放开始，含该时刻',
    open_end          TIME         NOT NULL COMMENT '工作日开放结束，不含该时刻',
    require_training  TINYINT(1)   NOT NULL COMMENT '1 表示预约人必须已通过安全培训',
    status            VARCHAR(16)  NOT NULL COMMENT 'OPEN 或 MAINTENANCE',
    created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_lab_code (lab_code),
    CONSTRAINT ck_lab_capacity CHECK (capacity > 0),
    CONSTRAINT ck_lab_open_time CHECK (open_end > open_start)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE reservation (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    reservation_no     VARCHAR(32)  NOT NULL COMMENT '预约编号',
    user_id            BIGINT       NOT NULL,
    lab_id             BIGINT       NOT NULL,
    start_time         DATETIME(3)  NOT NULL,
    end_time           DATETIME(3)  NOT NULL,
    participant_count  INT          NOT NULL,
    status             VARCHAR(16)  NOT NULL COMMENT 'CONFIRMED 或 CANCELLED',
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_reservation_no (reservation_no),
    KEY idx_reservation_user_status (user_id, status, end_time),
    KEY idx_reservation_lab_time (lab_id, start_time, end_time),
    CONSTRAINT fk_reservation_user FOREIGN KEY (user_id) REFERENCES `user` (id),
    CONSTRAINT fk_reservation_lab FOREIGN KEY (lab_id) REFERENCES lab (id),
    CONSTRAINT ck_reservation_count CHECK (participant_count > 0),
    CONSTRAINT ck_reservation_time CHECK (end_time > start_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- 每个整点一行。唯一键是时段冲突的最终保障，不能只靠先查再插。
CREATE TABLE reservation_slot (
    id              BIGINT      NOT NULL AUTO_INCREMENT,
    reservation_id  BIGINT      NOT NULL,
    lab_id          BIGINT      NOT NULL,
    slot_start      DATETIME(3) NOT NULL COMMENT '整点开始，区间为 [slot_start, slot_start + 1h)',
    PRIMARY KEY (id),
    UNIQUE KEY uk_lab_slot (lab_id, slot_start),
    KEY idx_slot_reservation (reservation_id),
    CONSTRAINT fk_slot_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT fk_slot_lab FOREIGN KEY (lab_id) REFERENCES lab (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE repair_ticket (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    ticket_no    VARCHAR(32)   NOT NULL,
    user_id      BIGINT        NOT NULL,
    lab_id       BIGINT        NOT NULL,
    description  VARCHAR(1000) NOT NULL,
    status       VARCHAR(16)   NOT NULL COMMENT 'SUBMITTED、PROCESSING、DONE',
    created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_no (ticket_no),
    KEY idx_ticket_user (user_id, created_at),
    KEY idx_ticket_lab_status (lab_id, status),
    CONSTRAINT fk_ticket_user FOREIGN KEY (user_id) REFERENCES `user` (id),
    CONSTRAINT fk_ticket_lab FOREIGN KEY (lab_id) REFERENCES lab (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE knowledge_document (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    doc_code         VARCHAR(64)  NOT NULL COMMENT '逻辑文档编号，多版本共用',
    version          VARCHAR(16)  NOT NULL,
    title            VARCHAR(128) NOT NULL,
    effective_at     DATETIME(3)  NOT NULL,
    applicable_labs  VARCHAR(255) NOT NULL COMMENT '适用实验室编号，多个用逗号分隔；ALL 表示全部',
    publish_status   VARCHAR(16)  NOT NULL COMMENT 'DRAFT、PUBLISHED、DISABLED',
    index_status     VARCHAR(16)  NOT NULL COMMENT 'PENDING、INDEXED、FAILED',
    failure_reason   VARCHAR(500) NULL,
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_doc_version (doc_code, version),
    KEY idx_doc_publish (publish_status, doc_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE knowledge_chunk (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    chunk_code    VARCHAR(64)  NOT NULL,
    document_id   BIGINT       NOT NULL,
    seq_no        INT          NOT NULL,
    content       TEXT         NOT NULL,
    vector_id     VARCHAR(128) NULL COMMENT '向量库中的记录编号',
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_chunk_code (chunk_code),
    UNIQUE KEY uk_chunk_seq (document_id, seq_no),
    CONSTRAINT fk_chunk_document FOREIGN KEY (document_id) REFERENCES knowledge_document (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- 确认动作的数据库幂等依据。同一 action_id 只能有一行。
CREATE TABLE action_execution (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    action_id       CHAR(36)     NOT NULL,
    user_id         BIGINT       NOT NULL,
    action_type     VARCHAR(32)  NOT NULL,
    status          VARCHAR(16)  NOT NULL COMMENT 'PENDING、SUCCEEDED、FAILED',
    business_no     VARCHAR(64)  NULL,
    result_summary  VARCHAR(500) NULL,
    created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_action_id (action_id),
    KEY idx_action_user (user_id, created_at),
    CONSTRAINT fk_action_user FOREIGN KEY (user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- 跨院系来本组做实验时，方案挂在已确认的整间预约上。一台设备不单独占槽。
CREATE TABLE experiment_plan (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    plan_no          VARCHAR(32)   NOT NULL,
    reservation_id   BIGINT        NOT NULL,
    author_user_id   BIGINT        NOT NULL,
    department       VARCHAR(64)   NOT NULL COMMENT '来访院系或课题组',
    equipment        VARCHAR(200)  NOT NULL COMMENT '要用到的设备，不是独立预约对象',
    principle        VARCHAR(800)  NOT NULL,
    steps            VARCHAR(1500) NOT NULL,
    due_at           DATETIME(3)   NOT NULL COMMENT '开始前 48 小时',
    lead_status      VARCHAR(16)   NOT NULL COMMENT 'ON_TIME 或 SHORT',
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_no (plan_no),
    UNIQUE KEY uk_plan_reservation (reservation_id),
    CONSTRAINT fk_plan_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT fk_plan_author FOREIGN KEY (author_user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- 实验结果的共享目录。storage_kind=LOCAL 时文件在本机；OBJECT 接口留出但未接通上传。
CREATE TABLE experiment_result (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    result_no        VARCHAR(32)   NOT NULL,
    reservation_id   BIGINT        NOT NULL,
    author_user_id   BIGINT        NOT NULL,
    title            VARCHAR(80)   NOT NULL,
    summary          VARCHAR(1000) NOT NULL,
    storage_kind     VARCHAR(16)   NOT NULL COMMENT 'LOCAL 或 OBJECT',
    object_key       VARCHAR(255)  NOT NULL,
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_result_no (result_no),
    KEY idx_result_reservation (reservation_id, id),
    CONSTRAINT fk_result_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT fk_result_author FOREIGN KEY (author_user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE agent_trace (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    request_id      VARCHAR(64)   NOT NULL,
    session_id      VARCHAR(64)   NOT NULL,
    user_id         BIGINT        NOT NULL,
    tool_name       VARCHAR(64)   NOT NULL,
    masked_args     VARCHAR(1000) NULL,
    result_summary  VARCHAR(1000) NULL,
    elapsed_ms      INT           NOT NULL,
    error_code      VARCHAR(64)   NULL,
    created_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_trace_request (request_id),
    KEY idx_trace_session (session_id, created_at),
    CONSTRAINT fk_trace_user FOREIGN KEY (user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
