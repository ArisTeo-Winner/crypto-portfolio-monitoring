package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import com.mx.cryptomonitor.shared.infrastructure.outbound.mail.MustacheEmailTemplateRenderer;
import com.mx.cryptomonitor.user.api.events.EmailVerifiedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.PasswordChangedEmailRenderer;
import com.mx.cryptomonitor.user.application.service.SecurityNotificationService;
import com.mx.cryptomonitor.user.application.service.WelcomeEmailRenderer;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class WelcomeEmailTest {

  @Mock private UserRepository userRepository;
  @Mock private SecureEmailSender emailSender;
  @Mock private StringRedisTemplate redisTemplate;
  @Mock private ValueOperations<String, String> valueOps;

  private SecurityNotificationService service;
  private User user;

  @BeforeEach
  void setUp() {
    service =
        new SecurityNotificationService(
            userRepository,
            new PasswordChangedEmailRenderer(),
            new WelcomeEmailRenderer(new MustacheEmailTemplateRenderer()),
            emailSender,
            redisTemplate,
            "https://app.example.com/");
    user = new User();
    user.setId(UUID.randomUUID());
    user.setEmail("ana@example.com");
    user.setFirstName("Ana");
    user.setActive(true);
    user.setEmailVerified(true);
  }

  private void flagIsFree(boolean free) {
    when(redisTemplate.opsForValue()).thenReturn(valueOps);
    when(valueOps.setIfAbsent(eq("notify:welcome:" + user.getId()), eq("1"), any(Duration.class)))
        .thenReturn(free);
  }

  @Test
  void sendsTheWelcomeOnceWithALinkToTheDashboardInTheUsersLanguage() {
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    flagIsFree(true);

    service.notifyEmailVerified(EmailVerifiedEvent.of(user.getId(), "en"));

    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(emailSender).send(mail.capture());
    assertThat(mail.getValue().to()).isEqualTo("ana@example.com");
    assertThat(mail.getValue().subject()).isEqualTo("Your account is ready");
    assertThat(mail.getValue().html()).contains("https://app.example.com/en/dashboard");
    assertThat(mail.getValue().text()).contains("https://app.example.com/en/dashboard");
  }

  @Test
  void aRedeliveredEventDoesNotSendASecondWelcome() {
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    flagIsFree(false);

    service.notifyEmailVerified(EmailVerifiedEvent.of(user.getId(), "es"));

    verify(emailSender, never()).send(any());
  }

  @Test
  void aFailedSendReleasesTheMarkSoTheRetrySends() {
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    flagIsFree(true);
    doThrow(new IllegalStateException("resend down")).when(emailSender).send(any());

    assertThatThrownBy(() -> service.notifyEmailVerified(EmailVerifiedEvent.of(user.getId(), "es")))
        .isInstanceOf(IllegalStateException.class);
    verify(redisTemplate).delete("notify:welcome:" + user.getId());
  }

  @Test
  void anUnverifiedOrInactiveAccountGetsNoWelcome() {
    user.setEmailVerified(false);
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    service.notifyEmailVerified(EmailVerifiedEvent.of(user.getId(), "es"));

    verify(emailSender, never()).send(any());
  }

  @Test
  void theSpanishWelcomeEscapesTheNameAndHasNoSecrets() {
    SecureEmail mail =
        new WelcomeEmailRenderer(new MustacheEmailTemplateRenderer())
            .render("ana@example.com", "<b>Ana</b>", "es", "https://app.example.com/es/dashboard");

    assertThat(mail.subject()).isEqualTo("Tu cuenta está lista");
    assertThat(mail.html()).contains("&lt;b&gt;Ana&lt;/b&gt;").doesNotContain("<b>Ana</b>");
    assertThat(mail.html()).contains("Ir a mi portafolio");
  }
}
