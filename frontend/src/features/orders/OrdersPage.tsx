import { useState } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Link } from 'react-router';
import { MapView, type MapMarker } from '../../components/map/MapView';
import { Badge } from '../../components/ui/Badge';
import { ApiError } from '../../lib/apiClient';
import { formatDate, formatNumber, shipmentLabel, todayInDepot } from '../../lib/format';
import { depotOf, useDepots } from '../depots/api';
import { useDeleteShipment } from '../shipments/api';
import { useValidatePoint } from '../verification/api';
import { useCreateOrder, useDayOrders } from './api';

const schema = z.object({
  customerName: z.string().trim().min(1, 'Müşteri adı gerekli.').max(150, 'En fazla 150 karakter.'),
  phone: z.string().trim().regex(/^(\+?[0-9 ]{7,20})?$/, 'Telefon yalnızca rakam içermeli.'),
  weightKg: z.number({ error: 'Ağırlık gerekli.' }).gt(0, 'Ağırlık sıfırdan büyük olmalı.').max(1000, 'En fazla 1000 kg.'),
  deliveryDate: z.string().min(1, 'Teslim günü gerekli.'),
  addressNote: z.string().trim().max(200, 'En fazla 200 karakter.'),
});
type Form = z.infer<typeof schema>;

interface Point { lat: number; lon: number }

/**
 * Sipariş girişi: müşteri, ağırlık, gün; adres haritaya tıklanarak seçilir.
 * Nokta otomatik kontrollerden geçince "Siparişi onayla" açılır; kaydedilen sipariş
 * doğrudan o günün rotasına girer (ayrı adres onayı yok).
 */
