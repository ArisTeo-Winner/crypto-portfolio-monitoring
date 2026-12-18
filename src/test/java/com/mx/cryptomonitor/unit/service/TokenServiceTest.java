package com.mx.cryptomonitor.unit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.application.service.AuthenticationService;
import com.mx.cryptomonitor.user.application.service.JwtUserDetailsService;
import com.mx.cryptomonitor.user.application.service.RefreshTokenStoreService;
import com.mx.cryptomonitor.user.application.service.TokenService;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionPendingException;
import com.mx.cryptomonitor.user.domain.exception.InvalidTokenException;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.UserStatus;
import com.mx.cryptomonitor.user.domain.model.Session;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.port.TokenIssuerPort;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class TokenServiceTest {

  private final Logger logger = LoggerFactory.getLogger(TokenServiceTest.class);

  @Mock private RefreshTokenStoreService refreshTokenStoreService;

  @Mock private SessionRepository sessionRepository;

  @Mock private TokenIssuerPort tokenIssuerPort;
  @Mock private UserRepository userRepository;
  @Mock private AuthenticationService authenticationService;
  @Mock private JwtUserDetailsService userDetailsService;
  @Mock private AuditLogService auditLogService;

  @InjectMocks private TokenService tokenService;

  @Test
  void accessToken_should_store_refresh_token_in_redis() {
    logger.info("---TokenServiceTest >>> accessToken_should_store_refresh_token_in_redis()---");

    User user = User.builder().email("token@example.com").username("token_user").build();

    when(tokenIssuerPort.generateRefreshToken("token@example.com")).thenReturn("refresh-abc");
    when(tokenIssuerPort.getRefreshExpiration()).thenReturn(120_000L);
    when(refreshTokenStoreService.store(
            eq("refresh-abc"), eq(user.getId()), any(), any(), eq("127.0.0.1"), eq("JUnit")))
        .thenReturn(
            new RefreshTokenStoreService.StoredRefreshToken(
                java.util.UUID.randomUUID(), user.getId(), java.util.UUID.randomUUID(), false));

    tokenService.accessToken(user, "127.0.0.1", "JUnit");

    verify(tokenIssuerPort).generateRefreshToken("token@example.com");
    verify(refreshTokenStoreService)
        .store(eq("refresh-abc"), eq(user.getId()), any(), any(), eq("127.0.0.1"), eq("JUnit"));
    verify(tokenIssuerPort).getRefreshExpiration();
  }

  @Test
  void revokeRefreshToken_should_mark_token_as_revoked() {
    UUID sessionId = UUID.randomUUID();
    RefreshTokenStoreService.StoredRefreshToken existing =
        new RefreshTokenStoreService.StoredRefreshToken(
            UUID.randomUUID(), UUID.randomUUID(), sessionId, false);

    Session session = new Session();
    session.setActive(true);

    when(refreshTokenStoreService.findByRawToken("refresh-xyz")).thenReturn(Optional.of(existing));
    when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

    tokenService.revokeRefreshToken("refresh-xyz");

    verify(refreshTokenStoreService).findByRawToken("refresh-xyz");
    verify(refreshTokenStoreService).markRevokedByRawToken("refresh-xyz");
    verify(sessionRepository).findById(sessionId);
    verify(sessionRepository).save(session);
    assertThat(session.isActive()).isFalse();
    assertThat(session.getLogoutTime()).isNotNull();
  }

  @Test
  void revokeRefreshToken_should_throw_when_token_missing() {
    when(refreshTokenStoreService.findByRawToken("missing")).thenReturn(Optional.empty());

    SecurityException ex =
        assertThrows(SecurityException.class, () -> tokenService.revokeRefreshToken("missing"));

    assertThat(ex.getMessage()).isEqualTo("Refresh token no encontrado");
  }

  @Test
  void refreshToken_should_reject_and_revoke_when_account_is_pending_deletion() {
    UUID userId = UUID.randomUUID();
    User user = User.builder().email("pending@example.com").username("pending").build();
    user.setStatus(UserStatus.DELETION_PENDING);
    when(refreshTokenStoreService.findByRawToken("rt-pending"))
        .thenReturn(
            Optional.of(
                new RefreshTokenStoreService.StoredRefreshToken(
                    UUID.randomUUID(), userId, UUID.randomUUID(), false)));
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));

    assertThrows(
        AccountDeletionPendingException.class,
        () -> tokenService.refreshToken("rt-pending", new MockHttpServletRequest()));

    verify(refreshTokenStoreService).markRevokedByRawToken("rt-pending");
    verify(auditLogService).log(eq(AuditEventType.TOKEN_REFRESH_FAILED), any(), eq(userId));
    verify(tokenIssuerPort, never()).generateRefreshToken(any());
    verify(sessionRepository, never()).save(any());
  }

  @Test
  void refreshToken_should_reject_and_revoke_when_session_is_inactive() {
    UUID userId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    User user = User.builder().email("active@example.com").username("active").build();
    user.setStatus(UserStatus.ACTIVE);
    Session session = new Session();
    session.setActive(false);
    when(refreshTokenStoreService.findByRawToken("rt-closed"))
        .thenReturn(
            Optional.of(
                new RefreshTokenStoreService.StoredRefreshToken(
                    UUID.randomUUID(), userId, sessionId, false)));
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));
    when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

    assertThrows(
        InvalidTokenException.class,
        () -> tokenService.refreshToken("rt-closed", new MockHttpServletRequest()));

    verify(refreshTokenStoreService).markRevokedByRawToken("rt-closed");
    verify(auditLogService).log(eq(AuditEventType.TOKEN_REFRESH_FAILED), any(), eq(userId));
    verify(tokenIssuerPort, never()).generateRefreshToken(any());
    verify(sessionRepository, never()).save(any());
  }
}
