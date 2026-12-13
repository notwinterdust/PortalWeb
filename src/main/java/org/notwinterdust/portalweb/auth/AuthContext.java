package org.notwinterdust.portalweb.auth;

import java.util.Map;

public record AuthContext(
        String sessionId,
        String discordId,
        String discordName,
        String mcUuid,
        String mcName,
        boolean owner,
        String csrf,
        long expiresAt,
        String ip
) {
    public static AuthContext fromSession(Map<String, Object> session, Map<String, Object> admin) {
        String discordId = String.valueOf(session.get("discordId"));
        boolean owner = admin != null && asLong(admin.get("isOwner")) == 1;
        return new AuthContext(
                String.valueOf(session.get("id")),
                discordId,
                admin == null ? null : (String) admin.get("discordName"),
                admin == null ? null : (String) admin.get("mcUuid"),
                admin == null ? null : (String) admin.get("mcName"),
                owner,
                String.valueOf(session.get("csrf")),
                asLong(session.get("expiresAt")),
                session.get("ip") == null ? null : String.valueOf(session.get("ip"))
        );
    }

    public String displayName() {
        if (mcName != null && !mcName.isBlank()) {
            return mcName;
        }
        if (discordName != null && !discordName.isBlank()) {
            return discordName;
        }
        return "Discord " + discordId;
    }

    private static long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}
