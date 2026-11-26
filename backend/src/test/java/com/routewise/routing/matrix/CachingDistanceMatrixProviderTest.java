package com.routewise.routing.matrix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.routewise.support.ApiTest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Matris önbelleği gerçek veritabanıyla: ıska hesaplatır ve yazar, isabet
 * yeniden hesaplatmaz; ikisi aynı matrisi döner.
 */
class CachingDistanceMatrixProviderTest extends ApiTest {

    @MockitoBean
    private MatrixClient client;

    @Autowired
    private CachingDistanceMatrixProvider provider;

    /** 1 ve 2 birbirine ulaşır; 3'e 1'den gidilir ama 3'ten hiçbir yere dönülmez. */
    private static DistanceMatrix computed() {
        List<Long> ids = List.of(1L, 2L, 3L);
        Double[][] d = {
                {0.0, 1234.5678, 800.004},
                {1234.5, 0.0, null},
                {null, null, 0.0},
        };
        Double[][] s = {
                {0.0, 123.4, 80.6},
                {123.5, 0.0, null},
                {null, null, 0.0},
        };
        return new DistanceMatrix(NodeSetHash.of(ids), ids, d, s, 3);
    }

    private int rows(String hash) {
        return jdbc.queryForObject("SELECT count(*) FROM distance_matrix_cache WHERE node_set_hash = ?",
                Integer.class, hash);
    }

    @Test
    @DisplayName("ıska hesaplatır ve yalnızca ulaşılabilir hücreleri yazar; isabet servisi çağırmaz")
    void shouldComputeOnceAndServeFromCache() {
        when(client.fetch(anyList())).thenReturn(computed());

        DistanceMatrix first = provider.forNodes(List.of(3L, 1L, 2L));
        DistanceMatrix second = provider.forNodes(List.of(1L, 2L, 3L, 2L));

        verify(client, times(1)).fetch(anyList());
        assertThat(rows(first.nodeSetHash())).isEqualTo(6);           // 9 hücre - 3 ulaşılamaz
        assertThat(second.nodeIds()).containsExactly(1L, 2L, 3L);
        assertThat(second.unreachablePairs()).isEqualTo(3);
        assertThat(second.distance(2, 3)).isNull();
        assertThat(second.duration(3, 1)).isNull();
    }

    @Test
    @DisplayName("ıska, sonraki isabetle birebir aynı matrisi döner (cm ve tam saniye)")
    void shouldReturnOnMissWhatAHitWillReturn() {
        when(client.fetch(anyList())).thenReturn(computed());

        DistanceMatrix miss = provider.forNodes(List.of(1L, 2L, 3L));
        DistanceMatrix hit = provider.forNodes(List.of(1L, 2L, 3L));

        // Yuvarlanmamış değerle ilk koşu, yuvarlanmışla tekrarı farklı sıra üretebilirdi.
        assertThat(miss.distance(1, 2)).isEqualTo(1234.57);
        assertThat(miss.duration(1, 2)).isEqualTo(123.0);
        assertThat(miss.duration(1, 3)).isEqualTo(81.0);
        assertThat(miss.distanceM()).isDeepEqualTo(hit.distanceM());
        assertThat(miss.durationS()).isDeepEqualTo(hit.durationS());
        assertThat(miss.unreachablePairs()).isEqualTo(hit.unreachablePairs());
    }

    @Test
    @DisplayName("aynı kümeyi başka istek o arada yazdıysa ikinci yazma hata vermez")
    void shouldTolerateConcurrentWriteOfTheSameSet() {
        String hash = NodeSetHash.of(List.of(1L, 2L, 3L));
        when(client.fetch(anyList())).thenAnswer(inv -> {
            // Hesaplama sürerken diğer istek aynı kümeyi yazıp bitirmiş olsun.
            jdbc.update("""
                    INSERT INTO distance_matrix_cache (node_set_hash, from_node_id, to_node_id, distance_m, duration_s)
                    VALUES (?, 1, 2, 1234.57, 123)
                    """, hash);
            return computed();
        });

        DistanceMatrix m = provider.forNodes(List.of(1L, 2L, 3L));

        assertThat(m.distance(1, 2)).isEqualTo(1234.57);
        assertThat(rows(hash)).isEqualTo(6);
    }
}
