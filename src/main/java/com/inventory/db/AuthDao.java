package com.inventory.db;

import com.inventory.exception.AuthenticationException;
import com.inventory.exception.InventoryException;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class AuthDao {
    public void createUser(String email, String username, String displayName, String passwordHash, String role) {
        try (Connection c = Database.get()) {
            ensureIdentifiersAvailable(c, email, username, null);
            try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO users(email, username, display_name, password_hash, role) VALUES(?, ?, ?, ?, ?)")) {
                ps.setString(1, email);
                ps.setString(2, username);
                ps.setString(3, displayName);
                ps.setString(4, passwordHash);
                ps.setString(5, role);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new AuthenticationException(409, "An account with this email or username already exists");
            }
            throw new InventoryException("Failed to create account", e);
        }
    }

    public Optional<Credentials> findCredentials(String identifier) {
        String sql = "SELECT id, email, username, display_name, role, is_active, password_hash FROM users " +
            "WHERE username = ? OR email = ? ORDER BY CASE WHEN username = ? THEN 0 ELSE 1 END";
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, identifier);
            ps.setString(2, identifier);
            ps.setString(3, identifier);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next()
                    ? Optional.of(new Credentials(mapAccount(rs), rs.getString("password_hash")))
                    : Optional.empty();
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to load account", e);
        }
    }

    public Optional<String> findPasswordHash(int userId) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("SELECT password_hash FROM users WHERE id = ?")) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString("password_hash")) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to load account credentials", e);
        }
    }

    public Optional<Account> findAccountByEmail(String email) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id, email, username, display_name, role, is_active FROM users WHERE email = ?")) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapAccount(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to load account", e);
        }
    }

    public List<Account> findStaffAccounts() {
        List<Account> accounts = new ArrayList<>();
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id, email, username, display_name, role, is_active FROM users " +
                 "WHERE role = 'STAFF' ORDER BY username");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) accounts.add(mapAccount(rs));
            return accounts;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load staff accounts", e);
        }
    }

    public List<Account> findCustomerAccounts() {
        List<Account> accounts = new ArrayList<>();
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id, email, username, display_name, role, is_active FROM users " +
                 "WHERE role = 'CUSTOMER' ORDER BY id DESC");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) accounts.add(mapAccount(rs));
            return accounts;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load customer accounts", e);
        }
    }

    public Optional<Account> findStaffById(int userId) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id, email, username, display_name, role, is_active FROM users " +
                 "WHERE id = ? AND role = 'STAFF'")) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapAccount(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to load staff account", e);
        }
    }

    public void createSession(String tokenHash, String email, Instant expiresAt) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO sessions(token_hash, user_id, expires_at) " +
                 "SELECT ?, id, ? FROM users WHERE email = ? AND is_active = TRUE")) {
            ps.setString(1, tokenHash);
            ps.setTimestamp(2, Timestamp.from(expiresAt));
            ps.setString(3, email);
            if (ps.executeUpdate() != 1) {
                throw new AuthenticationException(403, "This account is inactive");
            }
        } catch (SQLException e) {
            throw new InventoryException("Could not create account session", e);
        }
    }

    public Optional<Account> findAccountBySession(String tokenHash, Instant now) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT u.id, u.email, u.username, u.display_name, u.role, u.is_active " +
                 "FROM sessions s JOIN users u ON u.id = s.user_id " +
                 "WHERE s.token_hash = ? AND s.expires_at > ? AND u.is_active = TRUE")) {
            ps.setString(1, tokenHash);
            ps.setTimestamp(2, Timestamp.from(now));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapAccount(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to validate account session", e);
        }
    }

    public void updateStaff(int userId, String email, String username, String displayName) {
        try (Connection c = Database.get()) {
            ensureStaffExists(c, userId);
            ensureIdentifiersAvailable(c, email, username, userId);
            try (PreparedStatement ps = c.prepareStatement(
                "UPDATE users SET email = ?, username = ?, display_name = ? WHERE id = ? AND role = 'STAFF'")) {
                ps.setString(1, email);
                ps.setString(2, username);
                ps.setString(3, displayName);
                ps.setInt(4, userId);
                requireOneStaffRow(ps.executeUpdate(), userId);
            }
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new AuthenticationException(409, "An account with this email or username already exists");
            }
            throw new InventoryException("Failed to update staff account", e);
        }
    }

    public void setStaffActive(int userId, boolean active) {
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE users SET is_active = ? WHERE id = ? AND role = 'STAFF'")) {
                    ps.setBoolean(1, active);
                    ps.setInt(2, userId);
                    requireOneStaffRow(ps.executeUpdate(), userId);
                }
                if (!active) deleteSessions(c, userId, null);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to update staff account status", e);
        }
    }

    public void updateStaffPassword(int userId, String passwordHash) {
        updatePasswordAndSessions(userId, passwordHash, null, false);
    }

    public void changePassword(int userId, String passwordHash, String currentSessionHash) {
        updatePasswordAndSessions(userId, passwordHash, currentSessionHash, true);
    }

    public void deleteStaff(int userId) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("DELETE FROM users WHERE id = ? AND role = 'STAFF'")) {
            ps.setInt(1, userId);
            if (ps.executeUpdate() != 1) throw staffNotFound(userId);
        } catch (SQLException e) {
            throw new InventoryException("Failed to delete staff account", e);
        }
    }

    public List<HistoryEntry> findLoginHistory(int userId) {
        return findHistory(userId, true);
    }

    public List<HistoryEntry> findActivityHistory(int userId) {
        return findHistory(userId, false);
    }

    public void recordLogin(int userId, String username, boolean succeeded) {
        recordActivity(userId, username, userId, username,
            succeeded ? "LOGIN_SUCCESS" : "LOGIN_FAILURE", succeeded ? "Login succeeded" : "Login failed");
    }

    public void recordActivity(int actorUserId, String actorUsername, Integer subjectUserId,
                               String subjectUsername, String action, String details) {
        String sql = "INSERT INTO account_activity(actor_user_id, subject_user_id, actor_username, " +
            "subject_username, action, details, occurred_at) VALUES(?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, actorUserId);
            if (subjectUserId == null) ps.setNull(2, Types.INTEGER);
            else ps.setInt(2, subjectUserId);
            ps.setString(3, actorUsername);
            ps.setString(4, subjectUsername);
            ps.setString(5, action);
            ps.setString(6, details);
            ps.setTimestamp(7, Timestamp.from(Instant.now()));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new InventoryException("Failed to record account activity", e);
        }
    }

    public void deleteSession(String tokenHash) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("DELETE FROM sessions WHERE token_hash = ?")) {
            ps.setString(1, tokenHash);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new InventoryException("Could not end account session", e);
        }
    }

    public void deleteExpiredSessions(Instant now) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("DELETE FROM sessions WHERE expires_at <= ?")) {
            ps.setTimestamp(1, Timestamp.from(now));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new InventoryException("Could not clean expired sessions", e);
        }
    }

    private List<HistoryEntry> findHistory(int userId, boolean loginOnly) {
        List<HistoryEntry> history = new ArrayList<>();
        try (Connection c = Database.get()) {
            ensureStaffExists(c, userId);
            String sql = loginOnly
                ? "SELECT action, details, actor_username, subject_username, occurred_at FROM account_activity " +
                    "WHERE actor_user_id = ? AND action LIKE 'LOGIN_%' ORDER BY id DESC"
                : "SELECT action, details, actor_username, subject_username, occurred_at FROM account_activity " +
                    "WHERE (actor_user_id = ? OR subject_user_id = ?) AND action NOT LIKE 'LOGIN_%' ORDER BY id DESC";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setInt(1, userId);
                if (!loginOnly) ps.setInt(2, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        history.add(new HistoryEntry(rs.getString("action"), rs.getString("details"),
                            rs.getString("actor_username"), rs.getString("subject_username"),
                            rs.getTimestamp("occurred_at").toInstant().toString()));
                    }
                }
            }
            return history;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load staff history", e);
        }
    }

    private void updatePasswordAndSessions(int userId, String passwordHash, String keepSessionHash,
                                           boolean requireActive) {
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try {
                String updateSql = requireActive
                    ? "UPDATE users SET password_hash = ? WHERE id = ? AND is_active = TRUE"
                    : "UPDATE users SET password_hash = ? WHERE id = ? AND role = 'STAFF'";
                try (PreparedStatement ps = c.prepareStatement(updateSql)) {
                    ps.setString(1, passwordHash);
                    ps.setInt(2, userId);
                    if (ps.executeUpdate() != 1) throw staffNotFound(userId);
                }
                deleteSessions(c, userId, keepSessionHash);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to update account password", e);
        }
    }

    private void deleteSessions(Connection c, int userId, String keepSessionHash) throws SQLException {
        String sql = keepSessionHash == null
            ? "DELETE FROM sessions WHERE user_id = ?"
            : "DELETE FROM sessions WHERE user_id = ? AND token_hash <> ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, userId);
            if (keepSessionHash != null) ps.setString(2, keepSessionHash);
            ps.executeUpdate();
        }
    }

    private void ensureIdentifiersAvailable(Connection c, String email, String username, Integer exceptUserId)
        throws SQLException {
        String sql = "SELECT COUNT(*) FROM users WHERE (email = ? OR username = ? OR email = ? OR username = ?)" +
            (exceptUserId == null ? "" : " AND id <> ?");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, email);
            ps.setString(2, email);
            ps.setString(3, username);
            ps.setString(4, username);
            if (exceptUserId != null) ps.setInt(5, exceptUserId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getInt(1) > 0) {
                    throw new AuthenticationException(409, "An account with this email or username already exists");
                }
            }
        }
    }

    private void ensureStaffExists(Connection c, int userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM users WHERE id = ? AND role = 'STAFF'")) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw staffNotFound(userId);
            }
        }
    }

    private void requireOneStaffRow(int updatedRows, int userId) {
        if (updatedRows != 1) throw staffNotFound(userId);
    }

    private AuthenticationException staffNotFound(int userId) {
        return new AuthenticationException(404, "Staff account not found");
    }

    private Account mapAccount(ResultSet rs) throws SQLException {
        return new Account(rs.getInt("id"), rs.getString("email"), rs.getString("username"),
            rs.getString("display_name"), rs.getString("role"), rs.getBoolean("is_active"));
    }

    public record Account(int id, String email, String username, String displayName, String role, boolean active) {}
    public record Credentials(Account account, String passwordHash) {}
    public record HistoryEntry(String action, String details, String actorUsername,
                               String subjectUsername, String occurredAt) {}
}
