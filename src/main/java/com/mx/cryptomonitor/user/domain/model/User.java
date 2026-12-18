package com.mx.cryptomonitor.user.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Entity
@Table(name = "users")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @NotBlank(message = "Username is mandatory")
  private String username;

  @Email(message = "Email should be valid")
  @NotBlank(message = "Email is mandatory")
  private String email;

  // @NotBlank(message = "Password is mandatory")
  @JsonIgnore // Never serialize password hashes in API responses.
  @ToString.Exclude
  private String passwordHash;

  @JsonProperty("firstName")
  @Column(name = "first_name")
  private String firstName;

  @JsonProperty("lastName")
  @Column(name = "last_name")
  private String lastName;

  @JsonProperty("phoneNumber")
  @Column(name = "phone_number")
  private String phoneNumber;

  private String address;
  private String city;

  @JsonProperty("state")
  private String state;

  @JsonProperty("postalCode")
  @Column(name = "postal_code")
  private String postalCode;

  private String country;
  private LocalDate dateOfBirth;

  @JsonIgnore // Potentially sensitive and large; expose via dedicated endpoint if needed.
  @ToString.Exclude
  private byte[] profilePicture;

  private String bio;

  @Builder.Default
  @Column(name = "preferred_currency", nullable = false, length = 3)
  private String preferredCurrency = "USD";

  @Builder.Default
  @Column(name = "timezone", nullable = false, length = 50)
  private String timezone = "America/Mexico_City";

  @Column(name = "last_active_portfolio_id", length = 36)
  private String lastActivePortfolioId;

  @Builder.Default private boolean active = true;

  // ADR-0057 D2.1: true tras canjear el código, o desde el alta si Google ya lo verificó.
  @Builder.Default
  @Column(name = "email_verified", nullable = false)
  private boolean emailVerified = false;

  // ADR-0058 D1: la cuenta en gracia o en borrado no puede iniciar sesión.
  @Builder.Default
  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 20)
  private UserStatus status = UserStatus.ACTIVE;

  @Builder.Default
  @Column(name = "created_at", nullable = false, updatable = false)
  private LocalDateTime createdAt = LocalDateTime.now();

  @Builder.Default
  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt = LocalDateTime.now();

  private LocalDateTime lastLogin;

  // ADR-0058 D4: fecha de la lápida; la fila nunca se borra.
  @Column(name = "erased_at")
  private Instant erasedAt;

  @ManyToMany(fetch = FetchType.EAGER)
  @JoinTable(
      name = "user_roles",
      joinColumns = @JoinColumn(name = "user_id"),
      inverseJoinColumns = @JoinColumn(name = "role_id"))
  @Builder.Default
  private List<Role> roles = new ArrayList<>();

  public User(String string, String string2) {
    // TODO Auto-generated constructor stub
  }

  @PrePersist
  void prePersist() {
    LocalDateTime now = LocalDateTime.now();
    if (createdAt == null) {
      createdAt = now;
    }
    if (updatedAt == null) {
      updatedAt = createdAt;
    }
  }

  @PreUpdate
  void preUpdate() {
    updatedAt = LocalDateTime.now();
  }

  /**
   * Agrega un rol al usuario si no lo tiene ya
   *
   * @param role El rol a agregar
   * @return true si se agregó el rol, false si ya lo tenía
   */
  public boolean addRole(Role role) {
    if (roles == null) {
      roles = new ArrayList<>();
    }
    if (!roles.contains(role)) {
      roles.add(role);
      return true;
    }
    return false;
  }

  /**
   * Elimina un rol del usuario
   *
   * @param role El rol a eliminar
   * @return true si se eliminó el rol, false si no lo tenía
   */
  public boolean removeRole(Role role) {
    if (roles != null) {
      return roles.remove(role);
    }
    return false;
  }

  /**
   * Deja la lápida sin datos personales (ADR-0058 D4 paso 4). Usuario y correo quedan únicos y no
   * enrutables para que los índices únicos no choquen y nadie pueda volver a usarlos.
   */
  public void anonymize(Instant now) {
    username = "deleted-" + id;
    email = "deleted+" + id + "@invalid";
    passwordHash = null;
    firstName = null;
    lastName = null;
    phoneNumber = null;
    address = null;
    city = null;
    state = null;
    postalCode = null;
    country = null;
    dateOfBirth = null;
    profilePicture = null;
    bio = null;
    lastActivePortfolioId = null;
    lastLogin = null;
    emailVerified = false;
    active = false;
    status = UserStatus.ERASED;
    erasedAt = now;
    updatedAt = LocalDateTime.now();
    if (roles != null) {
      roles.clear();
    }
  }
}
