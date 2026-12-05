-- 预置账号密码均为 Lab@123456，库存的是 BCrypt 摘要。
-- student01 已通过安全培训，student02 未通过，admin01 不适用。

SET NAMES utf8mb4;

INSERT INTO `user` (user_no, username, password_hash, role, training_status) VALUES
    ('U-STUDENT01', 'student01', '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO', 'STUDENT', 'PASSED'),
    ('U-STUDENT02', 'student02', '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO', 'STUDENT', 'NOT_PASSED'),
    ('U-ADMIN01', 'admin01', '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO', 'ADMIN', 'NOT_APPLICABLE'),
    ('U-ENGINEER01', 'engineer01', '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO', 'ENGINEER', 'NOT_APPLICABLE');

INSERT INTO lab (lab_code, name, capacity, equipment_desc, open_start, open_end, require_training, status) VALUES
    ('LAB-A301', '软件工程实验室', 30, '普通开发工作站', '08:00:00', '22:00:00', 0, 'OPEN'),
    ('LAB-B402', '人工智能实验室', 12, 'GPU 工作站', '09:00:00', '21:00:00', 1, 'OPEN'),
    ('LAB-C205', '嵌入式实验室', 20, '开发板、示波器', '09:00:00', '18:00:00', 1, 'OPEN');
