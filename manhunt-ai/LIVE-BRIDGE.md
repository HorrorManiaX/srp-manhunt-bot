# Live Telegram bridge

The server mod establishes an outbound WebSocket to the Python bot, which must expose an HTTPS/WebSocket web service. No inbound Minecraft-side port and no network RCON connection are required.

1. Set MANHUNT_BRIDGE_TOKEN to the same random secret (at least 32 characters) in the Python bot's environment and the game server config.
2. Copy manhunt-live-bridge.properties.example to config/manhunt-live-bridge.properties in the Minecraft server directory, replacing URL and token. Use wss://YOUR-BOT-HOST/manhunt/live. Plain ws is accepted only for localhost.
3. Python listener uses PORT (or MANHUNT_BRIDGE_PORT, default 8765). Public host needs TLS reverse proxy; Render web service terminates TLS.
4. Keep old world and bot JSON/SQLite data. First connection binds existing season number to persistent world ID silently. No auto reset from a folder name or time alone.

Protocol: JSON frames kind=event (id, type, player, text, ai), ack (id), snapshot (world_id, world_root, world_time, boot, names, kills, deaths, phases, teams, players), command (id, command), reply (id, success, text). Auth: Authorization Bearer shared secret. Command messages run on game server thread through its normal command manager, not RCON. Trust only your own bot host and never reveal the token.

Game events queued in bounded RAM until ack; Python stores accepted events durably before acknowledging. Abrupt server process termination can lose unacknowledged in-memory events. No promise of exactly-once Telegram delivery on network ambiguity.
