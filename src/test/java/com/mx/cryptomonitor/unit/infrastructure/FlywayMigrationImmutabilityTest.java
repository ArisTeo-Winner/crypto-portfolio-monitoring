package com.mx.cryptomonitor.unit.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;

/**
 * Verifica que los archivos de migración Flyway ya aplicados no han sido modificados.
 *
 * <p>Flyway rechaza en arranque cualquier migración cuyo checksum difiera del almacenado en
 * flyway_schema_history. Este test detecta modificaciones antes de llegar a Docker, comparando el
 * CRC32 actual de cada archivo contra valores de referencia fijos.
 *
 * <p><b>Regla:</b> nunca modificar una entrada existente. Si se necesita corregir una migración ya
 * aplicada, crear una nueva migración de corrección.
 *
 * <p><b>Al agregar una nueva migración:</b> ejecutar {@code PrintMigrationChecksums} para obtener
 * el checksum y añadirlo al mapa EXPECTED_CHECKSUMS.
 */
class FlywayMigrationImmutabilityTest {

  /**
   * Checksums CRC32 de referencia por archivo de migración.
   *
   * <p>Valores calculados con {@link PrintMigrationChecksums} sobre el contenido normalizado a LF —
   * algoritmo idéntico al que usa Flyway internamente. Estos valores son inmutables una vez
   * registrados.
   */
  private static final Map<String, Long> EXPECTED_CHECKSUMS =
      Map.ofEntries(
          Map.entry("V1__baseline_schema.sql", 950141308L),
          Map.entry("V2__converge_existing_schema.sql", 3851596011L),
          Map.entry("V3__add_transaction_idempotency_keys.sql", 3020362484L),
          Map.entry("V2026_02_18_01__update_audit_log_events.sql", 1786701587L),
          Map.entry("V2026_04_25_01__backfill_user_timestamps.sql", 1702085796L),
          Map.entry("V2026_05_07_01__add_transaction_realized_pnl.sql", 1136446865L),
          Map.entry("V2026_05_21_01__increase_transaction_precision.sql", 1574739165L),
          Map.entry("V2026_05_26_01__increase_refresh_token_length.sql", 1348383442L),
          Map.entry("V2026_05_29_01__transaction_date_to_timestamptz.sql", 2571599070L),
          Map.entry("V2026_05_30_01__add_user_preferences.sql", 3972633310L),
          Map.entry("V2026_06_01_01__drop_refresh_tokens_table_and_column.sql", 191602315L),
          Map.entry("V2026_06_10_01__add_transaction_fields_and_dividend_detail.sql", 3346267960L),
          Map.entry("V2026_06_10_02__rename_asset_type_values.sql", 2997432758L),
          Map.entry("V2026_06_14_01__transaction_fields_and_dividend.sql", 3948000389L),
          Map.entry("V2026_06_14_02__rename_asset_type_values.sql", 3233817003L),
          Map.entry("V2026_06_14_03__asset_catalog.sql", 1942754340L),
          Map.entry("V2026_06_14_04__seed_asset_catalog.sql", 4139646851L),
          Map.entry("V2026_06_14_05__databursatil_market_data.sql", 2906847268L),
          Map.entry("V2026_06_14_06__migrate_legacy_futures_asset_type.sql", 3435136547L),
          Map.entry("V2026_06_14_07__dividend_detail_unique_transaction.sql", 2800148474L),
          Map.entry("V2026_06_14_08__populate_equity_logos.sql", 1436031483L),
          Map.entry("V2026_07_23_01__banxico_cetes_rates.sql", 1869022734L),
          Map.entry("V2026_07_24_01__reset_stock_logos_for_finnhub.sql", 1707031515L),
          Map.entry("V2026_07_26_01__populate_stock_and_crypto_logos.sql", 764997726L),
          Map.entry("V2026_08_12_01__create_statement_import_job.sql", 833575301L),
          Map.entry("V2026_08_12_02__add_statement_import_job_retry.sql", 1263541663L),
          Map.entry("V2026_08_18_01__add_transaction_friction_breakdown.sql", 1396543531L),
          Map.entry("V2026_08_24_01__add_transaction_import_source.sql", 3313832344L),
          Map.entry("V2026_09_13_01__asset_catalog_logo_status.sql", 3856886733L),
          Map.entry("V2026_09_20_01__asset_catalog_name_nullable_and_backfill.sql", 3793073697L),
          Map.entry("V2026_09_25_01__fx_rate_daily.sql", 2640743202L),
          Map.entry("V2026_10_03_01__stock_split.sql", 3214996392L),
          Map.entry("V2026_10_07_01__market_holiday.sql", 3327411286L),
          Map.entry("V2026_10_12_01__transaction_operation_walltime_zone.sql", 3992503742L),
          Map.entry("V2026_10_14_01__backfill_operation_binomial.sql", 4112809776L),
          Map.entry("V2026_10_19_01__asset_catalog_security_identity.sql", 2604753635L),
          Map.entry("V2026_10_19_02__corporate_action.sql", 524626599L),
          Map.entry("V2026_10_19_03__dividend_action_detail.sql", 2601937320L),
          Map.entry("V2026_10_21_01__asset_catalog_succession.sql", 1618023530L),
          Map.entry("V2026_10_21_02__split_action_detail.sql", 2152190227L),
          Map.entry("V2026_10_21_03__merger_action_detail.sql", 2046690790L),
          Map.entry("V2026_10_21_04__tender_offer_action_detail.sql", 1469719715L),
          Map.entry("V2026_10_21_05__bankruptcy_action_detail.sql", 1124723639L),
          Map.entry("V2026_10_21_06__spinoff_action_detail.sql", 1107080724L),
          Map.entry("V2026_11_06_01__asset_dividend_status.sql", 4240357487L),
          Map.entry("V2026_11_07_01__dividend_sync_job.sql", 3901285697L),
          Map.entry("V2026_11_07_02__dividend_detail_amount_per_share.sql", 3743077776L),
          Map.entry("V2026_11_08_01__dividend_detail_origin.sql", 3862862752L),
          Map.entry("V2026_11_19_01__modulith_event_publication.sql", 2992227605L),
          Map.entry("V2026_11_20_01__asset_catalog_delisted_on.sql", 3956371310L),
          Map.entry("V2026_11_20_02__listing_identity.sql", 2030765981L),
          Map.entry("V2026_11_20_03__market_holiday_2027.sql", 3391144347L),
          Map.entry("V2026_11_21_01__portfolio_entry_position_currency.sql", 2221964709L),
          Map.entry("V2026_11_22_01__daily_price_store.sql", 4071321168L),
          Map.entry("V2026_11_26_01__market_holiday_observation.sql", 3985233988L),
          Map.entry("V2026_11_26_02__market_calendar_publication.sql", 2596515989L),
          Map.entry("V2026_11_28_01__daily_price_coverage_history_floor.sql", 3941347019L),
          Map.entry("V2026_11_29_01__transaction_settled_amount.sql", 3425743298L),
          Map.entry("V2026_11_29_02__transaction_review_reason.sql", 2539265149L),
          Map.entry("V2026_11_29_03__ratebook.sql", 1782180874L),
          Map.entry("V2026_11_29_04__transaction_rate_stamp.sql", 1797279582L),
          Map.entry("V2026_12_03_01__terminology.sql", 2995778513L),
          Map.entry("V2026_12_03_02__terminology_approve_in_use.sql", 3197064605L),
          Map.entry("V2026_12_04_01__terminology_namespace_registry.sql", 2971914632L),
          Map.entry("V2026_12_04_02__terminology_plain_text.sql", 3551545626L),
          Map.entry("V2026_12_07_01__portfolio_workspaces.sql", 1542228370L),
          Map.entry("V2026_12_12_01__portfolio_trigger_no_auto_create.sql", 810167458L),
          Map.entry("V2026_12_13_01__audit_password_reset_events.sql", 3841837903L),
          Map.entry("V2026_12_16_01__terminology_pnl_neutral_labels.sql", 3092651111L),
          Map.entry("V2026_12_16_02__user_email_verified_and_audit_events.sql", 821230488L),
          Map.entry("V2026_12_16_03__terminology_pnl_alltime_short_label.sql", 3827694355L),
          Map.entry("V2026_12_18_01__account_deletion.sql", 1715906112L),
          Map.entry("V2026_12_18_02__account_erasure_saga.sql", 4059334868L));

