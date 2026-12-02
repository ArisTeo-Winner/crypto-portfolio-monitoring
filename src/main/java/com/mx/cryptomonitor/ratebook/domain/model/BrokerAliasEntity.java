package com.mx.cryptomonitor.ratebook.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Nombre anterior o alterno de un broker: Bursanet es hoy Actinver Trade (ADR-0047 D1). */
@Entity
@Table(schema = "ratebook", name = "broker_alias")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BrokerAliasEntity {

  @Id
  @Column(name = "alias", nullable = false, length = 64)
  private String alias;

  @Column(name = "broker_code", nullable = false, length = 32)
  private String brokerCode;
}
