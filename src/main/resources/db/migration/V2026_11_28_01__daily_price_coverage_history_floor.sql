-- ADR-0034 D6 rev. 3: la cobertura ya no da por consultado lo que la cadena no alcanzó.
-- history_floor: fecha antes de la cual ningún proveedor tiene datos (todos respondieron).
-- head_checked_at: cuándo se preguntó por última vez el tramo anterior a covered_from.
ALTER TABLE daily_price_coverage
    ADD COLUMN history_floor   DATE,
    ADD COLUMN head_checked_at TIMESTAMPTZ;

-- Coberturas marcadas con la regla anterior: covered_from era el inicio pedido aunque la primera
-- barra llegara mucho después (plan con menos historia). Se recortan a la primera barra para que
-- ese tramo se vuelva a pedir una vez con la cadena completa. Siete días cubren un inicio en fin
-- de semana o en una racha de festivos.
UPDATE daily_price_coverage c
SET covered_from = b.first_bar,
    updated_at   = now(),
    version      = c.version + 1
FROM (SELECT market, symbol, MIN(bar_date) AS first_bar
      FROM daily_price_bar
      GROUP BY market, symbol) b
WHERE b.market = c.market
  AND b.symbol = c.symbol
  AND b.first_bar > c.covered_from + 7;
