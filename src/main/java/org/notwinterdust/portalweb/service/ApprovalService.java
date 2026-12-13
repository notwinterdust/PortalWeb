package org.notwinterdust.portalweb.service;

import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.ApprovalStore;
import org.notwinterdust.portalweb.util.Hash;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.SseHub;

import java.util.List;
import java.util.Map;

public final class ApprovalService {
    private static final long TTL_MS = 10 * 60_000L;

    private final ApprovalStore store;
    private final AuditService audit;
    private final SseHub sse;

    public ApprovalService(ApprovalStore store, AuditService audit, SseHub sse) {
        this.store = store;
        this.audit = audit;
        this.sse = sse;
    }

    public String request(AuthContext actor, String action, String target) {
        String id = Hash.randomToken(18);
        long now = System.currentTimeMillis();
        store.create(id, action, target, actor.discordId(), actor.displayName(), now, now + TTL_MS);
        sse.notification("approval", actor.displayName() + " requested approval for " + action);
        return id;
    }

    public void approve(AuthContext actor, String id) {
        Map<String, Object> request = store.get(id).orElseThrow(() -> new ApiException(404, "Approval request not found"));
        if (!"PENDING".equals(request.get("status"))) {
            throw new ApiException(400, "Approval request is not pending");
        }
        if (String.valueOf(request.get("requestedBy")).equals(actor.discordId())) {
            throw new ApiException(403, "A different admin must approve this action");
        }
        if (request.get("expiresAt") instanceof Number n && n.longValue() < System.currentTimeMillis()) {
            throw new ApiException(400, "Approval request expired");
        }
        if (!store.approve(id, actor.discordId(), actor.displayName())) {
            throw new ApiException(409, "Could not approve this request");
        }
        audit.risky(actor, "approval.approve", "id=" + id + " action=" + request.get("action"), actor.ip());
        sse.send("approval", Map.of("id", id, "status", "APPROVED", "by", actor.displayName()));
    }

    public List<Map<String, Object>> pending() {
        return store.pending(System.currentTimeMillis());
    }

    public void consume(AuthContext actor, String action, String id) {
        if (id == null || id.isBlank()) {
            throw new ApiException(400, "Approval id is required");
        }
        if (!store.consume(id, actor.discordId(), action)) {
            throw new ApiException(403, "Approval is not valid, belongs to another admin, or was already used");
        }
        sse.send("approval", Map.of("id", id, "status", "USED"));
    }
}
