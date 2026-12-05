package cn.edu.nwpu.labassistant.web;

import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.auth.CurrentUserHolder;
import cn.edu.nwpu.labassistant.booking.BookingException;
import cn.edu.nwpu.labassistant.booking.BookingModels;
import cn.edu.nwpu.labassistant.booking.BookingService;
import cn.edu.nwpu.labassistant.booking.SlotRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class BookingController {

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @GetMapping("/labs/available")
    public List<BookingModels.AvailableLab> available(
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            @RequestParam(value = "hours", required = false) Integer hours,
            @RequestParam(value = "people", required = false) Integer people,
            @RequestParam(value = "participantCount", required = false) Integer participantCount) {
        SlotRequest slot = SlotRequest.from(start, end, hours, people, participantCount);
        return bookingService.searchAvailable(slot.start(), slot.hours(), slot.people());
    }

    @GetMapping("/reservations/mine")
    public List<BookingModels.ReservationView> mine() {
        return bookingService.myReservations(currentUserId());
    }

    @PostMapping("/actions/reservations")
    public BookingModels.DraftView prepareReservation(@RequestBody(required = false) ReservationRequest body) {
        if (body == null || body.labCode() == null || body.labCode().isBlank() || body.start() == null) {
            throw new BookingException("INVALID_ARGUMENT", "实验室、开始时间、时长和人数都不能为空");
        }
        SlotRequest slot = SlotRequest.from(body.start(), body.end(), body.hours(), body.people(), body.participantCount());
        return bookingService.prepareReservation(
                currentUserId(),
                body.labCode(),
                slot.start(),
                slot.hours(),
                slot.people());
    }

    @PostMapping("/actions/cancellations")
    public BookingModels.DraftView prepareCancellation(@RequestBody(required = false) CancellationRequest body) {
        if (body == null) {
            throw new BookingException("INVALID_ARGUMENT", "预约编号不能为空");
        }
        return bookingService.prepareCancellation(currentUserId(), body.reservationNo());
    }

    @PostMapping("/actions/experiment-plans")
    public BookingModels.DraftView prepareExperimentPlan(@RequestBody(required = false) PlanRequest body) {
        if (body == null) {
            throw new BookingException("INVALID_ARGUMENT", "预约编号、院系、设备、原理和步骤都不能为空");
        }
        return bookingService.prepareExperimentPlan(
                currentUserId(), body.reservationNo(), body.department(), body.equipment(), body.principle(), body.steps());
    }

    @PostMapping("/actions/results")
    public BookingModels.DraftView prepareResult(@RequestBody(required = false) ResultRequest body) {
        if (body == null) {
            throw new BookingException("INVALID_ARGUMENT", "预约编号、标题和说明都不能为空");
        }
        return bookingService.prepareResultShare(currentUserId(), body.reservationNo(), body.title(), body.summary());
    }

    @GetMapping("/collaborations")
    public BookingModels.CollaborationView collaboration(@RequestParam("reservationNo") String reservationNo) {
        return bookingService.collaboration(currentUserId(), reservationNo);
    }

    @GetMapping("/engineer/plans")
    public List<BookingModels.EngineerPlan> engineerPlans() {
        return bookingService.upcomingPlans(currentUserId());
    }

    @PostMapping("/records/sync")
    public BookingModels.SyncView syncRecords() {
        return bookingService.syncRecords(currentUserId());
    }

    @PostMapping("/actions/repairs")
    public BookingModels.DraftView prepareRepair(@RequestBody(required = false) RepairRequest body) {
        if (body == null) {
            throw new BookingException("INVALID_ARGUMENT", "实验室和故障描述都不能为空");
        }
        return bookingService.prepareRepair(currentUserId(), body.labCode(), body.description());
    }

    @PostMapping("/actions/{actionId}/confirm")
    public ResponseEntity<BookingModels.ConfirmView> confirm(@PathVariable("actionId") String actionId) {
        BookingModels.ConfirmView view = bookingService.confirm(currentUserId(), actionId);
        return ResponseEntity.status(BookingException.statusOf(view.code())).body(view);
    }

    @ExceptionHandler(BookingException.class)
    public ResponseEntity<Map<String, String>> handleBooking(BookingException ex) {
        return ResponseEntity.status(ex.httpStatus()).body(Map.of(
                "code", ex.code(),
                "message", ex.getMessage()
        ));
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<Map<String, String>> handleBadRequest(Exception ex) {
        return ResponseEntity.badRequest().body(Map.of(
                "code", "INVALID_ARGUMENT",
                "message", "请求参数不合法"
        ));
    }

    private long currentUserId() {
        CurrentUser user = CurrentUserHolder.get();
        if (user == null) {
            throw new BookingException("UNAUTHENTICATED", "未登录");
        }
        return user.id();
    }

    public record ReservationRequest(
            String labCode,
            String date,
            String start,
            String end,
            Integer hours,
            Integer people,
            Integer participantCount) {
    }

    public record CancellationRequest(String reservationNo) {
    }

    public record RepairRequest(String labCode, String description) {
    }

    public record PlanRequest(String reservationNo, String department, String equipment, String principle, String steps) {
    }

    public record ResultRequest(String reservationNo, String title, String summary) {
    }
}
