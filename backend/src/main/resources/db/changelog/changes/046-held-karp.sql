--liquibase formatted sql

-- Held-Karp (dinamik programlama): 18 durağa kadar ikinci kesin yöntem. Tur
-- karşılaştırması onu da kaydeder; plan koşusu olarak kullanılmaz ama algoritma
-- adları iki tabloda aynı listeyi taşır (Algorithm enum'u ile birebir).

--changeset routewise:046-held-karp
--comment HELD_KARP algoritma adını tur karşılaştırma ve koşu kısıtlarına ekler
ALTER TABLE tour_comparison_runs DROP CONSTRAINT ck_tour_algorithm;
ALTER TABLE tour_comparison_runs ADD CONSTRAINT ck_tour_algorithm
    CHECK (algorithm IN ('NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE', 'DFS_EXHAUSTIVE', 'HELD_KARP'));
ALTER TABLE optimization_runs DROP CONSTRAINT ck_runs_algorithm;
ALTER TABLE optimization_runs ADD CONSTRAINT ck_runs_algorithm
    CHECK (algorithm IN ('NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE', 'DFS_EXHAUSTIVE', 'HELD_KARP'));
--rollback ALTER TABLE optimization_runs DROP CONSTRAINT ck_runs_algorithm;
--rollback ALTER TABLE optimization_runs ADD CONSTRAINT ck_runs_algorithm CHECK (algorithm IN ('NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE', 'DFS_EXHAUSTIVE'));
--rollback ALTER TABLE tour_comparison_runs DROP CONSTRAINT ck_tour_algorithm;
--rollback ALTER TABLE tour_comparison_runs ADD CONSTRAINT ck_tour_algorithm CHECK (algorithm IN ('NAIVE', 'GREEDY_NN', 'SAVINGS', 'ROUTEWISE', 'DFS_EXHAUSTIVE'));
