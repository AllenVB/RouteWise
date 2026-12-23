/** Kapanış anındaki konum: tek okuma, canlı izleme değil. Sunucu da aynı alanları bekler. */
export type CloseLocation = { lat: number; lon: number; accuracyM: number | null };

/** Cihazın konum vermesi için beklenecek en uzun süre; sonra durak konumsuz kapanır. */
export const POSITION_TIMEOUT_MS = 8000;
/** Bu kadar eski bir konum okuması yeterince taze (kurye kapıda bekliyor). */
const MAX_POSITION_AGE_MS = 30_000;

/**
 * Konumu bir kez okur. İzin yoksa, cihaz konum veremezse ya da süre dolarsa
 * null döner: konum isteğe bağlıdır, durak her durumda kapanmalı.
 *
 * Tarayıcının kendi `timeout`'u izin penceresi açıkken işlemez; o yüzden ayrıca
 * bir zamanlayıcı da süreyi sınırlar.
 */
export function currentPosition(timeoutMs = POSITION_TIMEOUT_MS): Promise<CloseLocation | null> {
  const geo = typeof navigator === 'undefined' ? undefined : navigator.geolocation;
  if (!geo) return Promise.resolve(null);
  return new Promise((resolve) => {
    let done = false;
    const finish = (value: CloseLocation | null) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      resolve(value);
    };
    const timer = setTimeout(() => finish(null), timeoutMs);
    try {
      geo.getCurrentPosition(
        (p) => finish({
          lat: p.coords.latitude,
          lon: p.coords.longitude,
          accuracyM: Number.isFinite(p.coords.accuracy) ? Math.round(p.coords.accuracy) : null,
        }),
        () => finish(null),
        { enableHighAccuracy: true, maximumAge: MAX_POSITION_AGE_MS, timeout: timeoutMs },
      );
    } catch {
      finish(null);
    }
  });
}
