package cn.edu.nwpu.labassistant.booking;

import java.time.LocalDateTime;
import java.util.List;

public interface BookingService {

    List<BookingModels.AvailableLab> searchAvailable(LocalDateTime start, int hours, int people);

    List<BookingModels.ReservationView> myReservations(long userId);

    BookingModels.DraftView prepareReservation(long userId, String labCode, LocalDateTime start, int hours, int people);

    BookingModels.DraftView prepareCancellation(long userId, String reservationNo);

    BookingModels.DraftView prepareRepair(long userId, String labCode, String description);

    BookingModels.DraftView prepareExperimentPlan(long userId, String reservationNo, String department,
                                                  String equipment, String principle, String steps);

    BookingModels.DraftView prepareResultShare(long userId, String reservationNo, String title, String summary);

    BookingModels.CollaborationView collaboration(long userId, String reservationNo);

    java.util.List<BookingModels.EngineerPlan> upcomingPlans(long userId);

    BookingModels.SyncView syncRecords(long userId);

    BookingModels.ConfirmView confirm(long userId, String actionId);
}
