package org.notwinterdust.portalweb.service;

import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.Json;

import java.util.Set;

public final class RiskGuard {
    private static final Set<String> CONFIRMABLE = Set.of(
            "server.restart", "server.stop", "console.command",
            "mod.upload", "mod.rollback", "mod.toggle", "mod.remove",
            "config.write", "backup.restore", "backup.create", "backup.delete",
            "punishment.revoke", "admin.change", "report.reopen"
    );

    private final SettingsStore settings;
    private final ConfirmationService confirmations;
    private final ApprovalService approvals;

    public RiskGuard(SettingsStore settings, ConfirmationService confirmations, ApprovalService approvals) {
        this.settings = settings;
        this.confirmations = confirmations;
        this.approvals = approvals;
    }

    public void requireOwner(AuthContext actor) {
        if (!actor.owner()) {
            throw new ApiException(403, "Owner permission required for this action");
        }
    }

    public void authorize(AuthContext actor, String action, String target, JsonObject body,
                          boolean confirmRequired, boolean ownerOnly) {
        if (ownerOnly && settings.getBoolean("owner_only_risky", PortalConfig.ownerOnlyRisky)) {
            requireOwner(actor);
        }
        if (!confirmRequired) {
            return;
        }
        if (!CONFIRMABLE.contains(action)) {
            throw new ApiException(500, "Action is not registered for confirmation: " + action);
        }
        String token = Json.str(body, "confirmToken", null);
        confirmations.consume(actor, action, token);
        if (settings.getBoolean("require_second_approval", PortalConfig.requireSecondApproval)) {
            String approvalId = Json.str(body, "approvalId", null);
            if (approvalId == null || approvalId.isBlank()) {
                String id = approvals.request(actor, action, target);
                throw new ApprovalRequiredException(id, action);
            }
            approvals.consume(actor, action, approvalId);
        }
    }

    public boolean secondApprovalEnabled() {
        return settings.getBoolean("require_second_approval", PortalConfig.requireSecondApproval);
    }
}
