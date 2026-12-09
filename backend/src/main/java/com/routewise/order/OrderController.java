package com.routewise.order;

import jakarta.validation.Valid;

import com.routewise.auth.AuthenticatedUser;
import com.routewise.shipment.ShipmentDtos.ShipmentResponse;
import com.routewise.shipment.ShipmentMapper;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orders")
@Tag(name = "Sipariş", description = "Sade sipariş girişi: müşteri, ağırlık, gün ve haritadaki nokta")
public class OrderController {

    private final OrderService service;
    private final ShipmentMapper mapper;

    public OrderController(OrderService service, ShipmentMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Sipariş oluştur",
            description = """
                    Müşteri (telefonu eşleşirse mevcut müşteri), adres ve kargo tek işlemde yazılır.
                    Nokta otomatik kontrollerden geçmezse 422 (OUTSIDE_SERVICE_AREA / TOO_FAR_FROM_ROAD)
                    ve hiçbir şey kaydedilmez. Geçen adres onaylayan firma kullanıcısı adına doğrulanır.
                    Kargo yalnızca kendi teslim gününün planına girer.
                    """)
    public ShipmentResponse create(@Valid @RequestBody OrderRequest req,
                                   @AuthenticationPrincipal AuthenticatedUser caller) {
        return mapper.toResponse(service.create(req, caller.id()));
    }
}
