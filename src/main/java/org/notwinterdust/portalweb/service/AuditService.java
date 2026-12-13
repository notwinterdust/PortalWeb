package org.notwinterdust.portalweb.service;

import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.AuditStore;

public final class AuditService {
    private final AuditStore audit;

    public AuditService(AuditStore audit) {
        this.audit = audit;
    }

    public void log(AuthContext actor, String action, String detail, String ip) {
        log(actor == null ? null : actor.discordId(),
                actor == null ? "system" : actor.displayName(),
                action, detail, ip, "NORMAL");
    }

    public void risky(AuthContext actor, String action, String detail, String ip) {
        log(actor == null ? null : actor.discordId(),
                actor == null ? "system" : actor.displayName(),
                action, detail, ip, "HIGH");
    }

    public void log(String actorId, String actorName, String action, String detail, String ip, String risk) {
        audit.add(actorId, actorName, action, detail, ip, risk);
    }
}
