--liquibase formatted sql

-- Koşunun girdisi: optimizasyon anında planlanabilir olan kargoların id'leri (artan,
-- virgülle). Rota ekranı bunu o anki siparişlerle karşılaştırır; sipariş eklenmiş ya da
-- başka depoya aktarılmışsa "siparişler değişti" uyarısı çıkar. Eski koşularda boş kalır
-- (bilinmiyor: uyarı çıkmaz).

--changeset routewise:047-run-inputs
--comment Optimizasyon koşusunun girdi kargoları
ALTER TABLE optimization_runs ADD COLUMN input_shipment_ids TEXT;
--rollback ALTER TABLE optimization_runs DROP COLUMN input_shipment_ids;
