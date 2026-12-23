import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { BreakNote, breakAfter, CloseDistance, StopWindow } from './StopWindow';

describe('StopWindow', () => {
  it('should render nothing without a window', () => {
    const { container } = render(<StopWindow stop={{ timeWindowStart: null, timeWindowEnd: null, windowOffsetMin: null }} />);
    expect(container).toBeEmptyDOMElement();
  });

  it('should mark an arrival inside the window as ok and outside as a warning', () => {
    render(<>
      <StopWindow stop={{ timeWindowStart: '12:00:00', timeWindowEnd: '15:00:00', windowOffsetMin: 0 }} />
      <StopWindow stop={{ timeWindowStart: '09:00', timeWindowEnd: '12:00', windowOffsetMin: -8 }} />
    </>);
    expect(screen.getByText('12:00–15:00')).toHaveClass('ok');
    expect(screen.getByText('09:00–12:00 · 8 dk erken')).toHaveClass('warn');
  });

  it('should place the break only after its stop and when it has a length', () => {
    expect(breakAfter({ breakAfterSeq: 3, breakDurationS: 1800 }, 3)).toBe(true);
    expect(breakAfter({ breakAfterSeq: 3, breakDurationS: 1800 }, 2)).toBe(false);
    expect(breakAfter({ breakAfterSeq: 3, breakDurationS: 0 }, 3)).toBe(false);
    expect(breakAfter({}, 1)).toBe(false);
    render(<BreakNote durationS={1800} />);
    expect(screen.getByText(/Mola · 30 dk/)).toBeInTheDocument();
  });
});

describe('CloseDistance', () => {
  it('should warn only when the stop was closed far from the address', () => {
    render(<>
      <CloseDistance stop={{ closedDistanceM: 333, closedFarFromAddress: true }} />
      <CloseDistance stop={{ closedDistanceM: 2450, closedFarFromAddress: true }} />
    </>);
    expect(screen.getByText('Adresten 333 m uzakta kapatıldı')).toHaveClass('warn');
    expect(screen.getByText('Adresten 2,5 km uzakta kapatıldı')).toBeInTheDocument();
  });

  it('should render nothing for a nearby or location-less close', () => {
    const { container } = render(<>
      <CloseDistance stop={{ closedDistanceM: 40, closedFarFromAddress: false }} />
      <CloseDistance stop={{ closedDistanceM: null, closedFarFromAddress: null }} />
      <CloseDistance stop={{}} />
    </>);
    expect(container).toBeEmptyDOMElement();
  });
});
