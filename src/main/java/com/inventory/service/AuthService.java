package com.inventory.service;

import com.inventory.db.AuthDao;
import com.inventory.exception.AuthenticationException;
import com.inventory.exception.InventoryException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

public class AuthService {
    private static final int PASSWORD_ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;
    private static final Duration SESSION_LIFETIME = Duration.ofDays(7);
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{2,63}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AuthDao dao = new AuthDao();

    public Session createAccount(String email, String password) {
        return createAccount(email, null, password);
    }

    public Session createAccount(String email, String displayName, String password) {
        String normalizedEmail = normalizeEmail(email);
        validatePassword(password);
        String normalizedName = normalizeDisplayName(displayName, displayNameFromEmail(normalizedEmail));
        dao.createUser(normalizedEmail, normalizedEmail, normalizedName,
            hashPassword(password), "CUSTOMER");
        return createSession(normalizedEmail);
    }

    public void provisionAdmin(String email, String password) {
        if ((email == null || email.isBlank()) && (password == null || password.isBlank())) return;
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            throw new InventoryException("Both ADMIN_EMAIL and ADMIN_PASSWORD must be configured to provision an administrator");
        }
        String normalizedEmail = normalizeEmail(email);
        validatePassword(password);
        Optional<AuthDao.Account> existing = dao.findAccountByEmail(normalizedEmail);
        if (existing.isPresent()) {
            if (!"ADMIN".equals(existing.get().role())) {
                throw new InventoryException("ADMIN_EMAIL is already assigned to a non-admin account");
            }
            return;
        }
        dao.createUser(normalizedEmail, normalizedEmail, "Administrator", hashPassword(password), "ADMIN");
    }

    public AuthDao.Account createStaffAccount(User actor, String username, String email,
                                               String displayName, String password) {
        requireAdmin(actor);
        String normalizedEmail = normalizeEmail(email);
        String normalizedUsername = normalizeUsername(username, normalizedEmail);
        String normalizedName = normalizeDisplayName(displayName, normalizedUsername);
        validatePassword(password);
        dao.createUser(normalizedEmail, normalizedUsername, normalizedName, hashPassword(password), "STAFF");
        AuthDao.Account account = dao.findAccountByEmail(normalizedEmail)
            .orElseThrow(() -> new InventoryException("Could not load the new staff account"));
        recordAdminActivity(actor, account, "STAFF_CREATED", "Staff account created");
        return account;
    }

    public Session login(String identifier, String password) {
        String normalizedIdentifier = normalizeIdentifier(identifier);
        Optional<AuthDao.Credentials> credentials = dao.findCredentials(normalizedIdentifier);
        if (credentials.isEmpty()) throw invalidCredentials();

        AuthDao.Credentials found = credentials.get();
        AuthDao.Account account = found.account();
        boolean validPassword = password != null && !password.isEmpty()
            && verifyPassword(password, found.passwordHash());
        if (!account.active() || !validPassword
                || (!"CUSTOMER".equals(account.role()) && !"STAFF".equals(account.role())
                    && !"ADMIN".equals(account.role()))) {
            if ("STAFF".equals(account.role())) dao.recordLogin(account.id(), account.username(), false);
            throw invalidCredentials();
        }
        return createSession(account.email());
    }

    public User authenticate(String token) {
        if (token == null || token.isBlank()) {
            throw new AuthenticationException(401, "Please log in to continue");
        }
        return dao.findAccountBySession(hashToken(token), Instant.now())
            .map(this::toUser)
            .orElseThrow(() -> new AuthenticationException(401, "Your session has expired. Please log in again"));
    }

    public void requireStaff(User user) {
        if (!"STAFF".equals(user.role()) && !"ADMIN".equals(user.role())) {
            throw new AuthenticationException(403, "Staff access is required for this operation");
        }
    }

    public void requireAdmin(User user) {
        if (!"ADMIN".equals(user.role())) {
            throw new AuthenticationException(403, "Administrator access is required for this operation");
        }
    }

    public void requireCustomer(User user) {
        if (!"CUSTOMER".equals(user.role())) {
            throw new AuthenticationException(403, "Customer access is required for this operation");
        }
    }

    public List<AuthDao.Account> staffAccounts(User user) {
        requireAdmin(user);
        return dao.findStaffAccounts();
    }

    public List<AuthDao.Account> customerAccounts(User user) {
        requireAdmin(user);
        return dao.findCustomerAccounts();
    }

    public AuthDao.Account updateStaffAccount(User actor, int userId, String username,
                                               String email, String displayName) {
        requireAdmin(actor);
        String normalizedEmail = normalizeEmail(email);
        String normalizedUsername = normalizeUsername(username, normalizedEmail);
        String normalizedName = normalizeDisplayName(displayName, normalizedUsername);
        dao.updateStaff(userId, normalizedEmail, normalizedUsername, normalizedName);
        AuthDao.Account account = staffAccount(userId);
        recordAdminActivity(actor, account, "STAFF_UPDATED", "Staff account details updated");
        return account;
    }

    public void setStaffActive(User actor, int userId, boolean active) {
        requireAdmin(actor);
        AuthDao.Account account = staffAccount(userId);
        dao.setStaffActive(userId, active);
        recordAdminActivity(actor, new AuthDao.Account(account.id(), account.email(), account.username(),
            account.displayName(), account.role(), active), active ? "STAFF_ACTIVATED" : "STAFF_DEACTIVATED",
            active ? "Staff account activated" : "Staff account deactivated");
    }

    public void resetStaffPassword(User actor, int userId, String password) {
        requireAdmin(actor);
        validatePassword(password);
        AuthDao.Account account = staffAccount(userId);
        dao.updateStaffPassword(userId, hashPassword(password));
        recordAdminActivity(actor, account, "STAFF_PASSWORD_RESET", "Staff password reset; active sessions revoked");
    }

    public void deleteStaffAccount(User actor, int userId) {
        requireAdmin(actor);
        AuthDao.Account account = staffAccount(userId);
        dao.deleteStaff(userId);
        recordAdminActivity(actor, account, "STAFF_DELETED", "Staff account deleted");
    }

    public List<AuthDao.HistoryEntry> staffHistory(User user, int userId, String type) {
        requireAdmin(user);
        return switch (type == null ? "activity" : type) {
            case "login" -> dao.findLoginHistory(userId);
            case "activity" -> dao.findActivityHistory(userId);
            default -> throw new AuthenticationException(400, "History type must be login or activity");
        };
    }

    public void changePassword(User user, String sessionToken, String currentPassword, String newPassword) {
        if (currentPassword == null || currentPassword.isEmpty()) {
            throw new AuthenticationException(400, "Enter your current password");
        }
        validatePassword(newPassword);
        String storedHash = dao.findPasswordHash(user.id())
            .orElseThrow(() -> new AuthenticationException(401, "Your account is no longer available"));
        if (!verifyPassword(currentPassword, storedHash)) {
            throw new AuthenticationException(401, "Your current password is incorrect");
        }
        if (currentPassword.equals(newPassword)) {
            throw new AuthenticationException(400, "Choose a password different from your current password");
        }
        dao.changePassword(user.id(), hashPassword(newPassword), hashToken(sessionToken));
        dao.recordActivity(user.id(), user.username(), user.id(), user.username(),
            "PASSWORD_CHANGED", "Account password changed; other sessions revoked");
    }

    public void recordStaffActivity(User user, String action) {
        if (user != null && "STAFF".equals(user.role())) {
            dao.recordActivity(user.id(), user.username(), user.id(), user.username(),
                "STAFF_ACTION", action);
        }
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            String tokenHash = hashToken(token);
            dao.findAccountBySession(tokenHash, Instant.now()).ifPresent(account -> {
                if ("STAFF".equals(account.role())) {
                    dao.recordActivity(account.id(), account.username(), account.id(), account.username(),
                        "LOGOUT", "Staff logged out");
                }
            });
            dao.deleteSession(tokenHash);
        }
    }

    private AuthDao.Account staffAccount(int userId) {
        return dao.findStaffById(userId)
            .orElseThrow(() -> new AuthenticationException(404, "Staff account not found"));
    }

    private void recordAdminActivity(User actor, AuthDao.Account subject, String action, String details) {
        dao.recordActivity(actor.id(), actor.username(), subject.id(), subject.username(), action, details);
    }

    private Session createSession(String email) {
        Instant now = Instant.now();
        dao.deleteExpiredSessions(now);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        dao.createSession(hashToken(token), email, now.plus(SESSION_LIFETIME));
        AuthDao.Account account = dao.findAccountByEmail(email)
            .orElseThrow(() -> new InventoryException("Could not load account after creating session"));
        if ("STAFF".equals(account.role())) dao.recordLogin(account.id(), account.username(), true);
        return new Session(toUser(account), token);
    }

    private User toUser(AuthDao.Account account) {
        return new User(account.id(), account.email(), account.username(), account.displayName(),
            account.role(), account.active());
    }

    private String normalizeEmail(String email) {
        String normalized = email == null ? "" : Normalizer.normalize(email.trim(), Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT);
        if (normalized.length() > 254 || !EMAIL_PATTERN.matcher(normalized).matches()) {
            throw new AuthenticationException(400, "Enter a valid email address");
        }
        return normalized;
    }

    private String normalizeUsername(String username, String defaultValue) {
        String fallback = defaultValue.substring(0, defaultValue.indexOf('@'))
            .replaceAll("[^a-z0-9._-]", "-");
        String normalized = username == null || username.isBlank() ? fallback
            : Normalizer.normalize(username.trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        if (normalized.length() > 64 || !USERNAME_PATTERN.matcher(normalized).matches()) {
            throw new AuthenticationException(400, "Username must be 3-64 characters using letters, numbers, dots, underscores or hyphens");
        }
        return normalized;
    }

    private String normalizeDisplayName(String displayName, String fallback) {
        String normalized = displayName == null || displayName.isBlank() ? fallback : displayName.trim();
        if (normalized.length() > 120) {
            throw new AuthenticationException(400, "Display name must be 120 characters or fewer");
        }
        return normalized;
    }

    private String displayNameFromEmail(String email) {
        return email.substring(0, email.indexOf('@'));
    }

    private String normalizeIdentifier(String identifier) {
        String normalized = identifier == null ? "" :
            Normalizer.normalize(identifier.trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > 254) throw invalidCredentials();
        return normalized;
    }

    private void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new AuthenticationException(400, "Password must be between 8 and 128 characters");
        }
    }

    private String hashPassword(String password) {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] hash = derive(password, salt, PASSWORD_ITERATIONS);
        return PASSWORD_ITERATIONS + ":" + Base64.getEncoder().encodeToString(salt) + ":" +
            Base64.getEncoder().encodeToString(hash);
    }

    private boolean verifyPassword(String password, String encoded) {
        try {
            String[] parts = encoded.split(":", 3);
            if (parts.length != 3) {
                throw new InventoryException("Stored account credentials are invalid");
            }
            int iterations = Integer.parseInt(parts[0]);
            byte[] salt = Base64.getDecoder().decode(parts[1]);
            byte[] expected = Base64.getDecoder().decode(parts[2]);
            byte[] actual = derive(password, salt, iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException e) {
            throw new InventoryException("Stored account credentials are invalid", e);
        }
    }

    private byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new InventoryException("Could not process account credentials", e);
        } finally {
            spec.clearPassword();
        }
    }

    private String hashToken(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new InventoryException("Could not process account session", e);
        }
    }

    private AuthenticationException invalidCredentials() {
        return new AuthenticationException(401, "Username or password is incorrect");
    }

    public record User(int id, String email, String username, String displayName, String role, boolean active) {}
    public record Session(User user, String token) {}
}
