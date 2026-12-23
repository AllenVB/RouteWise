package com.routewise.shipment;

import java.time.LocalDate;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filters for the shipment listing (F3).
 *
 * <p>Built as specifications rather than a JPQL query with {@code :param IS NULL}
 * branches. With a null parameter PostgreSQL cannot infer the type and the
 * driver sends {@code bytea}, so {@code lower(:q)} fails at runtime with
 * "function lower(bytea) does not exist" — a query that compiles, passes unit
 * tests with mocks, and breaks only against the real database.
 */
final class ShipmentSpecifications {

    private ShipmentSpecifications() {}

    static Specification<Shipment> hasStatus(ShipmentStatus status) {
        return status == null
                ? null
                : (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    static Specification<Shipment> orderNumberContains(String q) {
        if (q == null) {
            return null;
        }
        String pattern = "%" + q.toLowerCase() + "%";
        return (root, query, cb) -> cb.like(cb.lower(root.get("orderNumber")), pattern);
    }

    /**
     * O günün işi: o güne girilmiş kargolar, artı rotaya o gün yine girecek olanlar
     * (günü geçmiş ertelenmişler ve günsüz eski bekleyenler) —
     * {@link ShipmentRepository#findPlannableOn} ile aynı kural, liste ile rota tutarlı kalsın.
     */
    static Specification<Shipment> deliveredOn(LocalDate date) {
        return date == null
                ? null
                : (root, query, cb) -> cb.or(
                        cb.equal(root.get("deliveryDate"), date),
                        cb.and(cb.equal(root.get("status"), ShipmentStatus.ERTELENDI),
                                cb.lessThanOrEqualTo(root.get("postponedTo"), date)),
                        cb.and(cb.equal(root.get("status"), ShipmentStatus.BEKLEMEDE),
                                cb.isNull(root.get("deliveryDate"))));
    }

    /** The depot's shipments; those without a depot belong to the central one. */
    static Specification<Shipment> inDepot(Long depotId, boolean central) {
        if (depotId == null) {
            return null;
        }
        return central
                ? (root, query, cb) -> cb.or(cb.equal(root.get("depotId"), depotId), cb.isNull(root.get("depotId")))
                : (root, query, cb) -> cb.equal(root.get("depotId"), depotId);
    }

    static Specification<Shipment> filter(ShipmentStatus status, String q, LocalDate date) {
        return filter(status, q, date, null, false);
    }

    static Specification<Shipment> filter(ShipmentStatus status, String q, LocalDate date,
                                          Long depotId, boolean central) {
        return Specification.allOf(hasStatus(status), orderNumberContains(q), deliveredOn(date),
                inDepot(depotId, central));
    }
}
