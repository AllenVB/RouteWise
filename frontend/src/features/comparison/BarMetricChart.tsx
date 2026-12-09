import { Bar, BarChart, CartesianGrid, LabelList, Tooltip, XAxis, YAxis } from 'recharts';
import { formatNumber } from '../../lib/format';

export interface BarDatum {
  name: string;
  value: number;
}

/**
 * Tek ölçülü dikey çubuk grafik. Sayıların kendisi tabloda; grafik büyüklük farkını
 * bir bakışta gösterir. Ekran okuyucu için başlık ve değerler ayrıca listelenir.
 *
 * scale="sqrt": aynı grafikte binlerce ve birkaç onluk değer varsa (DFS %2.462, BFS %61)
 * küçük çubuk kaybolmasın diye. Log ölçek 0'ı (Dijkstra) çizemez; karekök çizer.
 */
export function BarMetricChart({ title, unit, data, scale = 'linear' }: {
  title: string; unit: string; data: BarDatum[]; scale?: 'linear' | 'sqrt';
}) {
  const label = (v: number) => `${formatNumber(Math.round(v * 100) / 100)} ${unit}`;
  return (
    <figure className="card" style={{ margin: 0 }} aria-label={title}>
      <figcaption><b>{title}</b>{scale === 'sqrt' && <span className="muted"> · karekök ölçek</span>}</figcaption>
      <BarChart data={data} responsive style={{ width: '100%', height: 220 }} margin={{ top: 12, right: 8, bottom: 0, left: 0 }}>
        <CartesianGrid strokeDasharray="3 3" vertical={false} />
        <XAxis dataKey="name" tick={{ fontSize: 12 }} interval={0} />
        <YAxis width="auto" tick={{ fontSize: 12 }} scale={scale} domain={[0, 'auto']} />
        <Tooltip formatter={(v) => label(Number(v))} />
        <Bar dataKey="value" name={title} fill="#1f5fa8" radius={[4, 4, 0, 0]}>
          <LabelList dataKey="value" position="top" fontSize={11} formatter={(v) => formatNumber(Math.round(Number(v) * 10) / 10)} />
        </Bar>
      </BarChart>
      <ul className="sr-only">
        {data.map((d) => <li key={d.name}>{d.name}: {label(d.value)}</li>)}
      </ul>
    </figure>
  );
}
