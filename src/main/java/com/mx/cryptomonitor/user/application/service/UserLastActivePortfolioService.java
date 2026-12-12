package com.mx.cryptomonitor.user.application.service;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.user.application.port.in.UserLastActivePortfolioPort;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class UserLastActivePortfolioService implements UserLastActivePortfolioPort {

  private final UserRepository userRepository;

  @Override
  @Transactional(readOnly = true)
  public Optional<String> getLastActivePortfolioId(UUID userId) {
    if (userId == null) {
      return Optional.empty();
    }
    return userRepository
        .findById(userId)
        .map(u -> u.getLastActivePortfolioId())
        .filter(v -> v != null && !v.isBlank());
  }

  @Override
  @Transactional
  public void setLastActivePortfolioId(UUID userId, String portfolioScope) {
    userRepository
        .findById(userId)
        .ifPresent(
            user -> {
              user.setLastActivePortfolioId(portfolioScope);
              user.setUpdatedAt(LocalDateTime.now());
              userRepository.save(user);
            });
  }

  @Override
  @Transactional
  public void clearLastActivePortfolioIdIfMatches(UUID userId, UUID portfolioId) {
    if (userId == null || portfolioId == null) {
      return;
    }
    String target = portfolioId.toString();
    userRepository
        .findById(userId)
        .ifPresent(
            user -> {
              if (target.equalsIgnoreCase(user.getLastActivePortfolioId())) {
                user.setLastActivePortfolioId(null);
                user.setUpdatedAt(LocalDateTime.now());
                userRepository.save(user);
              }
            });
  }
}
