package cn.edu.nwpu.labassistant.infrastructure.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface CollaborationMapper {

    @Select("""
            SELECT plan_no FROM experiment_plan WHERE reservation_id = #{reservationId}
            """)
    String findPlanNo(@Param("reservationId") long reservationId);

    @Insert("""
            INSERT INTO experiment_plan
                (plan_no, reservation_id, author_user_id, department, equipment, principle, steps, due_at, lead_status)
            VALUES
                (#{planNo}, #{reservationId}, #{authorUserId}, #{department}, #{equipment}, #{principle}, #{steps}, #{dueAt}, #{leadStatus})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insertPlan(PlanInsert row);

    @Update("""
            UPDATE experiment_plan
            SET plan_no = #{planNo}
            WHERE id = #{id}
            """)
    int updatePlanNo(@Param("id") long id, @Param("planNo") String planNo);

    @Update("""
            UPDATE experiment_plan
            SET author_user_id = #{authorUserId},
                department = #{department},
                equipment = #{equipment},
                principle = #{principle},
                steps = #{steps},
                due_at = #{dueAt},
                lead_status = #{leadStatus}
            WHERE reservation_id = #{reservationId}
            """)
    int updatePlan(PlanInsert row);

    @Insert("""
            INSERT INTO experiment_result
                (result_no, reservation_id, author_user_id, title, summary, storage_kind, object_key)
            VALUES
                (#{resultNo}, #{reservationId}, #{authorUserId}, #{title}, #{summary}, #{storageKind}, #{objectKey})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insertResult(ResultInsert row);

    @Update("""
            UPDATE experiment_result
            SET result_no = #{resultNo}, storage_kind = #{storageKind}, object_key = #{objectKey}
            WHERE id = #{id}
            """)
    int updateResultStore(@Param("id") long id,
                          @Param("resultNo") String resultNo,
                          @Param("storageKind") String storageKind,
                          @Param("objectKey") String objectKey);

    @Select("""
            SELECT p.plan_no, p.department, p.equipment, p.principle, p.steps, p.due_at, p.lead_status
            FROM experiment_plan p
            WHERE p.reservation_id = #{reservationId}
            """)
    PlanRow findPlan(@Param("reservationId") long reservationId);

    @Select("""
            SELECT result_no, title, summary, storage_kind, object_key
            FROM experiment_result
            WHERE reservation_id = #{reservationId}
            ORDER BY id
            """)
    List<ResultRow> listResults(@Param("reservationId") long reservationId);

    @Select("""
            SELECT r.reservation_no, l.lab_code, r.start_time, u.username,
                   p.department, p.equipment, p.principle, p.steps, p.due_at, p.lead_status
            FROM experiment_plan p
            JOIN reservation r ON r.id = p.reservation_id
            JOIN lab l ON l.id = r.lab_id
            JOIN `user` u ON u.id = r.user_id
            WHERE r.status = 'CONFIRMED' AND r.start_time >= #{from}
            ORDER BY r.start_time
            LIMIT 50
            """)
    List<QueueRow> upcomingPlans(@Param("from") LocalDateTime from);

    class PlanInsert {
        private Long id;
        private String planNo;
        private long reservationId;
        private long authorUserId;
        private String department;
        private String equipment;
        private String principle;
        private String steps;
        private LocalDateTime dueAt;
        private String leadStatus;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getPlanNo() { return planNo; }
        public void setPlanNo(String planNo) { this.planNo = planNo; }
        public long getReservationId() { return reservationId; }
        public void setReservationId(long reservationId) { this.reservationId = reservationId; }
        public long getAuthorUserId() { return authorUserId; }
        public void setAuthorUserId(long authorUserId) { this.authorUserId = authorUserId; }
        public String getDepartment() { return department; }
        public void setDepartment(String department) { this.department = department; }
        public String getEquipment() { return equipment; }
        public void setEquipment(String equipment) { this.equipment = equipment; }
        public String getPrinciple() { return principle; }
        public void setPrinciple(String principle) { this.principle = principle; }
        public String getSteps() { return steps; }
        public void setSteps(String steps) { this.steps = steps; }
        public LocalDateTime getDueAt() { return dueAt; }
        public void setDueAt(LocalDateTime dueAt) { this.dueAt = dueAt; }
        public String getLeadStatus() { return leadStatus; }
        public void setLeadStatus(String leadStatus) { this.leadStatus = leadStatus; }
    }

    class ResultInsert {
        private Long id;
        private String resultNo;
        private long reservationId;
        private long authorUserId;
        private String title;
        private String summary;
        private String storageKind;
        private String objectKey;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getResultNo() { return resultNo; }
        public void setResultNo(String resultNo) { this.resultNo = resultNo; }
        public long getReservationId() { return reservationId; }
        public void setReservationId(long reservationId) { this.reservationId = reservationId; }
        public long getAuthorUserId() { return authorUserId; }
        public void setAuthorUserId(long authorUserId) { this.authorUserId = authorUserId; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getSummary() { return summary; }
        public void setSummary(String summary) { this.summary = summary; }
        public String getStorageKind() { return storageKind; }
        public void setStorageKind(String storageKind) { this.storageKind = storageKind; }
        public String getObjectKey() { return objectKey; }
        public void setObjectKey(String objectKey) { this.objectKey = objectKey; }
    }

    record PlanRow(String planNo, String department, String equipment, String principle, String steps,
                   LocalDateTime dueAt, String leadStatus) {
    }

    record ResultRow(String resultNo, String title, String summary, String storageKind, String objectKey) {
    }

    record QueueRow(String reservationNo, String labCode, LocalDateTime startTime, String username,
                    String department, String equipment, String principle, String steps,
                    LocalDateTime dueAt, String leadStatus) {
    }
}