  @Test
  void no_versioned_migration_file_must_be_modified_after_registration() throws IOException {
    List<String> violations = new ArrayList<>();

    URL dirUrl = getClass().getClassLoader().getResource("db/migration");
    assertThat(dirUrl).as("El directorio db/migration debe existir en el classpath").isNotNull();

    java.io.File dir = new java.io.File(dirUrl.getFile());
    java.io.File[] sqlFiles = dir.listFiles(f -> f.getName().matches("V.*\\.sql"));
    assertThat(sqlFiles).as("Debe haber archivos de migración").isNotNull().isNotEmpty();

    for (java.io.File file : sqlFiles) {
      String name = file.getName();
      long actual = computeChecksum(new java.io.FileInputStream(file));

      if (!EXPECTED_CHECKSUMS.containsKey(name)) {
        violations.add(
            String.format(
                "Nueva migración sin checksum registrado: '%s' (checksum=%dL).%n"
                    + "  → Añadir al mapa EXPECTED_CHECKSUMS en FlywayMigrationImmutabilityTest.",
                name, actual));
        continue;
      }

      long expected = EXPECTED_CHECKSUMS.get(name);
      if (actual != expected) {
        violations.add(
            String.format(
                "Migración modificada: '%s'%n"
                    + "  → esperado=%dL  actual=%dL%n"
                    + "  → Las migraciones aplicadas NO deben modificarse. Crea una nueva migración.",
                name, expected, actual));
      }
    }

    assertThat(violations)
        .as("Archivos de migración modificados o sin registrar detectados")
        .isEmpty();
  }

  @Test
  void all_registered_migration_files_must_exist_in_classpath() {
    List<String> missing = new ArrayList<>();

    for (String filename : EXPECTED_CHECKSUMS.keySet()) {
      URL resource = getClass().getClassLoader().getResource("db/migration/" + filename);
      if (resource == null) {
        missing.add(filename);
      }
    }

    assertThat(missing)
        .as(
            "Archivos registrados en EXPECTED_CHECKSUMS pero ausentes del classpath."
                + " Restaurar el archivo o eliminar la entrada del mapa.")
        .isEmpty();
  }

  // -------------------------------------------------------------------------

  /** CRC32 con saltos de línea normalizados a LF — mismo algoritmo que Flyway SQL migrations. */
  static long computeChecksum(InputStream is) {
    try (is) {
      CRC32 crc32 = new CRC32();
      byte[] content = is.readAllBytes();
      String normalized =
          new String(content, StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\r", "\n");
      crc32.update(normalized.getBytes(StandardCharsets.UTF_8));
      return crc32.getValue();
    } catch (IOException e) {
      throw new IllegalStateException("Error leyendo archivo de migración", e);
    }
  }
}
