package com.watones.minecraft.watoneshealth;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Plugin(
        id = "watoneshealth",
        name = "WatonesHealth",
        version = "1.1.0",
        authors = {"Emilio"}
)
public class WatonesHealthVelocity {

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataFolder;

    // Config
    private List<String> monitoredServers = new ArrayList<>();
    private int checkIntervalSeconds = 10;
    private int pingTimeoutMillis = 3000;
    private String discordWebhookUrl = "";

    // Auto-restart Pterodactyl
    private boolean restartOnDown = false;
    private String pterodactylPanelUrl = "";
    private String pterodactylApiKey = "";
    private final Map<String, String> pterodactylServerIds = new HashMap<>();

    // Estado de cada servidor (true = up, false = down)
    private final Map<String, Boolean> lastStatus = new ConcurrentHashMap<>();

    // Tiempo mínimo (en segundos) que debe estar caído para alertar
    private int minDownSeconds = 60;

    // Control interno para el periodo de gracia
    private final Map<String, Instant> firstDownTime = new ConcurrentHashMap<>();
    private final Set<String> alertedDown = ConcurrentHashMap.newKeySet();

    @Inject
    public WatonesHealthVelocity(ProxyServer proxy,
                                 Logger logger,
                                 @DataDirectory Path dataFolder) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataFolder = dataFolder;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        try {
            loadConfig();
        } catch (IOException e) {
            logger.error("No se pudo cargar/crear config de WatonesHealth", e);
        }

        logger.info("WatonesHealth v1.1.0 iniciado. Monitoreando: {}", monitoredServers);

        // Task periódica de chequeo
        proxy.getScheduler()
                .buildTask(this, this::checkServers)
                .repeat(checkIntervalSeconds, TimeUnit.SECONDS)
                .schedule();

