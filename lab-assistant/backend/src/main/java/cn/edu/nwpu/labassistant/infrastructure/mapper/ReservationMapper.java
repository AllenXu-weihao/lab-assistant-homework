package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationDetail;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationInsert;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationListRow;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ReservationMapper {

    @Select("""
            SELECT r.reservation_no, l.lab_code, r.start_time, r.end_time, r.participant_count, r.status
            FROM reservation r
            JOIN lab l ON l.id = r.lab_id
            WHERE r.user_id = #{userId}
            ORDER BY r.start_time DESC, r.id DESC
            """)
    List<ReservationListRow> listByUser(@Param("userId") long userId);

    @Select("""
            SELECT COUNT(*)
            FROM reservation
            WHERE user_id = #{userId}
              AND status = 'CONFIRMED'
              AND end_time > #{now}
            """)
    int countActive(@Param("userId") long userId, @Param("now") LocalDateTime now);

    @Select("""
            SELECT COUNT(*)
            FROM reservation_slot
            WHERE lab_id = #{labId}
              AND slot_start >= #{start}
              AND slot_start < #{end}
            """)
    int countSlots(@Param("labId") long labId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
            SELECT DISTINCT lab_id
            FROM reservation_slot
            WHERE slot_start >= #{start}
              AND slot_start < #{end}
            """)
    List<Long> findOccupiedLabIds(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
            SELECT r.id, r.reservation_no, r.user_id, r.lab_id, r.start_time, r.end_time,
                   r.participant_count, r.status, l.lab_code
            FROM reservation r
            JOIN lab l ON l.id = r.lab_id
            WHERE r.reservation_no = #{reservationNo}
            """)
    ReservationDetail findDetail(@Param("reservationNo") String reservationNo);

    @Select("""
            SELECT id, reservation_no, user_id, lab_id, start_time, end_time, participant_count, status
            FROM reservation
            WHERE reservation_no = #{reservationNo}
            FOR UPDATE
            """)
    ReservationRow lockByNo(@Param("reservationNo") String reservationNo);

    @Insert("""
            INSERT INTO reservation (reservation_no, user_id, lab_id, start_time, end_time, participant_count, status)
            VALUES (#{reservationNo}, #{userId}, #{labId}, #{startTime}, #{endTime}, #{participantCount}, 'CONFIRMED')
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(ReservationInsert row);

    @Update("""
            UPDATE reservation
            SET reservation_no = #{reservationNo}
            WHERE id = #{id}
            """)
    int updateNo(@Param("id") long id, @Param("reservationNo") String reservationNo);

    @Insert("""
            INSERT INTO reservation_slot (reservation_id, lab_id, slot_start)
            VALUES (#{reservationId}, #{labId}, #{slotStart})
            """)
    int insertSlot(@Param("reservationId") long reservationId,
                    @Param("labId") long labId,
                    @Param("slotStart") LocalDateTime slotStart);

    @Delete("""
            DELETE FROM reservation_slot
            WHERE reservation_id = #{reservationId}
            """)
    int deleteSlots(@Param("reservationId") long reservationId);

    @Update("""
            UPDATE reservation
            SET status = 'CANCELLED'
            WHERE id = #{id}
              AND status = 'CONFIRMED'
            """)
    int markCancelled(@Param("id") long id);
}
