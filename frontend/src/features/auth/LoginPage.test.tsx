import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { authStore } from '../../lib/authStore';
import { renderAt } from '../../test/render';
import { apiError, server } from '../../test/server';
import { LoginPage } from './LoginPage';

function renderLogin(url = '/giris') {
  return renderAt('/giris', <LoginPage />, [
    { path: '/firma/siparisler', text: 'firma ana sayfası' },
    { path: '/alici/kargolar', text: 'alıcı ana sayfası' },
  ], url);
}

async function fill(email: string, password: string) {
  const user = userEvent.setup();
  if (email) await user.type(await screen.findByLabelText('E-posta'), email);
  if (password) await user.type(screen.getByLabelText('Parola'), password);
  await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
}

describe('LoginPage', () => {
  // Varsayılan: sunucu şifresiz girişe izin vermiyor (gerçek kurulum) — form görünür.
  beforeEach(() => {
    server.use(http.post('/api/v1/auth/demo', () =>
      HttpResponse.json(apiError('NOT_FOUND', 'Demo girişi bulunamadı.'), { status: 404 })));
  });

  it('should open straight into the company account when the server allows the demo login', async () => {
    server.use(http.post('/api/v1/auth/demo', () => HttpResponse.json({
      accessToken: 'a', refreshToken: 'r', expiresInSeconds: 900, role: 'COMPANY', displayName: 'Firma',
    })));
    renderLogin();

    expect(await screen.findByText('firma ana sayfası')).toBeInTheDocument();
    expect(screen.queryByLabelText('Parola')).not.toBeInTheDocument();
    expect(authStore.get()).toMatchObject({ role: 'COMPANY' });
  });

  it('should show the form without trying the demo login after a sign-out', async () => {
    let tried = false;
    server.use(http.post('/api/v1/auth/demo', () => { tried = true; return HttpResponse.json({}); }));
    renderLogin('/giris?hesap');

    expect(await screen.findByLabelText('Parola')).toBeInTheDocument();
    expect(tried).toBe(false);
  });

  it('should keep the form after a sign-out even when the page reloads without ?hesap', async () => {
    let tried = false;
    server.use(
      http.post('/api/v1/auth/demo', () => { tried = true; return HttpResponse.json({}); }),
      http.post('/api/v1/auth/login', () => HttpResponse.json({
        accessToken: 'a', refreshToken: 'r', expiresInSeconds: 900, role: 'COMPANY', displayName: 'Firma',
      })),
    );
    authStore.signOut({ manual: true });
    renderLogin('/giris');

    expect(await screen.findByLabelText('Parola')).toBeInTheDocument();
    expect(tried).toBe(false);

    await fill('firma@ornek.com', 'parola');

    expect(await screen.findByText('firma ana sayfası')).toBeInTheDocument();
    expect(authStore.wantsManualLogin()).toBe(false);
  });

  it('should let an expired session reopen through the demo login', () => {
    authStore.signOut({ manual: true });
    authStore.signOut();

    expect(authStore.wantsManualLogin()).toBe(false);
  });

  it('should sign in and route each role to its own home', async () => {
    server.use(http.post('/api/v1/auth/login', () => HttpResponse.json({
      accessToken: 'a', refreshToken: 'r', expiresInSeconds: 900, role: 'RECIPIENT', displayName: 'Elif Demir',
    })));
    renderLogin();

    await fill('alici@ornek.com', 'parola');

    expect(await screen.findByText('alıcı ana sayfası')).toBeInTheDocument();
    expect(authStore.get()).toMatchObject({ role: 'RECIPIENT', displayName: 'Elif Demir' });
  });

  it('should show validation errors without calling the server', async () => {
    // Tanımsız uç çağrılırsa MSW testi düşürür (onUnhandledRequest: error).
    renderLogin();

    await fill('gecersiz', '');

    expect(await screen.findByText('Geçerli bir e-posta gir.')).toBeInTheDocument();
    expect(screen.getByText('Parola gerekli.')).toBeInTheDocument();
  });

  it('should show the server message when credentials are wrong', async () => {
    server.use(http.post('/api/v1/auth/login', () =>
      HttpResponse.json(apiError('UNAUTHENTICATED', 'E-posta veya parola hatalı.'), { status: 401 })));
    renderLogin();

    await fill('firma@ornek.com', 'yanlis');

    expect(await screen.findByRole('alert')).toHaveTextContent('E-posta veya parola hatalı.');
    expect(authStore.get()).toBeNull();
  });
});
