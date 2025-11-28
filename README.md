# 🩺 WatonesHealth Velocity

Plugin profesional para **Velocity Proxy** que monitorea la salud de tus servidores Minecraft, notifica estados en **Discord** mediante **embeds**, detecta **caídas reales**, recuperaciones y permite integración opcional con **Pterodactyl**.

Diseñado para redes grandes (Java + Bedrock con Geyser) sin spam ni falsos positivos por reinicios programados.

---

## Características

✅ Monitoreo periódico por ping desde el proxy Velocity
✅ Detección automática de **CAÍDO / RECUPERADO**
✅ Notificaciones en **Discord (Embed profesional)**
✅ Mención automática a Staff (`@UserID`)
✅ Evita spam: solo notifica cuando cambia el estado
✅ Compatible con reinicios diarios (configurable)
✅ Integración opcional con **Pterodactyl API** para auto-restart
✅ Comando administrativo `/watoneshealth`

---

## Requisitos

* Velocity Proxy **3.2+**
* Java **21 (Temurin recomendado)**
* Servidores backend Paper / Purpur / Spigot
* (Opcional) Panel **Pterodactyl**

---

## Instalación

1. Compila el plugin:

```bash
mvn clean package
```

2. Copia el `.jar` generado en:

```
velocity/plugins/
```

3. Inicia el proxy una vez para generar la configuración.

---

## Configuración (`config.properties`)

```properties
# Cada cuántos segundos revisar
check-interval-seconds=10

# Timeout del ping
ping-timeout-millis=3000

# Nombres EXACTOS como están en velocity.toml
servers=auth,lobby1,survivalcustom,dragonbox,survivalvanilla2,fnaf

# Webhook Discord
discord-webhook=https://discord.com/api/webhooks/XXXXXXXX

# --- Auto Restart Pterodactyl ---
restart-on-down=false

pterodactyl-panel-url=https://panel.tu-dominio.com
pterodactyl-api-key=API_KEY_AQUI

pterodactyl-server-ids=auth:UUID,lobby1:UUID,survivalcustom:UUID
```

---

## Lógica Anti-Spam (MUY IMPORTANTE)

* ✅ **Solo notifica cuando el estado CAMBIA**
* 🔕 Si el servidor sigue caído → NO vuelve a avisar
* 🟢 Cuando se recupera → Notifica recuperación
* 🕒 Ideal para **reinicios diarios automáticos**

👉 Evita Discord flood innecesario.

---

## Ejemplo de Mensaje en Discord

**Servidor CAÍDO**

```
🔴 Servidor lobby1 CAÍDO
⏱️ Último check: 2025-11-28 02:46
⚙️ Acción: revisión pendiente
```

**Servidor RECUPERADO**

```
🟢 Servidor lobby1 RECUPERADO
⏱️ Hora: 2025-11-28 02:49
```

Incluye mención automática a Staff configurado.

---

## Comando Disponible

```text
/watoneshealth
```

Muestra el estado actual de todos los servidores monitoreados.

---

##  Buenas Prácticas

* Usa nombres **idénticos** a `velocity.toml`
* Ajusta `check-interval-seconds` ≥ 10s
* Usa `restart-on-down=true` SOLO cuando estés seguro
* Mantén el API KEY de Pterodactyl **privado**

---

## Roadmap

* Cooldown para reinicios automáticos
* Métricas históricas
* Integración Prometheus / Grafana
* Dashboard web

---

## Autor

**Oscar Albornoz / Watones Network**

Proyecto interno diseñado para redes Minecraft profesionales.

---

## Licencia

Uso interno / privado. Puedes modificarlo libremente para tu red.

---

> Plugin creado con mentalidad de servidor grande. Menos spam, más control.
