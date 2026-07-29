package com.agentforge.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PermissionCheckerTest {

    private PermissionChecker permissionChecker;

    @BeforeEach
    void setUp() {
        permissionChecker = new PermissionChecker();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void checkPermission_adminRole_shouldAlwaysReturnTrue() {
        loginAs(new LoginUser(1L, "admin", null, "Admin",
                List.of("ADMIN"), List.of()));

        assertTrue(permissionChecker.check("any:permission"));
        assertTrue(permissionChecker.check("user:delete"));
    }

    @Test
    void checkPermission_userHasPermission_shouldReturnTrue() {
        loginAs(new LoginUser(2L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of("agent:create", "agent:read")));

        assertTrue(permissionChecker.check("agent:create"));
        assertTrue(permissionChecker.check("agent:read"));
    }

    @Test
    void checkPermission_userLacksPermission_shouldReturnFalse() {
        loginAs(new LoginUser(2L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of("agent:read")));

        assertFalse(permissionChecker.check("agent:delete"));
    }

    @Test
    void checkPermission_noLogin_shouldReturnFalse() {
        SecurityContextHolder.clearContext();

        assertFalse(permissionChecker.check("agent:read"));
    }

    @Test
    void checkOwnership_adminRole_shouldAlwaysPass() {
        loginAs(new LoginUser(1L, "admin", null, "Admin",
                List.of("ADMIN"), List.of()));
        Long resourceOwnerId = 999L;

        assertDoesNotThrow(() -> permissionChecker.checkOwnership(resourceOwnerId));
    }

    @Test
    void checkOwnership_owner_shouldPass() {
        loginAs(new LoginUser(2L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of("agent:update")));

        assertDoesNotThrow(() -> permissionChecker.checkOwnership(2L));
    }

    @Test
    void checkOwnership_notOwner_shouldThrow() {
        loginAs(new LoginUser(2L, "alice", null, "Alice",
                List.of("DEVELOPER"), List.of("agent:update")));

        assertThrows(AccessDeniedException.class, () -> permissionChecker.checkOwnership(3L));
    }

    private void loginAs(LoginUser user) {
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
