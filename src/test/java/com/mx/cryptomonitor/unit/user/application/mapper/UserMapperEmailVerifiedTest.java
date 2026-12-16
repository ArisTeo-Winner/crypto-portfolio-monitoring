package com.mx.cryptomonitor.unit.user.application.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.mx.cryptomonitor.user.application.mapper.UserMapper;
import com.mx.cryptomonitor.user.domain.model.User;

class UserMapperEmailVerifiedTest {

  private final UserMapper mapper = Mappers.getMapper(UserMapper.class);

  @Test
  void meExposesWhetherTheEmailIsVerified() {
    User user = new User();
    user.setEmail("ana@example.com");

    assertThat(mapper.toResponse(user).emailVerified()).isFalse();

    user.setEmailVerified(true);
    assertThat(mapper.toResponse(user).emailVerified()).isTrue();
  }
}