        // Registrar comando /watoneshealth
        registerCommand(proxy.getCommandManager());
    }

    private void loadConfig() throws IOException {
        if (!Files.exists(dataFolder)) {
            Files.createDirectories(dataFolder);
        }

        Path configPath = dataFolder.resolve("config.properties");
        Properties props = new Properties();

        if (Files.exists(configPath)) {
            try (var in = Files.newInputStream(configPath)) {
                props.load(in);
            }
        } else {
            // Valores por defecto – aquí luego cambias los nombres por los de tu velocity.toml
            props.setProperty("check-interval-seconds", "10");
            props.setProperty("ping-timeout-millis", "3000");
            props.setProperty("servers", "Auth-1,Lobby,Survival,SurvivalCustom");
            props.setProperty("discord-webhook", "");

            props.setProperty("restart-on-down", "false");
            props.setProperty("pterodactyl-panel-url", "https://panel.tu-dominio.com");
            props.setProperty("pterodactyl-api-key", "");
            props.setProperty("pterodactyl-server-ids", "Auth-1:UUID_AUTH,Lobby:UUID_LOBBY,Survival:UUID_SURVIVAL,SurvivalCustom:UUID_SURV_CUSTOM");

            props.setProperty("min-down-seconds", "60");

            try (var out = Files.newOutputStream(configPath)) {
                props.store(out, "Config de WatonesHealth");
            }
            logger.info("Se ha generado config.properties por defecto en {}", configPath.toAbsolutePath());
        }

        this.checkIntervalSeconds = Integer.parseInt(props.getProperty("check-interval-seconds", "10"));
        this.pingTimeoutMillis = Integer.parseInt(props.getProperty("ping-timeout-millis", "3000"));
        this.discordWebhookUrl = props.getProperty("discord-webhook", "").trim();

        this.restartOnDown = Boolean.parseBoolean(props.getProperty("restart-on-down", "false"));
        this.pterodactylPanelUrl = props.getProperty("pterodactyl-panel-url", "").replaceAll("/+$", "");
        this.pterodactylApiKey = props.getProperty("pterodactyl-api-key", "").trim();

        // Tiempo mínimo para alertar
        this.minDownSeconds = Integer.parseInt(props.getProperty("min-down-seconds", "60"));

        // Servidores monitoreados
        String serversStr = props.getProperty("servers", "");
        this.monitoredServers = new ArrayList<>();
        for (String s : serversStr.split(",")) {
            String trimmed = s.trim();
            if (!trimmed.isEmpty()) {
                monitoredServers.add(trimmed);
            }
        }

        // Map VelocityName -> PteroUUID
        String idsStr = props.getProperty("pterodactyl-server-ids", "");
        pterodactylServerIds.clear();
        if (!idsStr.isBlank()) {
            for (String pair : idsStr.split(",")) {
                String trimmed = pair.trim();
                if (trimmed.isEmpty() || !trimmed.contains(":")) continue;
                String[] split = trimmed.split(":", 2);
                String name = split[0].trim();
                String id = split[1].trim();
                if (!name.isEmpty() && !id.isEmpty()) {
                    pterodactylServerIds.put(name, id);
                }
            }
        }
    }

    private void checkServers() {
        for (String name : monitoredServers) {
            Optional<RegisteredServer> optional = proxy.getServer(name);
            if (optional.isEmpty()) {
                logger.warn("Servidor '{}' configurado en WatonesHealth pero no existe en velocity.toml", name);
                continue;
            }

            RegisteredServer rs = optional.get();

            rs.ping()
                    .orTimeout(pingTimeoutMillis, TimeUnit.MILLISECONDS)
                    .whenComplete((ping, throwable) -> {
                        boolean up = (throwable == null);
                        handleStatus(name, up, throwable);
                    });
        }
    }

    private void handleStatus(String serverName, boolean up, Throwable error) {
        // Guarda el estado actual para el comando /watoneshealth
        lastStatus.put(serverName, up);

        if (up) {
            // Si está arriba, limpiamos info de caída
            firstDownTime.remove(serverName);

            // Solo mandamos RECUPERADO si antes ya habíamos alertado una caída real
            if (alertedDown.remove(serverName)) {
                String msg = "🟢 Servidor " + serverName + " RECUPERADO\n"
                        + "⏱️ Hora: " + Instant.now();
                logger.info(msg);
                sendDiscord(msg);
            }
            return;
        }

        // Está abajo (down)

        // Marca el momento de la PRIMERA caída continua
        Instant first = firstDownTime.computeIfAbsent(serverName, k -> Instant.now());
        long downSeconds = Duration.between(first, Instant.now()).getSeconds();

        // Si aún no alcanza el mínimo, no hacemos nada (reinicio corto, lag, etc.)
        if (downSeconds < minDownSeconds) {
            return;
        }

        // Si ya alertamos que está caído y sigue caído, no volvemos a spamear
        if (alertedDown.contains(serverName)) {
            return;
        }

        // A partir de aquí: caída “real” (superó el umbral). Marcamos como alertado.
        alertedDown.add(serverName);

        StringBuilder msg = new StringBuilder();
        msg.append("🔴 Servidor ").append(serverName).append(" CAÍDO\n");
        msg.append("⏱️ Tiempo caído: ").append(downSeconds).append("s\n");

        if (restartOnDown && !pterodactylApiKey.isBlank() && !pterodactylPanelUrl.isBlank()) {
            String id = pterodactylServerIds.get(serverName);
            if (id != null && !id.isBlank()) {
                msg.append("⚙️ Acción: intentando reinicio por Pterodactyl");
                restartPterodactylServer(serverName, id);
            } else {
                msg.append("⚙️ Acción: sin ID de Pterodactyl configurado para este servidor");
            }
        } else {
            msg.append("⚙️ Acción: revisión pendiente");
        }

        String finalMsg = msg.toString();
        logger.error(finalMsg);
        if (error != null) {
            logger.error("Detalle: {}", error.toString());
        }
        sendDiscord(finalMsg);
    }

    private void sendDiscord(String content) {
        if (discordWebhookUrl == null || discordWebhookUrl.isBlank()) {
            return;
        }

        proxy.getScheduler().buildTask(this, () -> {
            try {
                // Detectar tipo de mensaje por el primer carácter
                boolean isDown = content.startsWith("🔴");
                boolean isUp = content.startsWith("🟢");

                int color;
                if (isDown) {
                    color = 15158332; // rojo (0xE74C3C)
                } else if (isUp) {
                    color = 3066993;  // verde (0x2ECC71)
                } else {
                    color = 3447003;  // azul por defecto
                }

                // Primera línea como título del embed
                String[] lines = content.split("\n");
                String titleLine = lines.length > 0 ? lines[0] : content;

                // Limpiar un poco el título (quitar emojis y markdown fuerte)
                String title = titleLine
                        .replace("🔴", "")
                        .replace("🟢", "")
                        .replace("**", "")
                        .replace("`", "")
                        .trim();

                // Descripción = mensaje completo
                String description = content;

                // Escapar para JSON
                String safeTitle = title
                        .replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("\n", "\\n");

                String safeDescription = description
                        .replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("\n", "\\n");

                String timestamp = Instant.now().toString();

                URL url = new URL(discordWebhookUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");

                // Menciona SIEMPRE a esta ID y envía el mensaje como embed
                String json =
                        "{"
                                + "\"content\":\"<@317416488019689473>\","
                                + "\"embeds\":[{"
                                + "\"title\":\"" + safeTitle + "\","
                                + "\"description\":\"" + safeDescription + "\","
                                + "\"color\":" + color + ","
                                + "\"timestamp\":\"" + timestamp + "\""
                                + "}]"
                                + "}";

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(json.getBytes());
                }

                int responseCode = conn.getResponseCode();
                if (responseCode != 204 && responseCode != 200) {
                    logger.warn("Webhook Discord respondió código {}", responseCode);
                }

                conn.disconnect();
            } catch (Exception e) {
                logger.error("Error enviando webhook a Discord", e);
            }
        }).schedule();
    }

    private void restartPterodactylServer(String serverName, String serverId) {
        // Lanza el reinicio en un task async para no bloquear nada
        proxy.getScheduler().buildTask(this, () -> {
            if (pterodactylPanelUrl.isBlank() || pterodactylApiKey.isBlank()) {
                logger.warn("No se puede reiniciar '{}' por Pterodactyl: faltan panel-url o api-key", serverName);
                return;
            }

            String endpoint = pterodactylPanelUrl + "/api/client/servers/" + serverId + "/power";
            try {
                URL url = new URL(endpoint);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Authorization", "Bearer " + pterodactylApiKey);

                String body = "{\"signal\":\"restart\"}";

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.getBytes());
                }

                int code = conn.getResponseCode();
                if (code != 204 && code != 200 && code != 202) {
                    logger.warn("Pterodactyl devolvió código {} al reiniciar '{}'", code, serverName);
                } else {
                    logger.info("Se envió señal de reinicio a '{}' (ID {}). Código {}", serverName, serverId, code);
                }

                conn.disconnect();
            } catch (Exception e) {
                logger.error("Error intentando reiniciar '{}' vía Pterodactyl", serverName, e);
            }
        }).schedule();
    }

    // Snapshot del estado para el comando
    Map<String, Boolean> getStatusSnapshot() {
        return new HashMap<>(lastStatus);
    }

    private void registerCommand(CommandManager cm) {
        cm.register(
                cm.metaBuilder("watoneshealth").build(),
                new StatusCommand(this)
        );
    }

    // Comando /watoneshealth
    private static class StatusCommand implements SimpleCommand {

        private final WatonesHealthVelocity plugin;

        StatusCommand(WatonesHealthVelocity plugin) {
            this.plugin = plugin;
        }

        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();

            Map<String, Boolean> snapshot = plugin.getStatusSnapshot();
            if (snapshot.isEmpty()) {
                src.sendMessage(net.kyori.adventure.text.Component.text(
                        "WatonesHealth: aún no hay datos de estado (espera unos segundos)."));
                return;
            }

            src.sendMessage(net.kyori.adventure.text.Component.text("§b§lWatonesHealth - Estado de servidores:"));

            snapshot.forEach((name, up) -> {
                String prefix = up ? "§a[UP]  " : "§c[DOWN]";
                src.sendMessage(net.kyori.adventure.text.Component.text(prefix + " §f" + name));
            });
        }
    }
}
