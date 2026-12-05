-- ADR-0049 F2: aprobación de los 9 conceptos "en uso" del glosario v0.1 (FT-03).
-- Firmados por el PO (Aristeo Ortiz) el 2026-12-03. Los 6 conceptos en borrador siguen en DRAFT.
-- Textos sin cambios respecto a V2026_12_03_01: solo cambia el estado y la versión del concepto.
UPDATE terminology.concept
   SET status = 'APPROVED',
       concept_version = '1.0.0'
 WHERE id IN (
       'fin.portfolio',
       'fin.invested.cumulative',
       'fin.costBasis.open',
       'fin.method.averageCost',
       'fin.pnl.unrealized',
       'fin.pnl.realized',
       'fin.pnl.allTime',
       'fin.income.dividendsNet',
       'fin.return.total')
   AND status = 'DRAFT';

INSERT INTO terminology.bundle_release (version, released_at, changelog) VALUES
('1.1.0', TIMESTAMPTZ '2026-12-03 12:00:00+00',
 'Aprobados por el PO (FT-03, firma 2026-12-03): fin.portfolio, fin.invested.cumulative, '
 || 'fin.costBasis.open, fin.method.averageCost, fin.pnl.unrealized, fin.pnl.realized, '
 || 'fin.pnl.allTime, fin.income.dividendsNet, fin.return.total. Siguen en borrador: '
 || 'fin.cryptoWallet, fin.method.fifo, fin.income.stakingReward, fin.shares, '
 || 'fin.corporateAction.split, fin.fixedIncome.government.');
