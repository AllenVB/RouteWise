package com.routewise.user;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmailIgnoreCase(String email);

    /** Aynı telefonla ikinci sipariş aynı müşteriye yazılsın. */
    Optional<User> findFirstByRoleAndPhoneOrderByIdAsc(Role role, String phone);
}
