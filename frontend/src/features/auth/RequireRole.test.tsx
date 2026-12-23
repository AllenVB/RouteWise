import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { describe, expect, it } from 'vitest';
import { AppShell } from '../../components/layout/AppShell';
import { authStore } from '../../lib/authStore';
import { createQueryClient } from '../../lib/queryClient';
import { ApiError } from '../../lib/apiClient';
import { signedInAs } from '../../test/render';
import { server } from '../../test/server';
import type { Role } from '../../types/api';
import { homeOf } from './homeOf';
import { LoginPage } from './LoginPage';
import { RequireRole } from './RequireRole';

/** Üç rolün ana sayfası ve korumalı bir firma ekranı; nereye düşüldüğü metinden okunur. */
function renderGuarded(url: string) {
  const router = createMemoryRouter([
    { path: '/giris', element: <p>giriş ekranı</p> },
    { path: '/firma/kargolar', element: <RequireRole role="COMPANY"><p>firma ekranı</p></RequireRole> },
    { path: '/alici/kargolar', element: <p>alıcı ekranı</p> },
    { path: '/kurye', element: <p>kurye ekranı</p> },
  ], { initialEntries: [url] });
  render(<RouterProvider router={router} />);
}

describe('RequireRole', () => {
  it('should send a visitor without a session to the login screen', () => {
    renderGuarded('/firma/kargolar');
    expect(screen.getByText('giriş ekranı')).toBeInTheDocument();
  });

  it.each([
    ['RECIPIENT', 'alıcı ekranı'],
    ['COURIER', 'kurye ekranı'],
  ] as const)('should send a %s to their own home instead of the company screen', (role, home) => {
    signedInAs(role);
    renderGuarded('/firma/kargolar');
    expect(screen.getByText(home)).toBeInTheDocument();
    expect(screen.queryByText('firma ekranı')).not.toBeInTheDocument();
  });

  it('should show the screen to the right role', () => {
    signedInAs('COMPANY');
    renderGuarded('/firma/kargolar');
    expect(screen.getByText('firma ekranı')).toBeInTheDocument();
  });

  it.each([
    ['COMPANY', '/firma/siparisler'],
    ['RECIPIENT', '/alici/kargolar'],
    ['COURIER', '/kurye'],
  ] as [Role, string][])('should know the home of %s', (role, path) => {
    expect(homeOf(role)).toBe(path);
  });
});

describe('AppShell', () => {
  function renderShell() {
    const client = new QueryClient();
    client.setQueryData(['eski'], 'önceki oturumun verisi');
    const router = createMemoryRouter([
      { path: '/giris', element: <p>giriş ekranı</p> },
      {
        path: '/firma',
        element: <AppShell nav={[{ to: '/firma/kargolar', label: 'Kargolar' }, { to: '/firma/raporlar', label: 'Raporlar' }]} />,
        children: [{ path: 'kargolar', element: <p>kargo listesi</p> }],
      },
    ], { initialEntries: ['/firma/kargolar'] });
    render(<QueryClientProvider client={client}><RouterProvider router={router} /></QueryClientProvider>);
    return client;
  }

  it('should show the menu, the user and the page', () => {
    signedInAs('COMPANY');
    renderShell();

    const menu = screen.getByRole('navigation', { name: 'Ana menü' });
    expect(menu).toHaveTextContent('KargolarRaporlar');
    expect(screen.getByRole('link', { name: 'Kargolar' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByText('Test')).toBeInTheDocument();
    expect(screen.getByText('kargo listesi')).toBeInTheDocument();
  });

  it('should revoke the refresh token, clear cached data and go to login on sign out', async () => {
    signedInAs('COMPANY');
    let revoked: unknown;
    server.use(http.post('/api/v1/auth/logout', async ({ request }) => {
      revoked = await request.json();
      return new HttpResponse(null, { status: 204 });
    }));
    const user = userEvent.setup();
    const client = renderShell();

    await user.click(screen.getByRole('button', { name: 'Çıkış' }));

    expect(await screen.findByText('giriş ekranı')).toBeInTheDocument();
    expect(revoked).toEqual({ refreshToken: 'yenile' });
    expect(authStore.get()).toBeNull();
    expect(client.getQueryData(['eski'])).toBeUndefined();
  });

  it('should still sign out locally when the server cannot be reached', async () => {
    signedInAs('COMPANY');
    server.use(http.post('/api/v1/auth/logout', () => HttpResponse.error()));
    const user = userEvent.setup();
    renderShell();

    await user.click(screen.getByRole('button', { name: 'Çıkış' }));

    expect(await screen.findByText('giriş ekranı')).toBeInTheDocument();
    expect(authStore.get()).toBeNull();
  });
});

describe('sign out with the demo login on', () => {
  /** Gerçek yapı: korumalı kabuk ve gerçek giriş ekranı; sunucu şifresiz girişe izin veriyor. */
  function renderApp() {
    const router = createMemoryRouter([
      { path: '/giris', element: <LoginPage /> },
      {
        path: '/firma',
        element: <RequireRole role="COMPANY"><AppShell nav={[{ to: '/firma/kargolar', label: 'Kargolar' }]} /></RequireRole>,
        children: [{ path: 'kargolar', element: <p>kargo listesi</p> }],
      },
    ], { initialEntries: ['/firma/kargolar'] });
    render(<QueryClientProvider client={new QueryClient()}><RouterProvider router={router} /></QueryClientProvider>);
  }

  it('should show the login form instead of signing straight back in', async () => {
    signedInAs('COMPANY');
    let demoCalls = 0;
    server.use(
      http.post('/api/v1/auth/logout', () => new HttpResponse(null, { status: 204 })),
      http.post('/api/v1/auth/demo', () => {
        demoCalls++;
        return HttpResponse.json({ accessToken: 'a', refreshToken: 'r', expiresInSeconds: 900, role: 'COMPANY', displayName: 'Firma' });
      }),
    );
    renderApp();

    await userEvent.setup().click(screen.getByRole('button', { name: 'Çıkış' }));

    expect(await screen.findByLabelText('Parola')).toBeInTheDocument();
    await new Promise((r) => setTimeout(r, 50));
    expect(screen.queryByText('kargo listesi')).not.toBeInTheDocument();
    expect(authStore.get()).toBeNull();
    expect(demoCalls).toBe(0);
  });
});

describe('createQueryClient retry rule', () => {
  const retry = createQueryClient().getDefaultOptions().queries?.retry as (n: number, e: unknown) => boolean;

  it('should not retry a client error — a retry cannot fix it', () => {
    expect(retry(0, new ApiError(404, 'NOT_FOUND', 'yok'))).toBe(false);
    expect(retry(0, new ApiError(403, 'FORBIDDEN', 'yasak'))).toBe(false);
  });

  it('should retry network and server errors twice', () => {
    expect(retry(0, new ApiError(502, 'OPTIMIZER_UNAVAILABLE', 'kapalı'))).toBe(true);
    expect(retry(1, new TypeError('Failed to fetch'))).toBe(true);
    expect(retry(2, new ApiError(503, 'X', 'y'))).toBe(false);
  });
});
