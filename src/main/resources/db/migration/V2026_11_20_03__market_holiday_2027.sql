-- ADR-0040 F4: festivos 2027 de NYSE y BMV, y una corrección de 2026.
-- ON CONFLICT: si el sincronizador ya insertó alguna fecha, no falla.

-- NYSE/NASDAQ 2027: 10 cierres totales + 1 cierre anticipado (13:00 ET).
-- Ene–Sep confirmados con Massive /v1/marketstatus/upcoming el 2026-11-20; el resto por regla:
-- Juneteenth (sábado 19) se observa el viernes 18, Independence Day (domingo 4) el lunes 5 y
-- Navidad (sábado 25) el viernes 24.
INSERT INTO market_holiday (market, holiday_date, name, early_close) VALUES
    ('US_EQUITY', '2027-01-01', 'New Year''s Day', NULL),
    ('US_EQUITY', '2027-01-18', 'Martin Luther King, Jr. Day', NULL),
    ('US_EQUITY', '2027-02-15', 'Washington''s Birthday', NULL),
    ('US_EQUITY', '2027-03-26', 'Good Friday', NULL),
    ('US_EQUITY', '2027-05-31', 'Memorial Day', NULL),
    ('US_EQUITY', '2027-06-18', 'Juneteenth (observed)', NULL),
    ('US_EQUITY', '2027-07-05', 'Independence Day (observed)', NULL),
    ('US_EQUITY', '2027-09-06', 'Labor Day', NULL),
    ('US_EQUITY', '2027-11-25', 'Thanksgiving Day', NULL),
    ('US_EQUITY', '2027-12-24', 'Christmas Day (observed)', NULL),
    ('US_EQUITY', '2027-11-26', 'Day After Thanksgiving', '13:00')
ON CONFLICT (market, holiday_date) DO NOTHING;

-- BMV/SIC: la BMV opera en días hábiles bancarios (calendario de la CNBV), que incluye el 2 de
-- noviembre y el 12 de diciembre. El seed de 2026 omitió el lunes 2026-11-02: Banxico no publicó
-- FIX ese día y la BMV no operó (verificado con EODHD, AMXB.MX).
INSERT INTO market_holiday (market, holiday_date, name, early_close) VALUES
    ('MX_BMV', '2026-11-02', 'Dia de Muertos', NULL)
ON CONFLICT (market, holiday_date) DO NOTHING;

-- BMV/SIC 2027: 8 cierres entre semana. El 1 de mayo (sábado), el 12 de diciembre (domingo) y el 25
-- de diciembre (sábado) caen en fin de semana y no se recorren.
INSERT INTO market_holiday (market, holiday_date, name, early_close) VALUES
    ('MX_BMV', '2027-01-01', 'Ano Nuevo', NULL),
    ('MX_BMV', '2027-02-01', 'Dia de la Constitucion', NULL),
    ('MX_BMV', '2027-03-15', 'Natalicio de Benito Juarez', NULL),
    ('MX_BMV', '2027-03-25', 'Jueves Santo', NULL),
    ('MX_BMV', '2027-03-26', 'Viernes Santo', NULL),
    ('MX_BMV', '2027-09-16', 'Dia de la Independencia', NULL),
    ('MX_BMV', '2027-11-02', 'Dia de Muertos', NULL),
    ('MX_BMV', '2027-11-15', 'Dia de la Revolucion', NULL)
ON CONFLICT (market, holiday_date) DO NOTHING;
