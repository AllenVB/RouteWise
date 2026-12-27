package com.routewise.recipient;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.routewise.auth.AuthenticatedUser;
import com.routewise.recipient.MyShipmentService.MyShipment;
import com.routewise.shipment.TimeWindowCapacity.Availability;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/me/shipments")
@Tag(name = "Alıcı — kargolarım", description = "Alıcının kendi kargoları (A2, A3)")
public class MyShipmentController {

    private final MyShipmentService service;
    private final PostponeService postpone;

    public MyShipmentController(MyShipmentService service, PostponeService postpone) {
        this.service = service;
        this.postpone = postpone;
    }

    public record PostponeRequest(@NotNull LocalDate date) {}

    /** Both null: any time of the day. */
    public record TimeWindowRequest(LocalTime start, LocalTime end) {}

    @GetMapping
    @Operation(summary = "Kargolarım", description = "Yeniden eskiye; sevk edildiyse tahmini teslim saatiyle.")
    public List<MyShipment> list(@AuthenticationPrincipal AuthenticatedUser caller) {
        return service.list(caller.id());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Kargo detayı", description = "Başkasının kargosu 404 — var olduğu sızdırılmaz.")
    public MyShipment get(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser caller) {
        return service.get(caller.id(), id);
    }

    @PutMapping("/{id}/time-window")
    @Operation(summary = "Teslimat saatim",
            description = "Alıcı kargosu için saat aralığı seçer ya da kaldırır (ikisi de boş). Planlama bu "
                    + "aralığa uymaya çalışır; garanti değildir. Kurye kargoyu aldıysa 409 ADDRESS_LOCKED; "
                    + "o günün aralığı doluysa 409 TIME_WINDOW_FULL; başkasının kargosu 404.")
    public MyShipment setTimeWindow(@PathVariable Long id, @RequestBody TimeWindowRequest body,
                                    @AuthenticationPrincipal AuthenticatedUser caller) {
        return service.setTimeWindow(caller.id(), id, body.start(), body.end());
    }

    @GetMapping("/{id}/time-windows")
    @Operation(summary = "Seçilebilir teslimat saatleri",
            description = "Kargonun günündeki hazır aralıklar ve doluluğu. Dolu aralık seçilemez (409 "
                    + "TIME_WINDOW_FULL). Teslim tarihi olmayan kargoda kapasite yoktur (capacity null).")
    public Availability timeWindows(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser caller) {
        return service.timeWindows(caller.id(), id);
    }

    @PostMapping("/{id}/postpone")
    @Operation(summary = "Başka gün gelsin",
            description = "Kargoyu yarından en fazla 14 gün sonrasına erteler. Kurye yoldaysa durak rotadan "
                    + "çıkar ve rota son kapanan duraktan yeniden hesaplanır. Teslim edilmişse 409 "
                    + "SHIPMENT_NOT_POSTPONABLE; başkasının kargosu 404.")
    public MyShipment postpone(@PathVariable Long id, @Valid @RequestBody PostponeRequest body,
                               @AuthenticationPrincipal AuthenticatedUser caller) {
        return postpone.postpone(caller.id(), id, body.date());
    }
}
