import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { MapView, type MapMarker } from '../../components/map/MapView';
import { ApiError } from '../../lib/apiClient';
import { formatNumber } from '../../lib/format';
import { useDepots, useUpdateWorkload, type Depot } from './api';

/** Bu doluluğun üstünde depo kırmızı görünür; tam dolunca yeni sipariş başka depoya gider. */
const HIGH_OCCUPANCY_PCT = 85;

/**
 * Dağıtım merkezleri: konum, depolama kapasitesi, bekleyen kargo ve filo.
 * Yeni sipariş, fiyat/performans olarak en uygun ve yeri olan depoya yönlendirilir.
 */
export function DepotsPage() {
  const depots = useDepots();
  const list = depots.data ?? [];
  const capacity = list.reduce((a, d) => a + d.capacityKg, 0);
  const stored = list.reduce((a, d) => a + d.storedKg, 0);
  const markers: MapMarker[] = list.map((d) => ({
    id: d.id, lat: d.lat, lon: d.lon, label: d.name.charAt(0), tone: 'depot', title: d.name,
  }));

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Depolar</h1>
          <p className="muted">Dağıtım merkezleri, doluluk ve araçları.</p>
        </div>
      </div>

      <div className="alert info" style={{ marginBottom: 16 }}>
        Yeni sipariş, girildiği anda fiyat/performans olarak en uygun depoya yönlendirilir ve orada depolanır: her depo için
        depo → adres → depo yolunun maliyeti (o deponun araçlarının yakıtı + sürücü) ve süresi hesaplanır, ikisi en iyi depoya
        göre eşit ağırlıkla tartılır. Dolu depo atlanır, sipariş sıradaki en uygun depoya gider. Her depo kendi siparişlerini
        kendi araçlarıyla dağıtır.
      </div>

      {depots.isPending && <p className="muted">Yükleniyor…</p>}
      {list.length > 0 && (
        <div className="stats" aria-label="Toplam" style={{ marginBottom: 16 }}>
          <div className="stat"><b>{list.length}</b><span>depo</span></div>
          <div className="stat"><b>{formatNumber(stored)} / {formatNumber(capacity)} kg</b><span>toplam doluluk</span></div>
          <div className="stat"><b>{list.reduce((a, d) => a + d.storedCount, 0)}</b><span>bekleyen kargo</span></div>
          <div className="stat"><b>{list.reduce((a, d) => a + d.vehicles.length, 0)}</b><span>araç</span></div>
        </div>
      )}

      <div className="grid-2">
        <div className="depot-cards">
          {list.map((d) => <DepotCard key={d.id} depot={d} />)}
        </div>
        <section className="card stack" aria-label="Harita">
          <MapView markers={markers} height={460} />
        </section>
      </div>
    </>
  );
}

function DepotCard({ depot: d }: { depot: Depot }) {
  const pct = Math.min(100, d.occupancyPct);
  return (
    <section className="card stack" aria-label={d.name}>
      <div>
        <h2 style={{ margin: 0 }}>{d.name}</h2>
        <span className="muted">{d.addressText ?? '—'}{d.central && ' · merkez'}</span>
      </div>
      <div>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <span>Doluluk</span>
          <b>%{formatNumber(d.occupancyPct)}</b>
        </div>
        <div className={`occupancy${d.occupancyPct >= HIGH_OCCUPANCY_PCT ? ' high' : ''}`} role="meter"
          aria-label={`${d.name} doluluk`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct}>
          <span style={{ width: `${pct}%` }} />
        </div>
        <span className="muted">{formatNumber(d.storedKg)} / {formatNumber(d.capacityKg)} kg · {d.storedCount} kargo bekliyor</span>
      </div>
      <div>
        <span className="muted">Araçlar</span>
        {d.vehicles.length === 0 ? <p className="muted">Araç yok — bu depoya sipariş yönlendirilmez.</p> : (
          <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
            {d.vehicles.map((v) => <li key={v.id}>{v.plate} · {formatNumber(v.capacityKg)} kg</li>)}
          </ul>
        )}
      </div>
      {d.breakEnabled !== undefined && <WorkloadForm depot={d} />}
    </section>
  );
}

const workloadSchema = z.object({
  /** Boş = sınırsız. */
  maxStops: z.number().int('Tam sayı olmalı.').min(1, 'En az 1 olmalı.').max(299, 'En fazla 299.').nullable(),
  breakEnabled: z.boolean(),
});
type WorkloadForm = z.infer<typeof workloadSchema>;

/** Boş alan sınır yok demektir; gerisi sayıya çevrilir, doğrulama şemada. */
const toCount = (v: unknown) => (v === '' || v == null ? null : Number(v));

/**
 * Adil iş yükü: kurye başına durak sınırı (sert kısıt) ve yasal mola. Mola süresini
 * kanun çalışma gününden belirler; burada yalnızca açılıp kapatılır.
 */
function WorkloadForm({ depot: d }: { depot: Depot }) {
  const update = useUpdateWorkload(d.id);
  const form = useForm<WorkloadForm>({
    resolver: zodResolver(workloadSchema),
    values: { maxStops: d.maxStopsPerRoute ?? null, breakEnabled: d.breakEnabled ?? true },
  });
  const { errors, isDirty } = form.formState;

  function submit(v: WorkloadForm) {
    update.mutate({ maxStopsPerRoute: v.maxStops, breakEnabled: v.breakEnabled });
  }

  return (
    <form className="stack" aria-label={`${d.name} iş yükü`} noValidate onSubmit={form.handleSubmit(submit)}>
      <span className="muted">Kurye iş yükü</span>
      <label>
        Kurye başına en fazla durak <span className="muted">(boş: sınırsız)</span>
        <input type="number" min="1" step="1" {...form.register('maxStops', { setValueAs: toCount })} />
        {errors.maxStops && <span className="field-error">{errors.maxStops.message}</span>}
      </label>
      {/* Global label sütun düzenindedir; kutucuk metnin yanında dursun. */}
      <label className="row" style={{ flexDirection: 'row', flexWrap: 'nowrap', gap: 8, fontWeight: 400 }}>
        <input type="checkbox" {...form.register('breakEnabled')} />
        Yasal mola (İş Kanunu md. 68){d.breakEnabled && d.breakMinutes ? ` · ${d.breakMinutes} dk, günün ortasında` : ''}
      </label>
      <div className="row">
        <button type="submit" disabled={!isDirty || update.isPending}>
          {update.isPending ? 'Kaydediliyor…' : 'Kaydet'}
        </button>
        {update.isSuccess && !isDirty && <span role="status" className="muted">Kaydedildi · sonraki rotalarda geçerli.</span>}
      </div>
      {update.error && (
        <div role="alert" className="alert danger">
          {update.error instanceof ApiError ? update.error.message : 'Kaydedilemedi.'}
        </div>
      )}
    </form>
  );
}
