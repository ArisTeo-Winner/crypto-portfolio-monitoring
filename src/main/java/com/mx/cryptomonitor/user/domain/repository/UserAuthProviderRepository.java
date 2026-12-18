package com.mx.cryptomonitor.user.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.user.domain.model.AuthProvider;
import com.mx.cryptomonitor.user.domain.model.UserAuthProvider;

public interface UserAuthProviderRepository extends JpaRepository<UserAuthProvider, UUID> {
  Optional<UserAuthProvider> findByAuthProviderAndProviderId(
      AuthProvider authProvider, String providerId);

  boolean existsByUserIdAndAuthProvider(UUID userId, AuthProvider authProvider);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from UserAuthProvider p where p.user.id = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
