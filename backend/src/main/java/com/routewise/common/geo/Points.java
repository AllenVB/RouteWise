package com.routewise.common.geo;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

/**
 * Builds WGS84 points.
 *
 * <p>JTS takes coordinates as (x, y) — that is (longitude, latitude). Humans and
 * map UIs say "lat, lon", so the argument order is the single most common place
 * to silently put a Bandırma address in the Indian Ocean. This helper exists so
 * the swap happens in exactly one place.
 */
public final class Points {

    public static final int SRID_WGS84 = 4326;

    private static final GeometryFactory FACTORY =
            new GeometryFactory(new PrecisionModel(), SRID_WGS84);

    private Points() {}

    /** @param lat enlem, @param lon boylam — insan sırası */
    public static Point of(double lat, double lon) {
        return FACTORY.createPoint(new Coordinate(lon, lat));
    }

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    /** Büyük daire (haversine) uzaklığı, metre — kapanış konumu ile adres arası gibi kısa mesafeler için. */
    public static double distanceM(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    public static double latOf(Point p) {
        return p.getY();
    }

    public static double lonOf(Point p) {
        return p.getX();
    }
}
