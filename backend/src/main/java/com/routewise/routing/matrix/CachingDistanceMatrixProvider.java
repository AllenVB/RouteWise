package com.routewise.routing.matrix;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Serves the matrix from the database, computing it only on a miss.
 *
 * <p>Without this cache the system is unusable while the algorithm is being
 * tuned: a metaheuristic needs the matrix once per run, but tuning means
 * hundreds of runs over the same stop set. The key is the node set, so an
 * identical set never pays twice.
 *
 * <p><b>Unreachable pairs are not stored.</b> The cache columns are NOT NULL and
 * a sentinel distance would be worse than useless — the optimizer would read it
 * as "expensive but drivable". A cell absent from the cached rows therefore
 * means unreachable, and is read back as {@code null}.
 *
 * <p><b>A miss returns exactly what a later hit will.</b> The cache keeps metres
 * to the centimetre and seconds as whole numbers; handing the optimizer the
 * unrounded values on the first run would make the same plan, with the same
 * seed, come out differently the second time.
 *
 * <p>Two requests may miss on the same set at once (two users optimizing one
 * plan). Both compute; the second insert is a no-op ({@code ON CONFLICT DO
 * NOTHING}) instead of a unique-constraint failure. The optimizer call runs
 * outside any transaction, so no database connection waits on it.
 */
@Service
public class CachingDistanceMatrixProvider implements DistanceMatrixProvider {

    private static final Logger log = LoggerFactory.getLogger(CachingDistanceMatrixProvider.class);

    private final MatrixCacheRepository repository;
    private final MatrixClient client;
    private final JdbcTemplate jdbc;

    public CachingDistanceMatrixProvider(MatrixCacheRepository repository, MatrixClient client, JdbcTemplate jdbc) {
        this.repository = repository;
        this.client = client;
        this.jdbc = jdbc;
    }

    @Override
    public DistanceMatrix forNodes(List<Long> nodeIds) {
        String hash = NodeSetHash.of(nodeIds);

        List<MatrixCacheEntry> cached = repository.findByNodeSetHash(hash);
        if (!cached.isEmpty()) {
            log.debug("matris cache isabet: {} ({} hücre)", hash.substring(0, 12), cached.size());
            return fromCells(hash, nodeIds, cached.stream()
                    .map(e -> new Cell(e.getFromNodeId(), e.getToNodeId(), e.getDistanceM(), e.getDurationS()))
                    .toList());
        }

        log.info("matris cache ıska: {} — hesaplanıyor", hash.substring(0, 12));
        List<Cell> cells = cells(client.fetch(nodeIds));
        store(hash, cells);
        return fromCells(hash, nodeIds, cells);
    }

    /** One cell as the cache holds it: metres to the centimetre, whole seconds. */
    record Cell(long from, long to, double distanceM, int durationS) {}

    private static List<Cell> cells(DistanceMatrix m) {
        List<Cell> out = new ArrayList<>();
        for (int i = 0; i < m.size(); i++) {
            for (int j = 0; j < m.size(); j++) {
                Double d = m.distanceM()[i][j];
                Double s = m.durationS()[i][j];
                if (d == null || s == null) {
                    continue;   // ulaşılamaz: satır yazılmaz
                }
                out.add(new Cell(m.nodeIds().get(i), m.nodeIds().get(j),
                        BigDecimal.valueOf(d).setScale(2, RoundingMode.HALF_UP).doubleValue(),
                        (int) Math.round(s)));
            }
        }
        return out;
    }

    private static DistanceMatrix fromCells(String hash, List<Long> requested, List<Cell> cells) {
        List<Long> ids = requested.stream().distinct().sorted().toList();
        int n = ids.size();
        Double[][] dist = new Double[n][n];
        Double[][] dur = new Double[n][n];

        for (Cell c : cells) {
            int i = ids.indexOf(c.from());
            int j = ids.indexOf(c.to());
            if (i < 0 || j < 0) {
                continue;   // küme değişmişse ilgisiz satır; hash eşleştiği için beklenmez
            }
            dist[i][j] = c.distanceM();
            dur[i][j] = (double) c.durationS();
        }

        int unreachable = 0;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (dist[i][j] == null) {
                    unreachable++;   // yazılmamış hücre = yol yok
                }
            }
        }
        return new DistanceMatrix(hash, ids, dist, dur, unreachable);
    }

    private void store(String hash, List<Cell> cells) {
        int[][] written = jdbc.batchUpdate("""
                INSERT INTO distance_matrix_cache (node_set_hash, from_node_id, to_node_id, distance_m, duration_s)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT uq_matrix_cell DO NOTHING
                """, cells, 500, (ps, c) -> {
                    ps.setString(1, hash);
                    ps.setLong(2, c.from());
                    ps.setLong(3, c.to());
                    ps.setBigDecimal(4, BigDecimal.valueOf(c.distanceM()));
                    ps.setInt(5, c.durationS());
                });
        long inserted = java.util.Arrays.stream(written).flatMapToInt(java.util.Arrays::stream)
                .filter(r -> r > 0).count();
        log.info("matris cache'lendi: {} hücre yazıldı, {} zaten vardı", inserted, cells.size() - inserted);
    }
}
