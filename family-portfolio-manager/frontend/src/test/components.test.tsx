import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Money, Pnl } from '../components/Money';
import { QualityChip } from '../components/QualityChip';

describe('money and gain/loss display', () => {
  it('uses Indian grouping and shows a dash, never ₹0, when a value is missing', () => {
    const { rerender } = render(<Money value={1234567.891} />);
    expect(screen.getByText('₹12,34,567.89')).toBeInTheDocument();
    rerender(<Money value={null} />);
    expect(screen.getByText('—')).toBeInTheDocument();
    expect(screen.queryByText('₹0.00')).not.toBeInTheDocument();
  });

  it('marks gains and losses with an arrow, a sign and a label, not colour alone', () => {
    const { rerender } = render(<Pnl value={2500} pct={1.07} />);
    expect(screen.getByLabelText('gain')).toHaveTextContent('+₹2,500.00 (+1.07%)');
    rerender(<Pnl value={-800} pct={-2.5} />);
    expect(screen.getByLabelText('loss')).toHaveTextContent('-₹800.00 (-2.50%)');
    rerender(<Pnl value={null} />);
    expect(screen.queryByLabelText(/gain|loss/)).not.toBeInTheDocument();
    expect(screen.getByText('—')).toBeInTheDocument();
  });
});

describe('price source and freshness', () => {
  it('labels every kind of price', () => {
    const { rerender } = render(<QualityChip quality="END_OF_DAY" date="2026-12-11" provider="NSE_BHAVCOPY" />);
    expect(screen.getByText('end of day')).toBeInTheDocument();
    rerender(<QualityChip quality="STALE" date="2026-11-01" provider="AMFI" />);
    expect(screen.getByText('stale')).toBeInTheDocument();
    rerender(<QualityChip quality="MANUAL" date="2026-12-11" provider="MANUAL" />);
    expect(screen.getByText('manual')).toBeInTheDocument();
    rerender(<QualityChip quality="MISSING" />);
    expect(screen.getByText('No price')).toBeInTheDocument();
  });
});
