import { Bar, BarChart, CartesianGrid, LabelList, Rectangle, Tooltip, XAxis, YAxis, type BarShapeProps } from 'recharts';
import { formatNumber } from '../../lib/format';

export interface BarDatum {
  name: string;
  value: number;
}

const BAR = '#1f5fa8';
const HIGHLIGHT = '#1f8a4c';

/**
 * Tek ölçülü dikey çubuk grafik. Sayıların kendisi tabloda; grafik büyüklük farkını
 * bir bakışta gösterir. Ekran okuyucu için başlık ve değerler ayrıca listelenir.
 *
 * `note`: grafiğin neyi kıyasladığı, tek cümle. `better`: kısa mı uzun çubuk mu iyi —
 * okuyan kişi yönü tahmin etmek zorunda kalmasın. `highlight`: öne çıkan çubuk (RouteWise).
 *
 * scale="sqrt": aynı grafikte binlerce ve birkaç onluk değer varsa (DFS %2.462, BFS %61)
 * küçük çubuk kaybolmasın diye. Log ölçek 0'ı (Dijkstra) çizemez; karekök çizer.
 */
export function BarMetricChart({ title, unit, data, scale = 'linear', note, better, highlight }: {
  title: string; unit: string; data: BarDatum[]; scale?: 'linear' | 'sqrt';
  note?: string; better?: 'lower' | 'higher'; highlight?: string;
}) {
  const label = (v: number) => `${formatNumber(Math.round(v * 100) / 100)} ${unit}`;
  const direction = better === 'lower' ? 'Kısa çubuk daha iyi.' : better === 'higher' ? 'Uzun çubuk daha iyi.' : null;
  return (
    <figure className="card" style={{ margin: 0 }} aria-label={title}>
      <figcaption>
        <b>{title}</b>{scale === 'sqrt' && <span className="muted"> · karekök ölçek</span>}
        {(note || direction) && <div className="muted chart-note">{[note, direction].filter(Boolean).join(' ')}</div>}
      </figcaption>
      <BarChart data={data} responsive style={{ width: '100%', height: 220 }} margin={{ top: 12, right: 8, bottom: 0, left: 0 }}>
        <CartesianGrid strokeDasharray="3 3" vertical={false} />
        <XAxis dataKey="name" tick={{ fontSize: 12 }} interval={0} />
        <YAxis width="auto" tick={{ fontSize: 12 }} scale={scale} domain={[0, 'auto']} />
        <Tooltip formatter={(v) => label(Number(v))} />
        <Bar dataKey="value" name={title} fill={BAR} radius={[4, 4, 0, 0]}
          shape={(p: BarShapeProps) => <Rectangle {...p} fill={(p.payload as BarDatum | undefined)?.name === highlight ? HIGHLIGHT : BAR} />}>
          <LabelList dataKey="value" position="top" fontSize={11} formatter={(v) => formatNumber(Math.round(Number(v) * 10) / 10)} />
        </Bar>
      </BarChart>
      <ul className="sr-only">
        {data.map((d) => <li key={d.name}>{d.name}: {label(d.value)}</li>)}
      </ul>
    </figure>
  );
}
