package com.routewise.transfer;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import com.routewise.auth.AuthenticatedUser;
import com.routewise.transfer.TransferService.ConsolidationPlan;
import com.routewise.transfer.TransferService.TransferResult;
import com.routewise.transfer.TransferService.TransferView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/depot-transfers")
@Tag(name = "Depo transfer", description = "Depolar arası paket aktarımı ve tek depodan dağıtım önerisi")
public class TransferController {

    /** History page size; the screen shows recent transfers only. */
    private static final int HISTORY_LIMIT = 50;

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    public record TransferRequest(@NotEmpty(message = "Aktarılacak paket seçilmedi.") List<Long> shipmentIds,
                                  @NotNull(message = "Hedef depo gerekli.") Long toDepotId) {}

    @GetMapping("/plan")
    @Operation(summary = "Tek depo önerisi",
            description = """
                    Günün depoda bekleyen paketleri için iki düzen karşılaştırılır: her depo kendi paketini dağıtır,
                    ya da paketler tek depoya aktarılıp oradan dağıtılır (her depo için ayrı senaryo). Dağıtım
                    maliyeti RouteWise ile, aktarma maliyeti depo arası gidiş-dönüş seferleriyle hesaplanır.
                    Hiçbir şey kaydedilmez.
                    """)
    public ConsolidationPlan plan(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.plan(date);
    }

    @PostMapping
    @Operation(summary = "Paket aktar",
            description = "Depoda bekleyen paketler hedef depoya aktarılır; hedefin kapasitesi aşılamaz.")
    public TransferResult transfer(@Valid @RequestBody TransferRequest req,
                                   @AuthenticationPrincipal AuthenticatedUser caller) {
        return service.transfer(req.shipmentIds(), req.toDepotId(), caller.id());
    }

    @GetMapping
    @Operation(summary = "Transfer geçmişi", description = "En yeni " + HISTORY_LIMIT + " aktarım.")
    public List<TransferView> history() {
        return service.history(HISTORY_LIMIT);
    }
}
