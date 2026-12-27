import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { renderAt } from '../../test/render';
import { AlgorithmPage } from './AlgorithmPage';

describe('AlgorithmPage', () => {
  it('should explain the pipeline, the rivals, the automatic strategy and depot routing', () => {
    renderAt('/firma/algoritma', <AlgorithmPage />);

    expect(screen.getByRole('heading', { name: 'Algoritma mantığı' })).toBeInTheDocument();
    const rivals = screen.getByRole('table', { name: 'Karşılaştırılan yöntemler' });
    for (const name of ['Rastgele rota (geliş sırası)', 'En yakın komşu', 'Clarke-Wright', 'RouteWise']) {
      expect(within(rivals).getByText(name)).toBeInTheDocument();
    }
    expect(within(screen.getByRole('table', { name: 'Hamleler' })).getAllByRole('row')).toHaveLength(7);
    expect(screen.getByRole('region', { name: 'Otomatik strateji' })).toHaveTextContent('10\'dan fazla kargo → en hızlı');
    expect(screen.getByRole('region', { name: 'Depo yönlendirme' })).toHaveTextContent('yeri olan');
    const exact = screen.getByRole('region', { name: 'Kesin yöntemler ve laboratuvar' });
    expect(exact).toHaveTextContent('Held-Karp');
    expect(within(exact).getByRole('link', { name: 'Algoritma laboratuvarına git →' })).toHaveAttribute('href', '/firma/laboratuvar');
  });
});
