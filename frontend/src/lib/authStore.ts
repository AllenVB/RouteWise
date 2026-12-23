import { useSyncExternalStore } from 'react';
import type { Role, TokenResponse } from '../types/api';

/**
 * Oturum durumu — küçük bir dış depo; React dışından (API istemcisi) da okunur.
 *
 * Tokenlar localStorage'da tutulur ki sayfa yenilenince oturum düşmesin. Bedeli:
 * XSS olursa token okunabilir. Uygulama üçüncü taraf betik yüklemediği ve
 * kullanıcı girdisini HTML olarak basmadığı için bu kapsamda kabul edildi.
 * Rol yalnızca arayüzü yönlendirmek içindir; yetki her istekte sunucuda denetlenir.
 */

export interface Session {
  accessToken: string;
  refreshToken: string;
  role: Role;
  displayName: string;
}

const KEY = 'routewise.session';
/**
 * Kullanıcı kendisi çıkış yaptı: giriş ekranı demo girişini denemez, formu gösterir.
 * Sekme ömrünce (sessionStorage) tutulur ki sayfa yenilenince de form kalsın.
 */
const MANUAL_KEY = 'routewise.manualLogin';
const listeners = new Set<() => void>();
let current: Session | null = read();
let manualLogin = readManual();

function read(): Session | null {
  try {
    const raw = localStorage.getItem(KEY);
    return raw ? (JSON.parse(raw) as Session) : null;
  } catch {
    return null;   // erişilemeyen depolama (gizli pencere) oturumsuz başlamak demektir
  }
}

function readManual(): boolean {
  try {
    return sessionStorage.getItem(MANUAL_KEY) === '1';
  } catch {
    return false;
  }
}

function setManual(value: boolean) {
  manualLogin = value;
  try {
    if (value) sessionStorage.setItem(MANUAL_KEY, '1');
    else sessionStorage.removeItem(MANUAL_KEY);
  } catch {
    // Depolama yoksa bellekteki değer bu sekme için yeter.
  }
}

function write(next: Session | null) {
  current = next;
  try {
    if (next) localStorage.setItem(KEY, JSON.stringify(next));
    else localStorage.removeItem(KEY);
  } catch {
    // Kalıcılık yoksa oturum bu sekmenin ömrüyle sınırlıdır; bellekteki değer geçerli.
  }
  listeners.forEach((l) => l());
}

export const authStore = {
  get: (): Session | null => current,
  signIn: (t: TokenResponse) => {
    setManual(false);
    write({ accessToken: t.accessToken, refreshToken: t.refreshToken, role: t.role, displayName: t.displayName });
  },
  /**
   * @param manual kullanıcı "Çıkış"a bastı. Bayrak oturum silinmeden ÖNCE yazılır:
   * oturumun düşmesiyle korumalı sayfa hemen giriş ekranına yönlendirir ve o ekran
   * demo girişini denemeden önce bayrağı görmeli. Süresi dolan oturum (manual=false)
   * demo kurulumunda kendiliğinden yeniden açılabilir.
   */
  signOut: (opts: { manual?: boolean } = {}) => {
    setManual(opts.manual ?? false);
    write(null);
  },
  /** Kullanıcı kendisi çıktıysa giriş ekranı formu gösterir, demo girişini denemez. */
  wantsManualLogin: (): boolean => manualLogin,
  subscribe(listener: () => void) {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
};

export function useSession(): Session | null {
  return useSyncExternalStore(authStore.subscribe, authStore.get, authStore.get);
}
