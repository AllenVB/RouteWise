package com.routewise.shipment;

import java.time.Duration;
import java.time.LocalTime;

import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;

import org.springframework.stereotype.Service;

/**
 * The one rule for a shipment's soft delivery window, whoever sets it: the company
 * at order entry or later, the recipient from their own screen.
 *
 * <p>The window must lie within the depot's delivery hours — outside them no route
 * can reach it — and be at least {@value #MIN_MINUTES} minutes long: a soft window
 * the optimizer can rarely hit only adds penalty. Once the shipment is handed to a
 * courier the route is fixed and the window can no longer change.
 */
@Service
public class TimeWindowService {

    static final int MIN_MINUTES = 60;

    private final DepotService depots;

    public TimeWindowService(DepotService depots) {
        this.depots = depots;
    }

    /** Sets the window, or clears it when both ends are null. */
    public void apply(Shipment shipment, LocalTime start, LocalTime end) {
        if (!shipment.isTimeWindowEditable()) {
            throw new ApiException(ErrorCode.ADDRESS_LOCKED,
                    "Kargo kuryeye verildikten sonra teslimat saati değiştirilemez.");
        }
        if ((start == null) != (end == null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Saat aralığının başı ve sonu birlikte verilmeli.");
        }
        if (start != null) {
            if (!start.isBefore(end) || Duration.between(start, end).toMinutes() < MIN_MINUTES) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Saat aralığı en az " + MIN_MINUTES + " dakika olmalı ve başı sonundan önce gelmeli.");
            }
            Depot depot = depots.byIdOrPrimary(shipment.getDepotId());
            if (start.isBefore(depot.getOpeningTime()) || end.isAfter(depot.getClosingTime())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Saat aralığı deponun dağıtım saatleri ("
                        + depot.getOpeningTime() + "–" + depot.getClosingTime() + ") içinde olmalı.");
            }
        }
        shipment.setTimeWindow(start, end);
    }
}
