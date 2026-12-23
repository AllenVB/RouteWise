import { afterEach, describe, expect, it, vi } from 'vitest';
import { currentPosition } from './position';

type Success = (p: { coords: { latitude: number; longitude: number; accuracy: number } }) => void;

function stubGeolocation(impl: (ok: Success, fail: () => void) => void) {
  vi.stubGlobal('navigator', { ...navigator, geolocation: { getCurrentPosition: vi.fn(impl) } });
}

describe('currentPosition', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it('should resolve null when the device has no geolocation', async () => {
    vi.stubGlobal('navigator', { ...navigator, geolocation: undefined });

    await expect(currentPosition()).resolves.toBeNull();
  });

  it('should return the reading with rounded accuracy', async () => {
    stubGeolocation((ok) => ok({ coords: { latitude: 40.351, longitude: 27.97, accuracy: 12.6 } }));

    await expect(currentPosition()).resolves.toEqual({ lat: 40.351, lon: 27.97, accuracyM: 13 });
  });

  it('should drop an unusable accuracy but keep the point', async () => {
    stubGeolocation((ok) => ok({ coords: { latitude: 40.35, longitude: 27.97, accuracy: Number.NaN } }));

    await expect(currentPosition()).resolves.toEqual({ lat: 40.35, lon: 27.97, accuracyM: null });
  });

  it('should resolve null when permission is denied', async () => {
    stubGeolocation((_ok, fail) => fail());

    await expect(currentPosition()).resolves.toBeNull();
  });

  it('should give up after the timeout when the browser never answers', async () => {
    vi.useFakeTimers();
    stubGeolocation(() => undefined);

    const pending = currentPosition(5000);
    await vi.advanceTimersByTimeAsync(5000);

    await expect(pending).resolves.toBeNull();
  });

  it('should resolve null when the browser throws', async () => {
    stubGeolocation(() => { throw new Error('insecure origin'); });

    await expect(currentPosition()).resolves.toBeNull();
  });
});
