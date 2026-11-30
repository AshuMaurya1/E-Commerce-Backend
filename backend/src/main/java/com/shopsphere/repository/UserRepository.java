package com.shopsphere.repository;

import com.shopsphere.model.User;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {
    long countByRole(String role);
}
