package cn.edu.nwpu.labassistant.booking;

import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.auth.CurrentUserHolder;
import cn.edu.nwpu.labassistant.booking.BookingModels.AvailableLab;
import cn.edu.nwpu.labassistant.booking.BookingModels.ConfirmView;
import cn.edu.nwpu.labassistant.booking.BookingModels.DraftView;
import cn.edu.nwpu.labassistant.booking.BookingModels.ReservationView;
import cn.edu.nwpu.labassistant.booking.BookingRows.ActionRow;
import cn.edu.nwpu.labassistant.booking.BookingRows.LabRow;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationDetail;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationInsert;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationListRow;
import cn.edu.nwpu.labassistant.booking.BookingRows.ReservationRow;
import cn.edu.nwpu.labassistant.booking.BookingRows.TicketInsert;
import cn.edu.nwpu.labassistant.booking.BookingRows.UserRow;
import cn.edu.nwpu.labassistant.collaboration.ResultStorage;
import cn.edu.nwpu.labassistant.infrastructure.mapper.CollaborationMapper;
import cn.edu.nwpu.labassistant.infrastructure.mapper.CollaborationMapper.PlanInsert;
import cn.edu.nwpu.labassistant.infrastructure.mapper.CollaborationMapper.QueueRow;
import cn.edu.nwpu.labassistant.infrastructure.mapper.CollaborationMapper.ResultInsert;
import cn.edu.nwpu.labassistant.infrastructure.mapper.ActionExecutionMapper;
import cn.edu.nwpu.labassistant.infrastructure.mapper.LabQueryMapper;
import cn.edu.nwpu.labassistant.infrastructure.mapper.RepairMapper;
import cn.edu.nwpu.labassistant.infrastructure.mapper.ReservationMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class BookingServiceImpl implements BookingService {

    static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    static final String CREATE_RESERVATION = "CREATE_RESERVATION";
    static final String CANCEL_RESERVATION = "CANCEL_RESERVATION";
    static final String CREATE_REPAIR = "CREATE_REPAIR";
    static final String SUBMIT_EXPERIMENT_PLAN = "SUBMIT_EXPERIMENT_PLAN";
    static final String REGISTER_RESULT = "REGISTER_RESULT";
    private static final int PLAN_LEAD_HOURS = 48;
    static final String CONFLICT_MESSAGE = "该实验室在指定时段已被占用，请重新选择";

    private static final String KEY_PREFIX = "agent:action:";
    private static final Duration DRAFT_TTL = Duration.ofMinutes(5);
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter OFFSET = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final Pattern ACTION_ID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final LabQueryMapper labQueryMapper;
    private final ReservationMapper reservationMapper;
    private final RepairMapper repairMapper;
    private final ActionExecutionMapper actionExecutionMapper;
    private final CollaborationMapper collaborationMapper;
    private final ResultStorage resultStorage;
    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock = Clock.system(SHANGHAI);

    public BookingServiceImpl(LabQueryMapper labQueryMapper,
                              ReservationMapper reservationMapper,
                              RepairMapper repairMapper,
                              ActionExecutionMapper actionExecutionMapper,
                              CollaborationMapper collaborationMapper,
                              ResultStorage resultStorage,
                              StringRedisTemplate redis,
                              JsonMapper jsonMapper,
                              PlatformTransactionManager transactionManager) {
        this.labQueryMapper = labQueryMapper;
        this.reservationMapper = reservationMapper;
        this.repairMapper = repairMapper;
        this.actionExecutionMapper = actionExecutionMapper;
        this.collaborationMapper = collaborationMapper;
        this.resultStorage = resultStorage;
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public List<AvailableLab> searchAvailable(LocalDateTime start, int hours, int people) {
        long userId = currentUserId();
        UserRow user = requireUser(userId);
        LocalDateTime now = now();
        LocalDateTime end = validatedWindow(start, hours, people, now);
        Set<Long> occupied = new HashSet<>(reservationMapper.findOccupiedLabIds(start, end));
        boolean quotaFull = "STUDENT".equals(user.role()) && reservationMapper.countActive(user.id(), now) >= 2;
        List<AvailableLab> result = new ArrayList<>();
        for (LabRow lab : labQueryMapper.findAll()) {
            String reason = unavailableReason(user, lab, start, end, people, occupied.contains(lab.id()), quotaFull);
            result.add(new AvailableLab(lab.labCode(), lab.name(), lab.capacity(), reason == null, reason));
        }
        return result;
    }

    @Override
    public List<ReservationView> myReservations(long userId) {
        alignActor(userId);
        List<ReservationView> views = new ArrayList<>();
        for (ReservationListRow row : reservationMapper.listByUser(userId)) {
            views.add(new ReservationView(
                    row.reservationNo(),
                    row.labCode(),
                    format(row.startTime()),
                    format(row.endTime()),
                    row.participantCount(),
                    row.status()));
        }
        return views;
    }

    @Override
    public DraftView prepareReservation(long userId, String labCode, LocalDateTime start, int hours, int people) {
        alignActor(userId);
        UserRow user = requireUser(userId);
        LocalDateTime now = now();
        CheckedReservation checked = checkReservation(user, labCode, start, hours, people, now);
        ActionDraft draft = new ActionDraft(
                user.id(),
                CREATE_RESERVATION,
                checked.lab().labCode(),
                format(checked.start()),
                format(checked.end()),
                hours,
                people,
                null,
                null);
        return storeDraft(draft, checked.lab().labCode(), format(checked.start()), format(checked.end()),
                people, null, null, "预约草案已生成，请在 5 分钟内确认");
    }

    @Override
    public DraftView prepareCancellation(long userId, String reservationNo) {
        alignActor(userId);
        UserRow user = requireStudent(userId);
        if (reservationNo == null || reservationNo.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", "预约编号不能为空");
        }
        ReservationDetail reservation = reservationMapper.findDetail(reservationNo.trim());
        assertCancellable(user, reservation, now());
        ActionDraft draft = new ActionDraft(
                user.id(),
                CANCEL_RESERVATION,
                reservation.labCode(),
                format(reservation.startTime()),
                format(reservation.endTime()),
                null,
                reservation.participantCount(),
                reservation.reservationNo(),
                null);
        return storeDraft(draft, reservation.labCode(), format(reservation.startTime()), format(reservation.endTime()),
                reservation.participantCount(), reservation.reservationNo(), null,
                "取消草案已生成，请在 5 分钟内确认");
    }

    @Override
    public DraftView prepareRepair(long userId, String labCode, String description) {
        alignActor(userId);
        UserRow user = requireStudent(userId);
        LabRow lab = requireLab(labCode);
        String text = normalizeDescription(description);
        ActionDraft draft = new ActionDraft(
                user.id(),
                CREATE_REPAIR,
                lab.labCode(),
                null,
                null,
                null,
                null,
                null,
                text);
        return storeDraft(draft, lab.labCode(), null, null, null, null, text,
                "报修草案已生成，请在 5 分钟内确认");
    }

    @Override
    public DraftView prepareExperimentPlan(long userId, String reservationNo, String department,
                                           String equipment, String principle, String steps) {
        alignActor(userId);
        UserRow user = requireStudent(userId);
        ReservationRow reservation = requireOwnConfirmed(user, reservationNo);
        BookingModels.PlanPayload payload = new BookingModels.PlanPayload(
                bound(department, 64, "院系"),
                bound(equipment, 200, "设备"),
                bound(principle, 800, "实验原理"),
                bound(steps, 1500, "实验步骤"));
        ActionDraft draft = new ActionDraft(
                user.id(),
                SUBMIT_EXPERIMENT_PLAN,
                null,
                null,
                null,
                null,
                null,
                reservation.reservationNo(),
                writeJson(payload));
        String lead = leadStatus(reservation.startTime(), now());
        String note = "ON_TIME".equals(lead)
                ? "方案草案已生成。距开始不少于两天，请确认后给组内工程师看。"
                : "方案草案已生成。距开始已不足两天，确认后工程师仍能看到，并会标成提前量不足。";
        return storeDraft(draft, null, null, null, null, reservation.reservationNo(), null, note);
    }

    @Override
    public DraftView prepareResultShare(long userId, String reservationNo, String title, String summary) {
        alignActor(userId);
        UserRow user = requireWriter(userId);
        ReservationRow reservation = requireReadableConfirmed(user, reservationNo);
        BookingModels.ResultPayload payload = new BookingModels.ResultPayload(
                bound(title, 80, "结果标题"),
                bound(summary, 1000, "结果说明"));
        ActionDraft draft = new ActionDraft(
                user.id(),
                REGISTER_RESULT,
                null,
                null,
                null,
                null,
                null,
                reservation.reservationNo(),
                writeJson(payload));
        return storeDraft(draft, null, null, null, null, reservation.reservationNo(), null,
                "结果说明草案已生成。确认后预约人和组内工程师都能看到。文件先放在本机共享目录。");
    }

    @Override
    public BookingModels.CollaborationView collaboration(long userId, String reservationNo) {
        alignActor(userId);
        UserRow user = requireUser(userId);
        ReservationRow reservation = requireReadableConfirmed(user, reservationNo);
        return toView(reservation);
    }

    @Override
    public BookingModels.SyncView syncRecords(long userId) {
        alignActor(userId);
        UserRow user = requireUser(userId);
        if (!"STUDENT".equals(user.role()) && !"ENGINEER".equals(user.role()) && !"ADMIN".equals(user.role())) {
            throw new BookingException("FORBIDDEN", "无权同步实验记录");
        }
        ResultStorage.SyncStatus status = resultStorage.pull();
        return new BookingModels.SyncView(status.storageKind(), status.detail());
    }

    @Override
    public List<BookingModels.EngineerPlan> upcomingPlans(long userId) {
        alignActor(userId);
        UserRow user = requireUser(userId);
        if (!"ENGINEER".equals(user.role()) && !"ADMIN".equals(user.role())) {
            throw new BookingException("FORBIDDEN", "只有组内工程师或管理员可以查看待做实验");
        }
        List<BookingModels.EngineerPlan> rows = new ArrayList<>();
        for (QueueRow row : collaborationMapper.upcomingPlans(now())) {
            rows.add(new BookingModels.EngineerPlan(
                    row.reservationNo(),
                    row.labCode(),
                    format(row.startTime()),
                    row.username(),
                    row.department(),
                    row.equipment(),
                    row.principle(),
                    row.steps(),
                    format(row.dueAt()),
                    row.leadStatus()));
        }
        return rows;
    }

    @Override
    public ConfirmView confirm(long userId, String actionId) {
        alignActor(userId);
        if (actionId == null || !ACTION_ID.matcher(actionId).matches()) {
            throw new BookingException("INVALID_ARGUMENT", "actionId 不合法");
        }
        ActionRow existing = actionExecutionMapper.findByActionId(actionId);
        if (existing != null) {
            return replay(userId, existing);
        }
        ActionDraft draft = readDraft(userId, actionId);
        validateDraft(draft);
        try {
            ConfirmView view = transactionTemplate.execute(status -> confirmInTransaction(userId, actionId, draft));
            deleteDraft(actionId);
            return view;
        } catch (ReplayNow replayNow) {
            deleteDraft(actionId);
            return replay(userId, replayNow.row);
        } catch (ActionAlreadyRecorded ignored) {
            ActionRow winner = actionExecutionMapper.findByActionId(actionId);
            if (winner == null) {
                throw new BookingException("RESERVATION_CONFLICT", CONFLICT_MESSAGE);
            }
            deleteDraft(actionId);
            return replay(userId, winner);
        } catch (BookingException ex) {
            ActionRow winner = recordFailure(userId, actionId, draft.actionType(), ex);
            if (winner != null) {
                return replay(userId, winner);
            }
            deleteDraft(actionId);
            throw ex;
        }
    }

    private ConfirmView confirmInTransaction(long userId, String actionId, ActionDraft draft) {
        UserRow user = REGISTER_RESULT.equals(draft.actionType())
                ? lockWriter(userId, actionId)
                : lockStudent(userId, actionId);
        LocalDateTime now = now();
        return switch (draft.actionType()) {
            case CREATE_RESERVATION -> createReservation(user, actionId, draft, now);
            case CANCEL_RESERVATION -> cancelReservation(user, actionId, draft, now);
            case CREATE_REPAIR -> createRepair(user, actionId, draft, now);
            case SUBMIT_EXPERIMENT_PLAN -> submitPlan(user, actionId, draft, now);
            case REGISTER_RESULT -> registerResult(user, actionId, draft);
            default -> throw new BookingException("DRAFT_MISMATCH", "草案类型与确认请求不一致");
        };
    }

    private ConfirmView createReservation(UserRow user, String actionId, ActionDraft draft, LocalDateTime now) {
        LocalDateTime start = LocalDateTime.parse(draft.start());
        CheckedReservation checked = checkReservation(user, draft.labCode(), start, draft.hours(), draft.people(), now);
        ReservationInsert row = new ReservationInsert();
        row.setReservationNo(temporaryNo());
        row.setUserId(user.id());
        row.setLabId(checked.lab().id());
        row.setStartTime(checked.start());
        row.setEndTime(checked.end());
        row.setParticipantCount(checked.people());
        try {
            reservationMapper.insert(row);
        } catch (DataAccessException ex) {
            translateWrite(ex);
        }
        if (row.getId() == null) {
            throw new IllegalStateException("reservation id was not generated");
        }
        String reservationNo = businessNo("RSV", checked.start().toLocalDate(), row.getId());
        reservationMapper.updateNo(row.getId(), reservationNo);
        for (int hour = 0; hour < checked.hours(); hour++) {
            try {
                reservationMapper.insertSlot(row.getId(), checked.lab().id(), checked.start().plusHours(hour));
            } catch (DataAccessException ex) {
                translateWrite(ex);
            }
        }
        insertSucceeded(actionId, user.id(), CREATE_RESERVATION, reservationNo, "预约已确认");
        return new ConfirmView(false, "OK", "预约已确认", reservationNo, "CONFIRMED");
    }

    private ConfirmView cancelReservation(UserRow user, String actionId, ActionDraft draft, LocalDateTime now) {
        ReservationRow reservation = reservationMapper.lockByNo(draft.reservationNo());
        if (reservation == null) {
            throw new BookingException("RESERVATION_NOT_FOUND", "预约不存在");
        }
        if (reservation.userId() != user.id()) {
            throw new BookingException("FORBIDDEN", "只能取消自己的预约");
        }
        if (!"CONFIRMED".equals(reservation.status())) {
            throw new BookingException("RESERVATION_NOT_CANCELLABLE", "只有已确认的预约可以取消");
        }
        if (reservation.startTime().isBefore(now.plusMinutes(30))) {
            throw new BookingException("CANCEL_TOO_LATE", "距离开始不足 30 分钟，不能取消");
        }
        reservationMapper.deleteSlots(reservation.id());
        if (reservationMapper.markCancelled(reservation.id()) != 1) {
            throw new BookingException("RESERVATION_NOT_CANCELLABLE", "只有已确认的预约可以取消");
        }
        insertSucceeded(actionId, user.id(), CANCEL_RESERVATION, reservation.reservationNo(), "预约已取消");
        return new ConfirmView(false, "OK", "预约已取消", reservation.reservationNo(), "CANCELLED");
    }

    private ConfirmView createRepair(UserRow user, String actionId, ActionDraft draft, LocalDateTime now) {
        LabRow lab = requireLab(draft.labCode());
        String text = normalizeDescription(draft.description());
        TicketInsert row = new TicketInsert();
        row.setTicketNo(temporaryNo());
        row.setUserId(user.id());
        row.setLabId(lab.id());
        row.setDescription(text);
        try {
            repairMapper.insert(row);
        } catch (DataAccessException ex) {
            translateWrite(ex);
        }
        if (row.getId() == null) {
            throw new IllegalStateException("ticket id was not generated");
        }
        String ticketNo = businessNo("TKT", now.toLocalDate(), row.getId());
        repairMapper.updateNo(row.getId(), ticketNo);
        insertSucceeded(actionId, user.id(), CREATE_REPAIR, ticketNo, "报修已提交");
        return new ConfirmView(false, "OK", "报修已提交", ticketNo, "SUBMITTED");
    }

    private ConfirmView submitPlan(UserRow user, String actionId, ActionDraft draft, LocalDateTime now) {
        ReservationRow reservation = requireOwnConfirmed(user, draft.reservationNo());
        BookingModels.PlanPayload payload = readJson(draft.description(), BookingModels.PlanPayload.class);
        PlanInsert row = new PlanInsert();
        row.setReservationId(reservation.id());
        row.setAuthorUserId(user.id());
        row.setDepartment(payload.department());
        row.setEquipment(payload.equipment());
        row.setPrinciple(payload.principle());
        row.setSteps(payload.steps());
        row.setDueAt(reservation.startTime().minusHours(PLAN_LEAD_HOURS));
        row.setLeadStatus(leadStatus(reservation.startTime(), now));
        String planNo = collaborationMapper.findPlanNo(reservation.id());
        if (planNo == null) {
            row.setPlanNo(temporaryNo());
            collaborationMapper.insertPlan(row);
            if (row.getId() == null) {
                throw new IllegalStateException("plan id was not generated");
            }
            planNo = businessNo("PLN", reservation.startTime().toLocalDate(), row.getId());
            collaborationMapper.updatePlanNo(row.getId(), planNo);
        } else {
            collaborationMapper.updatePlan(row);
        }
        ResultStorage.Stored stored = resultStorage.write(
                reservation.reservationNo(),
                planNo,
                note(planNo, reservation.reservationNo(), payload.equipment(), planBody(payload)));
        String summary = "ON_TIME".equals(row.getLeadStatus()) ? "实验方案已提交" : "实验方案已提交，提前量不足两天";
        if (stored.detail() != null && !stored.detail().isBlank()) {
            summary = summary + "。" + stored.detail();
        }
        insertSucceeded(actionId, user.id(), SUBMIT_EXPERIMENT_PLAN, planNo, summary);
        return new ConfirmView(false, "OK", summary, planNo, "PLAN_SUBMITTED");
    }

    private ConfirmView registerResult(UserRow user, String actionId, ActionDraft draft) {
        ReservationRow reservation = requireReadableConfirmed(user, draft.reservationNo());
        BookingModels.ResultPayload payload = readJson(draft.description(), BookingModels.ResultPayload.class);
        ResultInsert row = new ResultInsert();
        row.setResultNo(temporaryNo());
        row.setReservationId(reservation.id());
        row.setAuthorUserId(user.id());
        row.setTitle(payload.title());
        row.setSummary(payload.summary());
        row.setStorageKind("LOCAL");
        row.setObjectKey("pending");
        collaborationMapper.insertResult(row);
        if (row.getId() == null) {
            throw new IllegalStateException("result id was not generated");
        }
        String resultNo = businessNo("RST", reservation.startTime().toLocalDate(), row.getId());
        ResultStorage.Stored stored = resultStorage.write(
                reservation.reservationNo(),
                resultNo,
                note(resultNo, reservation.reservationNo(), payload.title(), payload.summary().trim() + "\n"));
        collaborationMapper.updateResultStore(row.getId(), resultNo, stored.storageKind(), stored.objectKey());
        String message = resultMessage(stored);
        insertSucceeded(actionId, user.id(), REGISTER_RESULT, resultNo, message);
        return new ConfirmView(false, "OK", message, resultNo, "RESULT_SHARED");
    }

    private UserRow lockWriter(long userId, String actionId) {
        UserRow user = labQueryMapper.lockUser(userId);
        if (user == null || (!"STUDENT".equals(user.role()) && !"ENGINEER".equals(user.role()) && !"ADMIN".equals(user.role()))) {
            throw new BookingException("FORBIDDEN", "无权确认该操作");
        }
        ActionRow again = actionExecutionMapper.findByActionId(actionId);
        if (again != null) {
            if (again.userId() != userId) {
                throw new BookingException("FORBIDDEN", "无权确认该操作");
            }
            throw new ReplayNow(again);
        }
        return user;
    }

    private UserRow requireWriter(long userId) {
        UserRow user = requireUser(userId);
        if (!"STUDENT".equals(user.role()) && !"ENGINEER".equals(user.role()) && !"ADMIN".equals(user.role())) {
            throw new BookingException("FORBIDDEN", "无权登记实验结果");
        }
        return user;
    }

    private ReservationRow requireOwnConfirmed(UserRow user, String reservationNo) {
        ReservationRow reservation = requireReservation(reservationNo);
        if (reservation.userId() != user.id()) {
            throw new BookingException("FORBIDDEN", "只能为自己的预约准备实验方案");
        }
        return reservation;
    }

    private ReservationRow requireReadableConfirmed(UserRow user, String reservationNo) {
        ReservationRow reservation = requireReservation(reservationNo);
        boolean staff = "ENGINEER".equals(user.role()) || "ADMIN".equals(user.role());
        if (!staff && reservation.userId() != user.id()) {
            throw new BookingException("FORBIDDEN", "不能查看别人的实验安排");
        }
        return reservation;
    }

    private ReservationRow requireReservation(String reservationNo) {
        if (reservationNo == null || reservationNo.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", "预约编号不能为空");
        }
        ReservationRow reservation = reservationMapper.lockByNo(reservationNo.trim());
        if (reservation == null) {
            throw new BookingException("RESERVATION_NOT_FOUND", "预约不存在");
        }
        if (!"CONFIRMED".equals(reservation.status())) {
            throw new BookingException("RESERVATION_NOT_CANCELLABLE", "只有已确认的预约可以挂实验方案或结果");
        }
        return reservation;
    }

    private BookingModels.CollaborationView toView(ReservationRow reservation) {
        var plan = collaborationMapper.findPlan(reservation.id());
        List<BookingModels.ResultItem> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (var row : collaborationMapper.listResults(reservation.id())) {
            results.add(new BookingModels.ResultItem(row.resultNo(), row.title(), row.summary(), row.storageKind(), row.objectKey()));
            if (row.objectKey() != null) {
                seen.add(row.objectKey());
            }
        }
        for (ResultStorage.StoredFile file : resultStorage.list(reservation.reservationNo())) {
            if (seen.contains(file.objectKey())) {
                continue;
            }
            results.add(new BookingModels.ResultItem(file.stem(), file.title(), file.text(), file.storageKind(), file.objectKey()));
        }
        if (plan == null) {
            return new BookingModels.CollaborationView(reservation.reservationNo(), null, null, null, null, null, null, null, results);
        }
        return new BookingModels.CollaborationView(
                reservation.reservationNo(),
                plan.planNo(),
                plan.department(),
                plan.equipment(),
                plan.principle(),
                plan.steps(),
                format(plan.dueAt()),
                plan.leadStatus(),
                results);
    }

    private String planBody(BookingModels.PlanPayload payload) {
        return "院系: " + oneLine(payload.department()) + "\n\n"
                + "## 原理\n\n" + payload.principle().trim() + "\n\n"
                + "## 步骤\n\n" + payload.steps().trim() + "\n";
    }

    private String note(String heading, String reservationNo, String title, String body) {
        String when = OffsetDateTime.now(clock).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        return "# " + oneLine(heading) + "\n"
                + "- 预约: " + oneLine(reservationNo) + "\n"
                + "- 标题: " + oneLine(title) + "\n"
                + "- 记录人: " + actorName() + "\n"
                + "- 时间: " + when + "\n\n"
                + body;
    }

    private static String resultMessage(ResultStorage.Stored stored) {
        if ("GIT".equals(stored.storageKind())) {
            return "实验结果已写入本机并推送到私有仓库";
        }
        if (stored.detail() != null && !stored.detail().isBlank()) {
            return "实验结果已写入本机。" + stored.detail();
        }
        return "实验结果已写入本机";
    }

    private static String actorName() {
        CurrentUser current = CurrentUserHolder.get();
        if (current == null || current.username() == null || !current.username().matches("[A-Za-z0-9._-]{1,40}")) {
            return "未知";
        }
        return current.username();
    }

    private static String oneLine(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private String leadStatus(LocalDateTime start, LocalDateTime now) {
        return now.isAfter(start.minusHours(PLAN_LEAD_HOURS)) ? "SHORT" : "ON_TIME";
    }

    private String bound(String value, int max, String label) {
        if (value == null || value.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", label + "不能为空");
        }
        String text = value.trim();
        if (text.length() > max) {
            throw new BookingException("INVALID_ARGUMENT", label + "过长");
        }
        return text;
    }

    private String writeJson(Object value) {
        try {
            return jsonMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new BookingException("INVALID_ARGUMENT", "草案内容无法保存");
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        try {
            T value = jsonMapper.readValue(json, type);
            if (value == null) {
                throw new BookingException("DRAFT_MISMATCH", "协作草案内容无法识别");
            }
            return value;
        } catch (JacksonException ex) {
            throw new BookingException("DRAFT_MISMATCH", "协作草案内容无法识别");
        }
    }

    private UserRow lockStudent(long userId, String actionId) {
        UserRow user = labQueryMapper.lockUser(userId);
        if (user == null || !"STUDENT".equals(user.role())) {
            throw new BookingException("FORBIDDEN", "只有学生可以确认该操作");
        }
        ActionRow again = actionExecutionMapper.findByActionId(actionId);
        if (again != null) {
            if (again.userId() != userId) {
                throw new BookingException("FORBIDDEN", "无权确认该操作");
            }
            throw new ReplayNow(again);
        }
        return user;
    }

    private void insertSucceeded(String actionId, long userId, String actionType, String businessNo, String summary) {
        try {
            actionExecutionMapper.insert(actionId, userId, actionType, "SUCCEEDED", businessNo, summary);
        } catch (DataAccessException ex) {
            translateWrite(ex);
        }
    }

    /**
     * 业务事务已经回滚。这里单独提交失败幂等行，避免失败记录和预约一起被撤销。
     * 返回已存在的胜出行；新插入成功时返回 null。
     */
    private ActionRow recordFailure(long userId, String actionId, String actionType, BookingException ex) {
        try {
            transactionTemplate.executeWithoutResult(status ->
                    actionExecutionMapper.insert(actionId, userId, actionType, "FAILED", null, pack(ex)));
            return null;
        } catch (DataAccessException dup) {
            if (!isDuplicate(dup)) {
                throw dup;
            }
            return actionExecutionMapper.findByActionId(actionId);
        }
    }

    private ConfirmView replay(long userId, ActionRow row) {
        if (row.userId() != userId) {
            throw new BookingException("FORBIDDEN", "无权确认该操作");
        }
        if ("FAILED".equals(row.status())) {
            ParsedError error = parseError(row.resultSummary());
            return new ConfirmView(true, error.code(), error.message(), row.businessNo(), "FAILED");
        }
        String businessStatus = switch (row.actionType() == null ? "" : row.actionType()) {
            case CREATE_RESERVATION -> "CONFIRMED";
            case CANCEL_RESERVATION -> "CANCELLED";
            case CREATE_REPAIR -> "SUBMITTED";
            case SUBMIT_EXPERIMENT_PLAN -> "PLAN_SUBMITTED";
            case REGISTER_RESULT -> "RESULT_SHARED";
            default -> "SUCCEEDED";
        };
        String message = row.resultSummary() == null ? "操作已完成" : row.resultSummary();
        return new ConfirmView(true, "OK", message, row.businessNo(), businessStatus);
    }

    private CheckedReservation checkReservation(UserRow user,
                                                String labCode,
                                                LocalDateTime start,
                                                int hours,
                                                int people,
                                                LocalDateTime now) {
        if (user == null || !"STUDENT".equals(user.role())) {
            throw new BookingException("FORBIDDEN", "只有学生可以预约实验室");
        }
        LocalDateTime end = validatedWindow(start, hours, people, now);
        LabRow lab = requireLab(labCode);
        if (!"OPEN".equals(lab.status())) {
            throw new BookingException("LAB_MAINTENANCE", "实验室维护中，暂不能预约");
        }
        if (lab.requireTraining() && !"PASSED".equals(user.trainingStatus())) {
            throw new BookingException("TRAINING_REQUIRED", "预约该实验室需要已通过安全培训");
        }
        if (start.toLocalTime().isBefore(lab.openStart()) || end.toLocalTime().isAfter(lab.openEnd())) {
            throw new BookingException("OUTSIDE_OPEN_HOURS", "预约时段超出实验室开放时间");
        }
        if (people > lab.capacity()) {
            throw new BookingException("CAPACITY_EXCEEDED", "人数超过实验室容量");
        }
        if (reservationMapper.countActive(user.id(), now) >= 2) {
            throw new BookingException("RESERVATION_QUOTA_EXCEEDED", "未结束的已确认预约已有 2 条");
        }
        if (reservationMapper.countSlots(lab.id(), start, end) > 0) {
            throw new BookingException("RESERVATION_CONFLICT", CONFLICT_MESSAGE);
        }
        return new CheckedReservation(lab, start, end, hours, people);
    }

    private LocalDateTime validatedWindow(LocalDateTime start, int hours, int people, LocalDateTime now) {
        if (people < 1) {
            throw new BookingException("INVALID_ARGUMENT", "人数必须大于 0");
        }
        if (hours != 1 && hours != 2 && hours != 3) {
            throw new BookingException("INVALID_DURATION", "时长只能是 1、2 或 3 小时");
        }
        if (start == null) {
            throw new BookingException("INVALID_ARGUMENT", "开始时间不能为空");
        }
        if (start.getMinute() != 0 || start.getSecond() != 0 || start.getNano() != 0) {
            throw new BookingException("NOT_ON_THE_HOUR", "开始时间必须是整点");
        }
        LocalDateTime end = start.plusHours(hours);
        if (!end.toLocalDate().equals(start.toLocalDate())) {
            throw new BookingException("CROSSES_MIDNIGHT", "预约不能跨天");
        }
        DayOfWeek day = start.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            throw new BookingException("NOT_WEEKDAY", "周六和周日不开放预约");
        }
        if (!start.isAfter(now) || start.isAfter(now.plusHours(168))) {
            throw new BookingException("OUTSIDE_BOOKING_WINDOW", "开始时间必须晚于现在，并且在未来 7 天内");
        }
        return end;
    }

    private String unavailableReason(UserRow user,
                                     LabRow lab,
                                     LocalDateTime start,
                                     LocalDateTime end,
                                     int people,
                                     boolean occupied,
                                     boolean quotaFull) {
        if (!"OPEN".equals(lab.status())) {
            return "实验室维护中，暂不能预约";
        }
        if ("STUDENT".equals(user.role()) && lab.requireTraining() && !"PASSED".equals(user.trainingStatus())) {
            return "需要通过安全培训后才能预约";
        }
        if (start.toLocalTime().isBefore(lab.openStart()) || end.toLocalTime().isAfter(lab.openEnd())) {
            return "超出该实验室开放时间";
        }
        if (people > lab.capacity()) {
            return "人数超过实验室容量";
        }
        if (occupied) {
            return "该时段已被占用";
        }
        if ("STUDENT".equals(user.role()) && quotaFull) {
            return "未结束的已确认预约已有 2 条";
        }
        if (!"STUDENT".equals(user.role())) {
            return "管理员不能创建预约";
        }
        return null;
    }

    private void assertCancellable(UserRow user, ReservationDetail reservation, LocalDateTime now) {
        if (reservation == null) {
            throw new BookingException("RESERVATION_NOT_FOUND", "预约不存在");
        }
        if (reservation.userId() != user.id()) {
            throw new BookingException("FORBIDDEN", "只能取消自己的预约");
        }
        if (!"CONFIRMED".equals(reservation.status())) {
            throw new BookingException("RESERVATION_NOT_CANCELLABLE", "只有已确认的预约可以取消");
        }
        if (reservation.startTime().isBefore(now.plusMinutes(30))) {
            throw new BookingException("CANCEL_TOO_LATE", "距离开始不足 30 分钟，不能取消");
        }
    }

    private LabRow requireLab(String labCode) {
        if (labCode == null || labCode.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", "实验室编号不能为空");
        }
        LabRow lab = labQueryMapper.findByCode(labCode.trim());
        if (lab == null) {
            throw new BookingException("LAB_NOT_FOUND", "实验室不存在");
        }
        return lab;
    }

    private String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", "故障描述不能为空");
        }
        String text = description.trim();
        if (text.isEmpty() || text.length() > 1000) {
            throw new BookingException("INVALID_ARGUMENT", "故障描述长度必须在 1 到 1000 之间");
        }
        return text;
    }

    private DraftView storeDraft(ActionDraft draft,
                                 String labCode,
                                 String start,
                                 String end,
                                 Integer people,
                                 String reservationNo,
                                 String description,
                                 String message) {
        String actionId = UUID.randomUUID().toString();
        OffsetDateTime expiresAt = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS).plusMinutes(5);
        String pointer = "agent:latest:" + draft.userId() + ":" + draft.actionType();
        try {
            String previous = redis.opsForValue().get(pointer);
            if (previous != null && !previous.isBlank() && !previous.equals(actionId)) {
                redis.delete(KEY_PREFIX + previous);
            }
            redis.opsForValue().set(KEY_PREFIX + actionId, jsonMapper.writeValueAsString(draft), DRAFT_TTL);
            redis.opsForValue().set(pointer, actionId, DRAFT_TTL);
        } catch (DataAccessException ex) {
            throw new BookingException("REDIS_UNAVAILABLE", "草案暂时无法保存");
        }
        return new DraftView(actionId, draft.actionType(), expiresAt.format(OFFSET),
                labCode, start, end, people, reservationNo, description, "OK", message);
    }

    private ActionDraft readDraft(long userId, String actionId) {
        String json;
        try {
            json = redis.opsForValue().get(KEY_PREFIX + actionId);
        } catch (DataAccessException ex) {
            throw new BookingException("REDIS_UNAVAILABLE", "草案服务暂不可用，且该操作尚未提交");
        }
        if (json == null || json.isBlank()) {
            throw new BookingException("DRAFT_EXPIRED", "草案不存在或已超过 5 分钟，请重新准备");
        }
        ActionDraft draft;
        try {
            draft = jsonMapper.readValue(json, ActionDraft.class);
        } catch (JacksonException ex) {
            throw new BookingException("DRAFT_MISMATCH", "草案内容无法识别");
        }
        if (draft == null || draft.userId() != userId) {
            throw new BookingException("FORBIDDEN", "无权确认该草案");
        }
        return draft;
    }

    private void validateDraft(ActionDraft draft) {
        switch (draft.actionType() == null ? "" : draft.actionType()) {
            case CREATE_RESERVATION -> {
                if (isBlank(draft.labCode()) || isBlank(draft.start()) || isBlank(draft.end())
                        || draft.hours() == null || draft.people() == null) {
                    throw new BookingException("DRAFT_MISMATCH", "预约草案参数不完整");
                }
                try {
                    LocalDateTime start = LocalDateTime.parse(draft.start());
                    LocalDateTime end = LocalDateTime.parse(draft.end());
                    if (!end.equals(start.plusHours(draft.hours()))) {
                        throw new BookingException("DRAFT_MISMATCH", "预约草案的时间与时长不一致");
                    }
                } catch (BookingException ex) {
                    throw ex;
                } catch (RuntimeException ex) {
                    throw new BookingException("DRAFT_MISMATCH", "预约草案的时间无法识别");
                }
            }
            case CANCEL_RESERVATION -> {
                if (isBlank(draft.reservationNo())) {
                    throw new BookingException("DRAFT_MISMATCH", "取消草案缺少预约编号");
                }
            }
            case CREATE_REPAIR -> {
                if (isBlank(draft.labCode()) || isBlank(draft.description())) {
                    throw new BookingException("DRAFT_MISMATCH", "报修草案参数不完整");
                }
            }
            case SUBMIT_EXPERIMENT_PLAN, REGISTER_RESULT -> {
                if (isBlank(draft.reservationNo()) || isBlank(draft.description())) {
                    throw new BookingException("DRAFT_MISMATCH", "协作草案参数不完整");
                }
            }
            default -> throw new BookingException("DRAFT_MISMATCH", "草案类型与确认请求不一致");
        }
    }

    private void deleteDraft(String actionId) {
        try {
            redis.delete(KEY_PREFIX + actionId);
        } catch (DataAccessException ignored) {
            // 已提交的预约、取消或报修以 MySQL 为准。
        }
    }

    private UserRow requireUser(long userId) {
        UserRow user = labQueryMapper.findUser(userId);
        if (user == null) {
            throw new BookingException("FORBIDDEN", "用户不存在");
        }
        return user;
    }

    private UserRow requireStudent(long userId) {
        UserRow user = requireUser(userId);
        if (!"STUDENT".equals(user.role())) {
            throw new BookingException("FORBIDDEN", "只有学生可以办理取消和报修");
        }
        return user;
    }

    private long currentUserId() {
        CurrentUser current = CurrentUserHolder.get();
        if (current == null) {
            throw new BookingException("UNAUTHENTICATED", "未登录");
        }
        return current.id();
    }

    private void alignActor(long userId) {
        CurrentUser current = CurrentUserHolder.get();
        if (current == null) {
            throw new BookingException("UNAUTHENTICATED", "未登录");
        }
        if (current.id() != userId) {
            throw new BookingException("FORBIDDEN", "无权以他人身份操作");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    private static String format(LocalDateTime time) {
        return time == null ? null : time.format(LOCAL);
    }

    private static String businessNo(String prefix, LocalDate day, long id) {
        String seq = Long.toString(id);
        if (seq.length() < 6) {
            seq = "000000".substring(seq.length()) + seq;
        }
        return prefix + day.format(DateTimeFormatter.BASIC_ISO_DATE) + seq;
    }

    private static String temporaryNo() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String pack(BookingException ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        String packed = "ERR:" + ex.code() + "\n" + message;
        return packed.length() <= 500 ? packed : packed.substring(0, 500);
    }

    private static ParsedError parseError(String summary) {
        if (summary != null && summary.startsWith("ERR:")) {
            int newline = summary.indexOf('\n');
            if (newline > 4) {
                return new ParsedError(summary.substring(4, newline), summary.substring(newline + 1));
            }
        }
        return new ParsedError("INVALID_ARGUMENT", summary == null ? "操作失败" : summary);
    }

    private static void translateWrite(DataAccessException ex) {
        if (constraint(ex, "uk_lab_slot")) {
            throw new BookingException("RESERVATION_CONFLICT", CONFLICT_MESSAGE);
        }
        if (constraint(ex, "uk_action_id")) {
            throw new ActionAlreadyRecorded();
        }
        throw ex;
    }

    private static boolean constraint(Throwable ex, String key) {
        String needle = key.toLowerCase(Locale.ROOT);
        for (Throwable current = ex; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDuplicate(Throwable ex) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (current instanceof DuplicateKeyException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("duplicate")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record CheckedReservation(LabRow lab, LocalDateTime start, LocalDateTime end, int hours, int people) {
    }

    private record ParsedError(String code, String message) {
    }

    public record ActionDraft(
            long userId,
            String actionType,
            String labCode,
            String start,
            String end,
            Integer hours,
            Integer people,
            String reservationNo,
            String description) {
    }

    private static final class ReplayNow extends RuntimeException {
        private final ActionRow row;

        private ReplayNow(ActionRow row) {
            this.row = row;
        }
    }

    private static final class ActionAlreadyRecorded extends RuntimeException {
    }
}
