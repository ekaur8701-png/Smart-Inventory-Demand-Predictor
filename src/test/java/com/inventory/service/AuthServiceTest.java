package com.inventory.service;

import com.inventory.db.Database;
import com.inventory.exception.AuthenticationException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuthServiceTest {
    @BeforeAll
    static void initializeDatabase() {
        System.setProperty("inventory.db.url", "jdbc:h2:mem:auth_tests;DB_CLOSE_DELAY=-1");
        Database.init();
    }

    @Test
    void managesStaffCredentialsSessionsAndHistoryWithoutAllowingRoleEscalation() {
        AuthService auth = new AuthService();
        auth.provisionAdmin("admin@example.test", "AdminPassword123");
        AuthService.User admin = auth.login("admin@example.test", "AdminPassword123").user();
        AuthService.Session staffSession = null;
        try {
            var account = auth.createStaffAccount(admin, "warehouse.one", "staff@example.test",
                "Warehouse Staff", "StaffPassword123");
            staffSession = auth.login("warehouse.one", "StaffPassword123");
            AuthService.User staffUser = staffSession.user();

            assertEquals("STAFF", staffUser.role());
            assertTrue(auth.staffAccounts(admin).stream().anyMatch(a -> a.id() == account.id()));
            assertEquals(403, assertThrows(AuthenticationException.class,
                () -> auth.staffAccounts(staffUser)).getStatus());

            AuthService.Session secondSession = auth.login("staff@example.test", "StaffPassword123");
            auth.changePassword(staffUser, staffSession.token(),
                "StaffPassword123", "StaffPassword456");
            assertEquals(account.id(), auth.authenticate(staffSession.token()).id());
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.authenticate(secondSession.token())).getStatus());
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.login("warehouse.one", "StaffPassword123")).getStatus());

            AuthService.Session currentSession = auth.login("warehouse.one", "StaffPassword456");
            auth.setStaffActive(admin, account.id(), false);
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.authenticate(currentSession.token())).getStatus());
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.login("warehouse.one", "StaffPassword456")).getStatus());
            auth.resetStaffPassword(admin, account.id(), "InactivePassword789");
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.login("warehouse.one", "InactivePassword789")).getStatus());

            auth.setStaffActive(admin, account.id(), true);
            AuthService.Session beforeReset = auth.login("warehouse.one", "InactivePassword789");
            auth.resetStaffPassword(admin, account.id(), "ResetPassword789");
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.authenticate(beforeReset.token())).getStatus());
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.login("warehouse.one", "InactivePassword789")).getStatus());
            assertTrue(auth.login("warehouse.one", "ResetPassword789").user().active());

            var loginHistory = auth.staffHistory(admin, account.id(), "login");
            assertTrue(loginHistory.stream().anyMatch(event -> event.action().equals("LOGIN_SUCCESS")));
            assertTrue(loginHistory.stream().anyMatch(event -> event.action().equals("LOGIN_FAILURE")));
            var activityHistory = auth.staffHistory(admin, account.id(), "activity");
            assertTrue(activityHistory.stream().anyMatch(event -> event.action().equals("STAFF_PASSWORD_RESET")));
            assertTrue(activityHistory.stream().anyMatch(event -> event.action().equals("PASSWORD_CHANGED")));
            assertThrows(AuthenticationException.class,
                () -> auth.createStaffAccount(staffUser, "another.staff",
                    "another@example.test", "Another Staff", "AnotherPassword123"));

            auth.deleteStaffAccount(admin, account.id());
            assertEquals(401, assertThrows(AuthenticationException.class,
                () -> auth.login("warehouse.one", "ResetPassword789")).getStatus());
        } finally {
            if (staffSession != null) auth.logout(staffSession.token());
        }
    }

    @Test
    void customersCanRegisterAndKeepUsingTheirOwnAuthenticatedSession() {
        AuthService auth = new AuthService();
        AuthService.Session registered = auth.createAccount(
            "customer@example.test", "Registered Customer", "CustomerPassword123");

        assertEquals("CUSTOMER", registered.user().role());
        assertEquals("Registered Customer", registered.user().displayName());
        assertEquals(registered.user().id(), auth.authenticate(registered.token()).id());
        assertEquals("CUSTOMER", auth.login("customer@example.test", "CustomerPassword123").user().role());
        assertEquals(401, assertThrows(AuthenticationException.class,
            () -> auth.login("customer@example.test", "WrongPassword123")).getStatus());

        auth.provisionAdmin("customer-admin@example.test", "AdminPassword123");
        AuthService.User admin = auth.login("customer-admin@example.test", "AdminPassword123").user();
        assertTrue(auth.customerAccounts(admin).stream().anyMatch(account ->
            account.email().equals("customer@example.test") && account.displayName().equals("Registered Customer")));
    }
}
