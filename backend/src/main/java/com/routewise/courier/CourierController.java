package com.routewise.courier;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.routewise.auth.AuthenticatedUser;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.optimization.RunDtos.RunDetail;
import com.routewise.optimization.RunDtos.StopDetail;
import com.routewise.reroute.RouteChangesService;
import com.routewise.reroute.RouteChangesService.RouteChanges;
import com.routewise.user.Role;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Courier screens K2–K5. The security filter lets couriers and the company in;
 * the company may read (with an explicit courier) but never close a stop.
 */
@RestController
@RequestMapping("/courier")
@Tag(name = "Kurye", description = "Kuryenin günlük rotası, durakları ve rota değişiklikleri (K2–K5)")
public class CourierController {

    private final CourierService service;
    private final RouteChangesService changes;

    public CourierController(CourierService service, RouteChangesService changes) {
        this.service = service;
        this.changes = changes;
    }

    /** Konum alanları isteğe bağlı: kurye izin vermezse durak yine kapanır. */
    public record FailRequest(
            @NotBlank(message = "Sebep gerekli.")
            @Size(max = 300, message = "Sebep en fazla 300 karakter olabilir.")
            String reason,
            @DecimalMin(value = "-90", message = "Enlem -90 ile 90 arasında olmalı.")
            @DecimalMax(value = "90", message = "Enlem -90 ile 90 arasında olmalı.")
            Double lat,
            @DecimalMin(value = "-180", message = "Boylam -180 ile 180 arasında olmalı.")
            @DecimalMax(value = "180", message = "Boylam -180 ile 180 arasında olmalı.")
            Double lon,
            @PositiveOrZero(message = "Konum hatası negatif olamaz.")
            @DecimalMax(value = CloseLocation.MAX_ACCURACY_M, message = "Konum hatası en fazla 100 km olabilir.")
            Double accuracyM) {

        public FailRequest(String reason) {
            this(reason, null, null, null);
        }

        @AssertTrue(message = "Enlem ve boylam birlikte verilmeli.")
        public boolean isLocationComplete() {
            return (lat == null) == (lon == null);
        }

        CloseLocation location() {
            return new CloseLocation(lat, lon, accuracyM);
        }
    }

    @GetMapping("/route")
    @Operation(summary = "Günün rotası",
            description = "Kurye kendi rotasını görür; firma `courierId` vererek okur. Tarih verilmezse bugün (İstanbul).")
    public RunDetail route(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                           @RequestParam(required = false) Long courierId,
                           @AuthenticationPrincipal AuthenticatedUser caller) {
        LocalDate day = date == null ? service.today() : date;
        return service.route(readerCourier(caller, courierId), day);
    }

    @GetMapping("/route/changes")
    @Operation(summary = "Rota değişiklikleri (K5)",
            description = "Gün içindeki yeniden rotalamalar: çıkan, adresi taşınan ve sırası değişen duraklar. "
                    + "`since` verilirse yalnızca ondan sonrakiler; `recomputing` rota şu an yeniden hesaplanıyorsa true.")
    public RouteChanges changes(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since,
                                @RequestParam(required = false) Long courierId,
                                @AuthenticationPrincipal AuthenticatedUser caller) {
        LocalDate day = date == null ? service.today() : date;
        return changes.forCourier(readerCourier(caller, courierId), day, since);
    }

    @GetMapping("/stops/{id}")
    @Operation(summary = "Durak detayı", description = "Alıcı adı ve telefonuyla; başkasının durağı 404.")
    public StopDetail stop(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser caller) {
        Long courierId = caller.role() == Role.COURIER ? service.courierIdOf(caller.id()) : null;
        return service.stop(courierId, id);
    }

    @PostMapping("/stops/{id}/deliver")
    @Operation(summary = "Teslim edildi",
            description = "İlk kapanan durak rotayı yola çıkarır; son durak rotayı tamamlar. Kapalı durak 409. "
                    + "Gövde isteğe bağlı: `{lat, lon, accuracyM}` kuryenin o anki konumu; adrese uzaklığı saklanır. "
                    + "Kapanış sıradaki alıcılara \"kurye yaklaşıyor\" bildirimi gönderir.")
    public StopDetail deliver(@PathVariable Long id, @Valid @RequestBody(required = false) CloseLocation body,
                              @AuthenticationPrincipal AuthenticatedUser caller) {
        return service.deliver(ownCourier(caller), id, body);
    }

    @PostMapping("/stops/{id}/fail")
    @Operation(summary = "Ulaşılamadı",
            description = "Sebep zorunlu; kargo havuza döner ve başka gün planlanabilir. İsteğe bağlı `lat`, `lon`, "
                    + "`accuracyM`: adrese yakın kapanış kuryenin oraya gittiğinin kanıtıdır.")
    public StopDetail fail(@PathVariable Long id, @Valid @RequestBody FailRequest body,
                           @AuthenticationPrincipal AuthenticatedUser caller) {
        return service.fail(ownCourier(caller), id, body.reason().trim(), body.location());
    }

    private Long readerCourier(AuthenticatedUser caller, Long courierId) {
        if (caller.role() == Role.COURIER) {
            return service.courierIdOf(caller.id());   // kurye başkasının rotasını isteyemez
        }
        if (courierId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Firma için courierId gerekli.");
        }
        return courierId;
    }

    /** Duraklar yalnızca kurye tarafından kapatılır; firma okur. */
    private Long ownCourier(AuthenticatedUser caller) {
        if (caller.role() != Role.COURIER) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Durakları yalnızca kurye kapatabilir.");
        }
        return service.courierIdOf(caller.id());
    }
}
