package com.smartirrigation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;

import org.junit.jupiter.api.Test;

class DatabasePasswordTest {

    @Test
    void hashesAndVerifiesPasswordsWithBcrypt() {
        String password = "Irrigation#2026";
        String hash = Database.hashPassword(password);

        assertTrue(hash.startsWith("$2"));
        assertTrue(Database.verifyPassword(password, "", hash));
        assertFalse(Database.verifyPassword("incorrect", "", hash));
    }

    @Test
    void verifiesLegacyHashesForMigration() {
        String password = "Legacy#2026";
        String salt = Base64.getEncoder().encodeToString(new byte[]{1, 2, 3, 4});
        String hash = Database.legacyHash(password, salt);

        assertTrue(Database.isLegacyHash(hash));
        assertTrue(Database.verifyPassword(password, salt, hash));
        assertFalse(Database.verifyPassword("incorrect", salt, hash));
    }

    @Test
    void enforcesPasswordPolicyLengthNumberAndSymbolRequirements() {
        assertNull(Database.passwordPolicyError("Irrigation#2026"));
        assertTrue(Database.passwordPolicyError("short1!").contains("at least 8"));
        assertTrue(Database.passwordPolicyError("Irrigation!").contains("a number"));
        assertTrue(Database.passwordPolicyError("Irrigation2026").contains("a symbol"));
        assertTrue(Database.passwordPolicyError("A1!" + "x".repeat(126)).contains("maximum 128"));
    }
}
