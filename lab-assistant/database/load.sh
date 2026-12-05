#!/bin/bash
set -euo pipefail
SRC="/mnt/c/Users/Xander/Desktop/软件大作业/lab-assistant/database"
docker cp "$SRC/schema.sql" lab-mysql:/tmp/schema.sql
docker cp "$SRC/seed.sql" lab-mysql:/tmp/seed.sql
docker exec lab-mysql mysql --default-character-set=utf8mb4 -ulab -plabpass lab_assistant -e "source /tmp/schema.sql"
docker exec lab-mysql mysql --default-character-set=utf8mb4 -ulab -plabpass lab_assistant -e "source /tmp/seed.sql"
docker exec lab-mysql mysql --default-character-set=utf8mb4 -N -ulab -plabpass lab_assistant -e "SELECT username, role, training_status FROM user"
docker exec lab-mysql mysql --default-character-set=utf8mb4 -N -ulab -plabpass lab_assistant -e "SELECT lab_code, name, capacity, require_training, status FROM lab"
