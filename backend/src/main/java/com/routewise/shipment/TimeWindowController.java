package com.routewise.shipment;

import java.time.LocalDate;

import com.routewise.shipment.TimeWindowCapacity.Availability;

import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/time-windows")
@Tag(name = "Teslimat saatleri", description = "Saat aralıklarının günlük kapasitesi")
public class TimeWindowController {

    private final TimeWindowCapacity capacity;

    public TimeWindowController(TimeWindowCapacity capacity) {
        this.capacity = capacity;
    }

    @GetMapping("/availability")
    @Operation(summary = "Saat aralığı doluluğu",
            description = "Deponun o günkü hazır aralıkları: kapasite (araç × aralık süresi × kullanım oranı ÷ "
                    + "durak başı süre), dolan yer ve dolu mu. Firma dolu aralığı yine de atayabilir; alıcı "
                    + "atayamaz. depotId verilmezse merkez depo.")
    public Availability availability(
            @RequestParam(required = false) Long depotId,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return capacity.forDepot(depotId, date);
    }
}
