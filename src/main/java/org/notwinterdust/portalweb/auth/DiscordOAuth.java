package org.notwinterdust.portalweb.auth;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.util.Hash;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

public final class DiscordOAuth {
    private static final String AUTHORIZE = "https://discord.com/oauth2/authorize";
    private static final String TOKEN = "https://discord.com/api/oauth2/token";
    private static final String USER = "https://discord.com/api/users/@me";
    private static final String USER_AGENT = "PortalWeb/1.0 (+https://github.com/notwinterdust/portalweb)";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public boolean configured() {
        return !PortalConfig.discordClientId.isBlank() && !PortalConfig.discordClientSecret.isBlank();
    }

    public String redirectUri() {
        return PortalConfig.publicUrl + "/auth/discord/callback";
    }

    public String authorizeUrl(String state, String codeVerifier) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("client_id", PortalConfig.discordClientId);
        params.put("redirect_uri", redirectUri());
        params.put("response_type", "code");
        params.put("scope", "identify");
        params.put("state", state);
        params.put("code_challenge", challenge(codeVerifier));
        params.put("code_challenge_method", "S256");
        params.put("prompt", "consent");
        return AUTHORIZE + "?" + params.entrySet().stream()
                .map(e -> url(e.getKey()) + "=" + url(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    public DiscordUser exchange(String code, String codeVerifier) throws OAuthException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", PortalConfig.discordClientId);
        form.put("client_secret", PortalConfig.discordClientSecret);
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", redirectUri());
        form.put("code_verifier", codeVerifier);
        String body = form.entrySet().stream()
                .map(e -> url(e.getKey()) + "=" + url(e.getValue()))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(TOKEN))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        JsonObject token = send(request);
        String accessToken = string(token, "access_token");
        if (accessToken == null) {
            throw new OAuthException("Discord did not return an access token");
        }
        HttpRequest userRequest = HttpRequest.newBuilder(URI.create(USER))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        JsonObject user = send(userRequest);
        String id = string(user, "id");
        if (id == null) {
            throw new OAuthException("Discord profile did not contain an id");
        }
        String username = string(user, "username");
        String globalName = string(user, "global_name");
        String avatar = string(user, "avatar");
        return new DiscordUser(id, username, globalName == null ? username : globalName, avatar);
    }

    private JsonObject send(HttpRequest request) throws OAuthException {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String error = string(json, "error_description");
                if (error == null) {
                    error = string(json, "error");
                }
                throw new OAuthException("Discord OAuth failed (" + response.statusCode() + "): " + error);
            }
            return json;
        } catch (OAuthException e) {
            throw e;
        } catch (Exception e) {
            throw new OAuthException("Could not reach Discord: " + e.getMessage(), e);
        }
    }

    private static String url(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : null;
    }

    private static String challenge(String verifier) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(digest.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public record DiscordUser(String id, String username, String displayName, String avatar) {
    }

    public static final class OAuthException extends Exception {
        public OAuthException(String message) {
            super(message);
        }

        public OAuthException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
