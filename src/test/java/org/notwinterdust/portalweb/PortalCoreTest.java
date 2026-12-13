package org.notwinterdust.portalweb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.AdminStore;
import org.notwinterdust.portalweb.db.ApprovalStore;
import org.notwinterdust.portalweb.db.AuditStore;
import org.notwinterdust.portalweb.db.Database;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.SessionStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.service.ApprovalRequiredException;
import org.notwinterdust.portalweb.service.ApprovalService;
import org.notwinterdust.portalweb.service.AuditService;
import org.notwinterdust.portalweb.service.ConfirmationService;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.util.IpUtil;
import org.notwinterdust.portalweb.web.Router;
import org.notwinterdust.portalweb.web.SseHub;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PortalCoreTest {

    @Test
    void databaseAdminSessionAndAlts(@TempDir Path temp) throws Exception {
        try (Database db = new Database(temp.resolve("test.db"))) {
            AdminStore admins = new AdminStore(db);
            admins.syncConfig(List.of("111111111111111111"), List.of("222222222222222222"));
            assertTrue(admins.isAllowed("111111111111111111"));
            assertTrue(admins.isAllowed("222222222222222222"));
            assertFalse(admins.isAllowed("999999999999999999"));

            SessionStore sessionStore = new SessionStore(db);
            long now = System.currentTimeMillis();
            sessionStore.create("tok-hash", "111111111111111111", "csrf-1", "127.0.0.1", "JUnit", now, now + 60_000);
            assertTrue(sessionStore.find("tok-hash").isPresent());
            sessionStore.delete("tok-hash");
            assertTrue(sessionStore.find("tok-hash").isEmpty());

            PlayerStore players = new PlayerStore(db);
            players.recordLogin("uuid-1", "Alice", "10.0.0.5", false, now);
            players.recordLogin("uuid-2", "AliceAlt", "10.0.0.5", true, now + 1000);
            assertEquals(1, players.alts("uuid-1").size());
            assertEquals("AliceAlt", players.alts("uuid-1").get(0).get("name"));

            long noteId = players.addNote("uuid-1", "111111111111111111", "Owner", "Verified alt");
            assertEquals(1, players.notes("uuid-1").size());
            players.deleteNote(noteId);
            assertTrue(players.notes("uuid-1").isEmpty());
        }
    }

    @Test
    void riskGuardConfirmationAndSecondApproval(@TempDir Path temp) throws Exception {
        try (Database db = new Database(temp.resolve("risk.db"))) {
            SettingsStore settings = new SettingsStore(db);
            settings.put("owner_only_risky", "true");
            settings.put("require_second_approval", "true");

            ConfirmationService confirmations = new ConfirmationService();
            ApprovalService approvals = new ApprovalService(new ApprovalStore(db), new AuditService(new AuditStore(db)), new SseHub());
            RiskGuard guard = new RiskGuard(settings, confirmations, approvals);

            AuthContext owner1 = new AuthContext("s1", "100001", "OwnerOne", null, null, true, "csrf1", System.currentTimeMillis() + 60_000, "127.0.0.1");
            AuthContext owner2 = new AuthContext("s2", "100002", "OwnerTwo", null, null, true, "csrf2", System.currentTimeMillis() + 60_000, "127.0.0.1");
            AuthContext admin = new AuthContext("s3", "100003", "AdminThree", null, null, false, "csrf3", System.currentTimeMillis() + 60_000, "127.0.0.1");

            assertThrows(org.notwinterdust.portalweb.web.ApiException.class, () -> guard.requireOwner(admin));
            assertDoesNotThrow(() -> guard.requireOwner(owner1));

            String token = String.valueOf(confirmations.create(owner1, "server.restart").get("token"));
            assertDoesNotThrow(() -> confirmations.consume(owner1, "server.restart", token));
            assertThrows(org.notwinterdust.portalweb.web.ApiException.class,
                    () -> confirmations.consume(owner1, "server.restart", token));

            String approvalId = approvals.request(owner1, "server.restart", "now");
            assertThrows(org.notwinterdust.portalweb.web.ApiException.class,
                    () -> approvals.approve(owner1, approvalId));
            approvals.approve(owner2, approvalId);
            assertDoesNotThrow(() -> approvals.consume(owner1, "server.restart", approvalId));
        }
    }

    @Test
    void routerAndIpAllowlist() {
        Router router = new Router();
        router.get("/api/reports/{id}/context", ctx -> {});
        var match = router.find("GET", "/api/reports/42/context");
        assertNotNull(match.handler());
        assertEquals("42", match.params().get("id"));

        var wrongMethod = router.find("POST", "/api/reports/42/context");
        assertNull(wrongMethod.handler());
        assertTrue(wrongMethod.pathMatched());

        assertTrue(IpUtil.isAllowed("10.12.34.56", List.of("10.0.0.0/8")));
        assertFalse(IpUtil.isAllowed("192.168.1.5", List.of("10.0.0.0/8")));
    }
}
