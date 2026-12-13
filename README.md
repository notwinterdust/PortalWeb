# PortalWeb

## setup

1. Open the [Discord Developer Portal](https://discord.com/developers/applications) and create an application (or use same DiscordWhitelist application).
2. Go to **OAuth2**, reset the Client secret, and copy it. This is the `ClientSecret` config value.
3. Copy ClientId too
4. Add a redirect as "{url}/auth/discord/callback"
5. Enable Discord **Developer Mode** (User Settings → Advanced), then:
   - Right click urself → **Copy Role ID** for `owners` list

## Configuration

The config file is created on first launch at `config/portalweb-common.toml`:

```toml
port = 8080
bindAddress = "127.0.0.1"
publicUrl = "http://127.0.0.1:8080"
discordClientId = "ssssss"
discordClientSecret = "zzzzzzzzzzzzz"
ownerDiscordIds = ["your_discord_user_id"]
```
Restart the server after changing config for it to take effect

## note !

You don't need to add this mod to players mod package. js server side
