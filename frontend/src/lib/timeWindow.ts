/**
 * Esnek teslimat saati aralığı. Sunucu saatleri "HH:mm" ya da "HH:mm:ss" yazar;
 * ekranda her zaman "HH:mm" gösterilir ve gönderilir.
 *
 * Aralık bir sözdür, garanti değil: optimizasyon dışında varmanın bedelini TL/saat
 * ceza olarak tartar ve rotayı buna göre kurar.
 */
export interface Window { start: string; end: string }

export const WINDOW_PRESETS = [
  { id: 'ANY', label: 'Fark etmez', window: null },
  { id: 'MORNING', label: 'Sabah 09–12', window: { start: '09:00', end: '12:00' } },
  { id: 'NOON', label: 'Öğle 12–15', window: { start: '12:00', end: '15:00' } },
  { id: 'EVENING', label: 'Akşam 15–18', window: { start: '15:00', end: '18:00' } },
] as const satisfies readonly { id: string; label: string; window: Window | null }[];

export type PresetId = (typeof WINDOW_PRESETS)[number]['id'];

const hhmm = (t: string) => t.slice(0, 5);

/** Hazır seçeneklerden biriyse onun kimliği; aralık yoksa ANY, başka bir aralıksa null. */
export function presetOf(start: string | null | undefined, end: string | null | undefined): PresetId | null {
  if (!start || !end) return 'ANY';
  const p = WINDOW_PRESETS.find((x) => x.window && x.window.start === hhmm(start) && x.window.end === hhmm(end));
  return p?.id ?? null;
}

export function windowOfPreset(id: PresetId): Window | null {
  return WINDOW_PRESETS.find((p) => p.id === id)?.window ?? null;
}

/** Dolu aralıklara denk gelen hazır seçenekler. */
export function fullPresets(slots: readonly { start: string; end: string; full: boolean }[] | undefined): Set<PresetId> {
  const out = new Set<PresetId>();
  for (const s of slots ?? []) {
    if (!s.full) continue;
    const id = presetOf(s.start, s.end);
    if (id && id !== 'ANY') out.add(id);
  }
  return out;
}

/** "09:00–12:00"; aralık yoksa null. */
export function windowLabel(start: string | null | undefined, end: string | null | undefined): string | null {
  return start && end ? `${hhmm(start)}–${hhmm(end)}` : null;
}

/** Planlanan varışın aralığa göre yeri, kullanıcıya. 0 = aralık içinde. */
export function windowOffsetText(min: number): string {
  if (min === 0) return 'aralıkta';
  return min < 0 ? `${-min} dk erken` : `${min} dk geç`;
}
