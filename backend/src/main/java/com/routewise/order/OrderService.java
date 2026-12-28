package com.routewise.order;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import com.routewise.address.Address;
import com.routewise.address.AddressDtos.CreateAddressRequest;
import com.routewise.address.AddressDtos.ValidationResult;
import com.routewise.address.AddressService;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.depot.Depot;
import com.routewise.recipient.Recipient;
import com.routewise.recipient.RecipientRepository;
import com.routewise.shipment.OrderNumberGenerator;
import com.routewise.shipment.Shipment;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.shipment.TimeWindowService;
import com.routewise.user.Role;
import com.routewise.user.User;
import com.routewise.user.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sade sipariş akışı: firma tek formda müşteriyi, ağırlığı, günü ve haritadaki
 * noktayı girer; sipariş tek işlemde kaydedilir.
 *
 * <p>Adres yine aynı otomatik kontrollerden geçer (hizmet alanı, yola uzaklık,
 * aykırı değer); geçemeyen nokta 422 ile reddedilir ve hiçbir şey yazılmaz.
 * Geçen nokta, siparişi onaylayan firma kullanıcısı adına doğrulanmış sayılır:
 * konumu haritada kendisi seçip onaylamıştır — ayrı bir doğrulama kuyruğu yoktur.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    static final String CUSTOMER_EMAIL_DOMAIN = "@musteri.routewise.local";

    private final UserRepository users;
    private final RecipientRepository recipients;
    private final AddressService addresses;
    private final ShipmentRepository shipments;
    private final OrderNumberGenerator orderNumbers;
    private final PasswordEncoder passwords;
    private final Clock clock;
    private final DepotAssigner depots;
    private final TimeWindowService timeWindows;

    public OrderService(UserRepository users, RecipientRepository recipients, AddressService addresses,
                        ShipmentRepository shipments, OrderNumberGenerator orderNumbers,
                        PasswordEncoder passwords, Clock clock, DepotAssigner depots,
                        TimeWindowService timeWindows) {
        this.timeWindows = timeWindows;
        this.depots = depots;
        this.users = users;
        this.recipients = recipients;
        this.addresses = addresses;
        this.shipments = shipments;
        this.orderNumbers = orderNumbers;
        this.passwords = passwords;
        this.clock = clock;
    }

    @Transactional
    public Shipment create(OrderRequest req, Long companyUserId) {
        ValidationResult check = checked(req);
        // Kargo, fiyat/performans olarak en uygun ve yeri olan depoda bekler, oradan dağıtılır.
        // Yazmadan önce seçilir: depolar doluysa hiçbir kayıt oluşmasın.
        Depot depot = depots.choose(check.snappedNodeId(), req.weightKg(), req.deliveryDate());
        return place(req, companyUserId, check, depot);
    }

    /**
     * Same as {@link #create}, but into the given depot instead of the cheapest one: the
     * local demo seeds a fixed set of orders per depot. Address checks are the same.
     */
    @Transactional
    public Shipment createAt(OrderRequest req, Long companyUserId, Depot depot) {
        return place(req, companyUserId, checked(req), depot);
    }

    private ValidationResult checked(OrderRequest req) {
        if (req.deliveryDate().isBefore(LocalDate.now(clock))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Teslim günü geçmiş bir gün olamaz.");
        }
        var loc = req.location();
        // Önce konum: geçmeyen noktada müşteri kaydı dahil hiçbir şey yazılmasın.
        // Sokak adı adres metni için de kullanılır; create() kontrolü yeniden yapar.
        ValidationResult check = addresses.validate(loc.lat(), loc.lon(), null);
        AddressService.requireAcceptable(check);
        return check;
    }

    private Shipment place(OrderRequest req, Long companyUserId, ValidationResult check, Depot depot) {
        var loc = req.location();
        Long recipientId = recipientFor(req.customerName().trim(), blankToNull(req.phone()));
        Address address = addresses.create(recipientId,
                new CreateAddressRequest(addressText(check.reverseGeocoded(), blankToNull(req.addressNote())),
                        null, null, loc));
        addresses.verify(address.getId(), companyUserId);

        Shipment shipment = new Shipment(orderNumbers.next(), recipientId, address.getId(),
                req.weightKg(), req.deliveryDate());
        shipment.assignTo(depot.getId());
        // Geçersiz aralık tüm siparişi geri alır (transaction): yarım müşteri kaydı kalmaz.
        timeWindows.apply(shipment, req.timeWindowStart(), req.timeWindowEnd());
        Shipment saved = shipments.save(shipment);
        log.info("siparis olusturuldu: {} ({}) -> {}", saved.getOrderNumber(), req.deliveryDate(), depot.getName());
        return saved;
    }

    /** Telefon verildiyse ve aynı telefonlu müşteri varsa ona yazılır; yoksa yeni müşteri. */
    private Long recipientFor(String name, String phone) {
        if (phone != null) {
            var existing = users.findFirstByRoleAndPhoneOrderByIdAsc(Role.RECIPIENT, phone)
                    .flatMap(u -> recipients.findByUserId(u.getId()));
            if (existing.isPresent()) {
                return existing.get().getId();
            }
        }
        // Giriş yapamayan kayıt: e-posta benzersiz olmalı, parola hiç kimsenin bilmediği rastgele bir değer.
        User user = users.save(User.customerWithoutLogin(
                "siparis-" + UUID.randomUUID() + CUSTOMER_EMAIL_DOMAIN,
                passwords.encode(UUID.randomUUID().toString()), name, phone));
        return recipients.save(new Recipient(user.getId())).getId();
    }

    static String addressText(String street, String note) {
        String place = (street == null || street.isBlank() ? "Haritada seçilen konum" : street) + ", Bandırma";
        return note == null ? place : note + ", " + place;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
