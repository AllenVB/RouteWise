import type { StopDetail } from '../../types/api';

/** Yol tarifi uygulamada açılır; başlangıç kuryenin o anki konumu (uygulama kendisi bulur). */
export function googleMapsUrl(lat: number, lon: number): string {
  return `https://www.google.com/maps/dir/?api=1&destination=${lat},${lon}&travelmode=driving`;
}

export function yandexMapsUrl(lat: number, lon: number): string {
  return `https://yandex.com.tr/harita/?rtext=~${lat},${lon}&rtt=auto`;
}

/**
 * Kuryenin durağa tek dokunuşla gitmesi ya da alıcıyı araması. Koordinatı olmayan
 * durakta yol tarifi yok (adres metniyle arama yanlış yere götürebilir).
 */
export function StopContact({ stop, compact = false }: {
  stop: Pick<StopDetail, 'lat' | 'lon' | 'recipientPhone'>;
  compact?: boolean;
}) {
  const { lat, lon } = stop;
  const point = lat != null && lon != null ? { lat, lon } : null;
  if (!point && !stop.recipientPhone) return null;
  return (
    <div className="row" style={{ flexWrap: 'wrap', gap: 8 }}>
      {point && (
        <>
          <a className="button" href={googleMapsUrl(point.lat, point.lon)} target="_blank" rel="noopener noreferrer">
            Google Haritalar'da aç
          </a>
          <a className="button" href={yandexMapsUrl(point.lat, point.lon)} target="_blank" rel="noopener noreferrer">
            Yandex'te aç
          </a>
        </>
      )}
      {stop.recipientPhone && (
        <a href={`tel:${stop.recipientPhone}`} className="button">
          {compact ? 'Alıcıyı ara' : `Alıcıyı ara · ${stop.recipientPhone}`}
        </a>
      )}
    </div>
  );
}
