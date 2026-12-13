package org.notwinterdust.portalweb.api;

import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.ReportStore;
import org.notwinterdust.portalweb.service.ReportService;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;

import java.util.Map;

public final class ReportApi {
    private final ReportStore reports;
    private final ReportService service;

    public ReportApi(ReportStore reports, ReportService service) {
        this.reports = reports;
        this.service = service;
    }

    public void register(Router router) {
        router.get("/api/reports", this::list);
        router.get("/api/reports/{id}", this::details);
        router.get("/api/reports/{id}/context", this::context);
        router.post("/api/reports/{id}/claim", this::claim);
        router.post("/api/reports/{id}/unclaim", this::unclaim);
        router.post("/api/reports/{id}/close", this::close);
        router.post("/api/reports/{id}/reopen", this::reopen);
        router.post("/api/reports/{id}/comments", this::comment);
        router.post("/api/reports/{id}/attachments", this::attach);
        router.delete("/api/reports/{id}/attachments/{attachmentId}", this::deleteAttachment);
    }

    private void list(HttpContext ctx) {
        ctx.requireAuth();
        String status = ctx.query("status");
        int limit = Math.max(1, Math.min(200, ctx.queryInt("limit", 50)));
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        ctx.ok(Json.list(reports.list(status, limit, offset), reports.count(status)));
    }

    private void details(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(service.details(id(ctx)));
    }

    private void context(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(service.context(id(ctx)));
    }

    private void claim(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        service.claim(auth, id(ctx));
        ctx.ok(Map.of("ok", true));
    }

    private void unclaim(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        service.unclaim(auth, id(ctx));
        ctx.ok(Map.of("ok", true));
    }

    private void close(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        service.close(auth, id(ctx), Json.required(body, "reason"));
        ctx.ok(Map.of("ok", true));
    }

    private void reopen(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        service.reopen(auth, id(ctx));
        ctx.ok(Map.of("ok", true));
    }

    private void comment(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String text = Json.required(body, "body");
        if (text.length() > 3000) {
            throw new ApiException(400, "Comment is too long");
        }
        long id = service.comment(auth, id(ctx), text);
        ctx.json(201, Map.of("id", id));
    }

    private void attach(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String url = Json.required(body, "url");
        String label = Json.str(body, "label", null);
        long id = service.attach(auth, id(ctx), url, label);
        ctx.json(201, Map.of("id", id));
    }

    private void deleteAttachment(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        long reportId = id(ctx);
        long attachmentId;
        try {
            attachmentId = Long.parseLong(ctx.param("attachmentId"));
        } catch (NumberFormatException e) {
            throw new ApiException(400, "Invalid attachment id");
        }
        service.deleteAttachment(auth, reportId, attachmentId);
        ctx.ok(Map.of("ok", true));
    }

    private static long id(HttpContext ctx) {
        try {
            return Long.parseLong(ctx.param("id"));
        } catch (NumberFormatException e) {
            throw new ApiException(400, "Invalid report id");
        }
    }
}
