package com.routewise.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.routewise.common.error.ApiException;
import com.routewise.cost.CostParameters;
import com.routewise.cost.CostParametersRepository;
import com.routewise.depot.Depot;
import com.routewise.depot.DepotService;
import com.routewise.routing.matrix.DistanceMatrix;
import com.routewise.routing.matrix.DistanceMatrixProvider;
import com.routewise.shipment.ShipmentRepository;
import com.routewise.vehicle.Vehicle;
import com.routewise.vehicle.VehicleRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DepotAssignerTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 15);
    private static final long ADDRESS = 101L;

    private final DepotService depots = mock(DepotService.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final DistanceMatrixProvider matrices = mock(DistanceMatrixProvider.class);
    private final CostParametersRepository costs = mock(CostParametersRepository.class);
    private final DepotAssigner assigner = new DepotAssigner(depots, vehicles, shipments, matrices, costs);

    private Depot fast;
    private Depot cheap;

    @BeforeEach
    void setUp() {
        // Sürücü maliyeti 0: maliyet yalnızca yakıt, süre ayrı bir ölçü olsun.
        CostParameters price = mock(CostParameters.class);
        when(price.getFuelPricePerL()).thenReturn(new BigDecimal("44"));
        when(price.getDriverCostPerHour()).thenReturn(BigDecimal.ZERO);
        when(costs.findFirstByEffectiveFromLessThanEqualOrderByEffectiveFromDesc(DAY)).thenReturn(Optional.of(price));

        fast = depot(1L, 1L, "100");
        cheap = depot(2L, 2L, "100");
        when(depots.all()).thenReturn(List.of(fast, cheap));
        fleet(1L, "9");
        fleet(2L, "9");
        when(shipments.storedPerDepot()).thenReturn(List.of());

        // Hızlı depo: gidiş-dönüş 10 km / 600 sn. Ucuz depo: 8 km / 1500 sn (dolambaçlı, yavaş yol).
        Map<Long, double[]> leg = Map.of(1L, new double[] {5000, 300}, 2L, new double[] {4000, 750});
        when(matrices.forNodes(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            int n = ids.size();
            Double[][] d = new Double[n][n];
            Double[][] t = new Double[n][n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    long a = ids.get(i);
                    long b = ids.get(j);
                    long depotNode = a == ADDRESS ? b : a;
                    boolean pair = (a == ADDRESS) != (b == ADDRESS);
                    d[i][j] = pair ? leg.get(depotNode)[0] : 0.0;
                    t[i][j] = pair ? leg.get(depotNode)[1] : 0.0;
                }
            }
            return new DistanceMatrix("h", ids, d, t, 0);
        });
    }

    private Depot depot(long id, long node, String capacityKg) {
        Depot d = mock(Depot.class);
        when(d.getId()).thenReturn(id);
        when(d.getSnappedNodeId()).thenReturn(node);
        when(d.getCapacityKg()).thenReturn(new BigDecimal(capacityKg));
        return d;
    }

    private void fleet(long depotId, String fuel) {
        Vehicle v = mock(Vehicle.class);
        when(v.getFuelLPer100km()).thenReturn(new BigDecimal(fuel));
        when(vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(depotId)).thenReturn(List.of(v));
    }

    private static ShipmentRepository.DepotLoad load(Long depotId, String kg) {
        ShipmentRepository.DepotLoad l = mock(ShipmentRepository.DepotLoad.class);
        when(l.getDepotId()).thenReturn(depotId);
        when(l.getStoredKg()).thenReturn(new BigDecimal(kg));
        return l;
    }

    @Test
    @DisplayName("fiyat/performans: biraz pahalı ama çok daha hızlı depo, yalnızca ucuz olana tercih edilir")
    void shouldPreferBestPricePerformanceNotJustCheapest() {
        // hızlı: 10 km × 9 L/100 × 44 = 39.6 TL, 600 sn → 39.6/31.68 + 1 = 2.25
        // ucuz:  8 km → 31.68 TL, 1500 sn            → 1 + 2.5 = 3.5
        assertThat(assigner.choose(ADDRESS, BigDecimal.ONE, DAY)).isSameAs(fast);

        var options = assigner.options(ADDRESS, BigDecimal.ONE, DAY);
        assertThat(options).extracting(DepotAssigner.Option::costTry)
                .satisfiesExactly(c -> assertThat(c).isCloseTo(39.6, within(1e-9)),
                        c -> assertThat(c).isCloseTo(31.68, within(1e-9)));
    }

    @Test
    @DisplayName("dolu depo atlanır; boş depo kaydı merkezin yüküne sayılır")
    void shouldSkipFullDepotCountingDepotlessCargoAsCentral() {
        var loads = List.of(load(null, "60"), load(1L, "39.5"));
        when(shipments.storedPerDepot()).thenReturn(loads);

        assertThat(assigner.choose(ADDRESS, BigDecimal.ONE, DAY)).isSameAs(cheap);    // 99.5 + 1 > 100
    }

    @Test
    @DisplayName("aracı olmayan depo seçilmez")
    void shouldIgnoreDepotWithoutVehicles() {
        when(vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(1L)).thenReturn(List.of());

        assertThat(assigner.choose(ADDRESS, BigDecimal.ONE, DAY)).isSameAs(cheap);
    }

    @Test
    @DisplayName("tüm depolar doluysa sipariş alınmaz")
    void shouldRejectWhenEveryDepotIsFull() {
        assertThatThrownBy(() -> assigner.choose(ADDRESS, new BigDecimal("101"), DAY))
                .isInstanceOf(ApiException.class)
                .hasMessage("Tüm depolar dolu; yeni sipariş alınamıyor.");
    }

    @Test
    @DisplayName("hiçbir depo adrese ulaşamıyorsa sebebi söylenir")
    void shouldExplainWhenNoDepotCanServe() {
        when(vehicles.findByDepotIdAndActiveTrueOrderByIdAsc(any())).thenReturn(List.of());

        assertThatThrownBy(() -> assigner.choose(ADDRESS, BigDecimal.ONE, DAY))
                .hasMessage("Bu adrese araç gönderebilen depo yok.");
    }
}
