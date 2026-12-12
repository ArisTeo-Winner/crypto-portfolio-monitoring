package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.dto.request.CreatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.ReorderPortfoliosRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.SetDefaultPortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.SetLastActivePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.UpdatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.response.DeletePortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioListResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioWorkspaceUseCase;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Espacios de trabajo del usuario (ADR-0052). El id de usuario sale siempre del JWT (R10). */
@Tag(name = "Portfolio Workspaces")
@RestController
@RequestMapping("/api/v1/me/portfolios")
@RequiredArgsConstructor
public class PortfolioWorkspaceController {

  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  private static final String LEGACY_IDEMPOTENCY_KEY = "X-Idempotency-Key";

  private final PortfolioWorkspaceUseCase useCase;
  private final CurrentUserPort currentUserPort;

  @Operation(summary = "Listar portafolios activos del usuario")
  @GetMapping
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioListResponse> list(Authentication authentication) {
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .body(useCase.list(currentUserPort.resolveUserId(authentication), displayCurrency));
  }

  @Operation(summary = "Obtener un portafolio")
  @GetMapping("/{id}")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioResponse> get(
      @PathVariable UUID id, Authentication authentication) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .body(useCase.get(currentUserPort.resolveUserId(authentication), id));
  }

  @Operation(summary = "Crear portafolio manual (idempotente, R12)")
  @PostMapping
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioResponse> create(
      @Valid @RequestBody CreatePortfolioRequest request,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestHeader(value = LEGACY_IDEMPOTENCY_KEY, required = false) String legacyKey,
      Authentication authentication) {
    String key = idempotencyKey != null ? idempotencyKey : legacyKey;
    PortfolioResponse created =
        useCase.create(currentUserPort.resolveUserId(authentication), key, request);
    return ResponseEntity.status(HttpStatus.CREATED).body(created);
  }

  @Operation(summary = "Editar nombre, icono, color o inclusión en Overview")
  @PatchMapping("/{id}")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioResponse> update(
      @PathVariable UUID id,
      @Valid @RequestBody UpdatePortfolioRequest request,
      Authentication authentication) {
    return ResponseEntity.ok(
        useCase.update(currentUserPort.resolveUserId(authentication), id, request));
  }

  @Operation(summary = "Reordenar portafolios")
  @PutMapping("/order")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<Void> reorder(
      @Valid @RequestBody ReorderPortfoliosRequest request, Authentication authentication) {
    useCase.reorder(currentUserPort.resolveUserId(authentication), request.ids());
    return ResponseEntity.noContent().build();
  }

  @Operation(summary = "Marcar portafolio predeterminado")
  @PutMapping("/default")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<Void> setDefault(
      @Valid @RequestBody SetDefaultPortfolioRequest request, Authentication authentication) {
    useCase.setDefault(currentUserPort.resolveUserId(authentication), request.portfolioId());
    return ResponseEntity.noContent().build();
  }

  @Operation(summary = "Guardar el último alcance activo (uuid u overview)")
  @PutMapping("/last-active")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<Void> setLastActive(
      @Valid @RequestBody SetLastActivePortfolioRequest request, Authentication authentication) {
    useCase.setLastActive(currentUserPort.resolveUserId(authentication), request.portfolioId());
    return ResponseEntity.noContent().build();
  }

  @Operation(summary = "Borrado lógico del portafolio y sus transacciones (R8)")
  @DeleteMapping("/{id}")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<DeletePortfolioResponse> delete(
      @PathVariable UUID id, Authentication authentication) {
    return ResponseEntity.ok(useCase.delete(currentUserPort.resolveUserId(authentication), id));
  }

  @Operation(summary = "Deshacer el borrado lógico")
  @PostMapping("/{id}/restore")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioResponse> restore(
      @PathVariable UUID id, Authentication authentication) {
    return ResponseEntity.ok(useCase.restore(currentUserPort.resolveUserId(authentication), id));
  }
}