export function OrdersPage() {
  const today = todayInDepot();
  const [point, setPoint] = useState<Point | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const form = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: { customerName: '', phone: '', deliveryDate: today, addressNote: '' },
  });
  const day = useWatch({ control: form.control, name: 'deliveryDate' }) || today;
  const check = useValidatePoint(point?.lat ?? null, point?.lon ?? null);
  const create = useCreateOrder();
  const orders = useDayOrders(day);
  const remove = useDeleteShipment();
  const depots = useDepots();
  const depotName = (id: number | null | undefined) => depotOf(id, depots.data ?? [])?.name ?? '—';
  const { errors } = form.formState;

  const pointOk = check.data?.acceptable === true;
  const markers: MapMarker[] = point ? [{ id: 'pick', lat: point.lat, lon: point.lon, tone: 'selected', title: 'Teslimat noktası' }] : [];

  function submit(v: Form) {
    if (!point || !pointOk) return;
    setSaved(null);
    create.mutate(
      {
        customerName: v.customerName,
        phone: v.phone || undefined,
        weightKg: v.weightKg,
        deliveryDate: v.deliveryDate,
        location: point,
        addressNote: v.addressNote || undefined,
      },
      {
        onSuccess: (s) => {
          const to = s.depotId != null && depots.data ? ` · depo: ${depotName(s.depotId)}` : '';
          setSaved(`${s.orderNumber} kaydedildi${to} · ${s.address.text ?? ''}`);
          form.reset({ customerName: '', phone: '', weightKg: undefined, deliveryDate: v.deliveryDate, addressNote: '' });
          setPoint(null);
        },
      },
    );
  }

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Siparişler</h1>
          <p className="muted">Siparişi gir, teslimat noktasını haritada işaretle ve onayla.</p>
        </div>
      </div>

      <div className="grid-2">
        <form className="card stack" aria-label="Yeni sipariş" noValidate onSubmit={form.handleSubmit(submit)}>
          <h2 style={{ margin: 0 }}>Yeni sipariş</h2>
          <label>
            Müşteri adı
            <input {...form.register('customerName')} autoComplete="off" />
            {errors.customerName && <span className="field-error">{errors.customerName.message}</span>}
          </label>
          <label>
            Telefon <span className="muted">(isteğe bağlı)</span>
            <input {...form.register('phone')} inputMode="tel" autoComplete="off" />
            {errors.phone && <span className="field-error">{errors.phone.message}</span>}
          </label>
          <div className="row" style={{ alignItems: 'flex-start' }}>
            <label style={{ flex: 1 }}>
              Ağırlık (kg)
              <input type="number" step="0.1" min="0" {...form.register('weightKg', { valueAsNumber: true })} />
              {errors.weightKg && <span className="field-error">{errors.weightKg.message}</span>}
            </label>
            <label style={{ flex: 1 }}>
              Teslim günü
              <input type="date" min={today} {...form.register('deliveryDate')} />
              {errors.deliveryDate && <span className="field-error">{errors.deliveryDate.message}</span>}
            </label>
          </div>
          <label>
            Adres notu <span className="muted">(isteğe bağlı: bina, daire)</span>
            <input {...form.register('addressNote')} autoComplete="off" />
            {errors.addressNote && <span className="field-error">{errors.addressNote.message}</span>}
          </label>

          <div aria-live="polite">
            {!point && <p className="muted">Teslimat noktası: haritaya tıkla.</p>}
            {point && check.isPending && <p className="muted">Nokta kontrol ediliyor…</p>}
            {point && check.data && pointOk && (
              <div className="alert ok">Adres: {check.data.reverseGeocoded ?? 'seçilen konum'}, Bandırma</div>
            )}
            {point && check.data && !pointOk && (
              <div role="alert" className="alert danger">Bu nokta kullanılamaz: {check.data.blockers.join(' ')}</div>
            )}
          </div>

          <button type="submit" className="primary" disabled={!pointOk || create.isPending}>
            {create.isPending ? 'Kaydediliyor…' : 'Siparişi onayla'}
          </button>
          {saved && <div role="status" className="alert ok">{saved}</div>}
          {create.error instanceof ApiError && <div role="alert" className="alert danger">{create.error.message}</div>}
        </form>

        <section className="card stack" aria-label="Harita">
          <MapView markers={markers} onPick={(lat, lon) => { setPoint({ lat, lon }); setSaved(null); }} height={460} fit={false} />
        </section>
      </div>

      <section className="card stack" aria-label="Günün siparişleri" style={{ marginTop: 16 }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>{formatDate(day)} siparişleri {orders.data && <span className="muted">· {orders.data.length}</span>}</h2>
          {orders.data && orders.data.length > 0 && <Link to={`/firma/rota?gun=${day}`}>Bu günün rotasını oluştur →</Link>}
        </div>
        {orders.data?.length === 0 && <div className="empty">Bu gün için sipariş yok.</div>}
        {orders.data && orders.data.length > 0 && (
          <div className="table-wrap">
            <table>
              <thead><tr><th>Sipariş no</th><th>Müşteri</th><th>Adres</th><th>Ağırlık</th><th>Depo</th><th>Durum</th><th /></tr></thead>
              <tbody>
                {orders.data.map((s) => (
                  <tr key={s.id}>
                    <td className="nowrap"><b>{s.orderNumber}</b></td>
                    <td>{s.recipient.fullName ?? '—'}</td>
                    <td>{s.address.text ?? '—'}</td>
                    <td className="nowrap">{formatNumber(s.weightKg)} kg</td>
                    <td className="nowrap">{depotName(s.depotId)}</td>
                    <td><Badge {...shipmentLabel[s.status]} /></td>
                    <td>
                      {s.status === 'BEKLEMEDE' && (
                        <button type="button" className="danger" disabled={remove.isPending}
                          onClick={() => { if (confirm(`${s.orderNumber} silinsin mi?`)) remove.mutate(s.id); }}>
                          Sil
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {remove.error instanceof ApiError && <div role="alert" className="alert danger">{remove.error.message}</div>}
      </section>
    </>
  );
}
