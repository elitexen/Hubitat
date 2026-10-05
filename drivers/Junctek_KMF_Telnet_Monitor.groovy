/*
 * Junctek KM-F Telnet/Raw TCP Monitor (Hubitat)
 * Parses KM-F ":A=" stream lines, e.g. ":A=1186,2970,0,5431,272754,3000,715,150500,1307,"
 *
 * Field mapping (verified against a live KM-F):
 *   1 -> Voltage (value / 100) V
 *   2 -> Current (value / 1000) A
 *   5 -> Remaining capacity (value / 1000) Ah
 *   6 -> Total capacity (value / 10) Ah
 *
 * Derived:
 *   SoC (%) = remainingAh / totalAh * 100
 *   Power (W) = voltage * current  (follows current sign)
 *   Remaining Energy (kWh) = voltage * remainingAh / 1000
 *
 * Author: Anthony Uwadia
 * License: Apache 2.0
 */

import groovy.transform.Field
import hubitat.device.Protocol

@Field String _rxBuf = ""   // transient buffer; intentionally not persisted

metadata {
    definition(name: "Junctek KM-F Telnet Monitor", namespace: "community", author: "Anthony Uwadia") {
        capability "Initialize"
        capability "VoltageMeasurement"
        capability "CurrentMeter"
        capability "PowerMeter"
        capability "EnergyMeter"
        capability "Battery"
        capability "Refresh"

        attribute "remainingAh", "number"
        attribute "totalAh", "number"
        attribute "stateOfCharge", "number"
        attribute "remainingEnergy", "number"
        attribute "lastUpdate", "string"

        command "connect"
        command "disconnect"
        command "reconnect"
    }

    preferences {
        input name: "ipAddress", type: "string", title: "KM-F IP Address", required: true
        input name: "port", type: "number", title: "KM-F Port", defaultValue: 8899, range: "1..65535", required: true
        input name: "pollingEnabled", type: "bool", title: "Enable connection (open/maintain socket)", defaultValue: true
        input name: "reconnectMins", type: "number", title: "Reconnect interval (minutes)", defaultValue: 5, range: "1..60", required: true

        // Throttling controls
        input name: "eventIntervalSec", type: "number", title: "Event interval (seconds)", defaultValue: 30, range: "5..3600", required: true

        input name: "logEnabled", type: "bool", title: "Enable debug logging of received messages (auto-off in 30 min)", defaultValue: true
    }
}

/* ===== Lifecycle ===== */

void installed() {
    log.info "${device.displayName}: installed()"
    initialize()
}

void updated() {
    log.info "${device.displayName}: updated()"
    unschedule()
    if (logEnabled) runIn(1800, "logsOff", [overwrite: true])   // auto-disable debug after 30 min
    if (pollingEnabled) {
        initialize()
    } else {
        disconnect()
    }
}

void initialize() {
    log.error "${device.displayName}: initialize()"

    // --- Clear transient and initialize persistent state ---
    _rxBuf = ""
    state.lastFlushSec   = (state.lastFlushSec   instanceof Number) ? (state.lastFlushSec as long) : 0L
    state.latestValues   = (state.latestValues   instanceof Map)    ? (Map)state.latestValues       : [:]
    state.flushScheduled = (state.flushScheduled instanceof Boolean) ? (boolean)state.flushScheduled : false

    resetAttributes()

    if (!pollingEnabled) {
        log.info "${device.displayName}: polling disabled."
        return
    }
    connect()
    scheduleReconnect()
}

void logsOff() {
    device.updateSetting("logEnabled", [type:"bool", value:false])
    log.info "${device.displayName}: debug logging disabled."
}

/* ===== Socket Management ===== */

void connect() {
    if (!ipAddress || !port) {
        log.warn "${device.displayName}: IP or port not set."
        return
    }
    try {
        log.info "${device.displayName}: Connecting via rawSocket to ${ipAddress}:${port}..."
        interfaces.rawSocket.connect(ipAddress, (port as Integer))
    } catch (e) {
        log.error "${device.displayName}: connect error: ${e?.message}"
    }
}

void disconnect() {
    try {
        log.info "${device.displayName}: Closing rawSocket."
        interfaces.rawSocket.close()
    } catch (e) {
        log.warn "${device.displayName}: rawSocket close error: ${e?.message}"
    }
}

void reconnect() {
    if (!pollingEnabled) {
        log.info "${device.displayName}: polling disabled; skipping reconnect."
        return
    }
    log.info "${device.displayName}: Reconnecting rawSocket..."
    disconnect()
    pauseExecution(500)
    connect()
}

void refresh() {
    resetAttributes()
    reconnect()
}

private void scheduleReconnect() {
    Integer mins = (reconnectMins ?: 5) as Integer
    mins = Math.max(1, Math.min(mins, 60))
    String cron = "0 */${mins} * ? * *"
    log.info "${device.displayName}: Scheduling reconnect every ${mins} min."
    schedule(cron, "reconnect")
}

/* ===== Socket Callbacks ===== */

void socketStatus(String status) {
    log.warn "${device.displayName}: socketStatus: ${status}"
    runIn(5, "reconnect", [overwrite: true])
}

/* ===== Parser ===== */
private String hexToText(String hex) {
    try {
        byte[] bytes = hubitat.helper.HexUtils.hexStringToByteArray(hex)
        return new String(bytes, "UTF-8")
    } catch (e) {
        log.warn "${device.displayName}: hex decode failed: ${e?.message}"
        return ""
    }
}

void parse(String message) {
    try {
        if (!message) return

        String text = hexToText(message)
        if (!text) return

        // Ignore anything not starting with :A=
        if (!text.startsWith(":A=")) {
            if (logEnabled) log.debug "${device.displayName} Ignoring non-A message: ${text}"
            return
        }

        if (logEnabled) log.debug "${device.displayName} Parsing Record: ${text}"
        handleARecord(text)
    } catch (Exception e) {
        log.error "${device.displayName}: parse: ${e?.message}"
    }
}

/* ===== Data Parsing ===== */
private void handleARecord(String line) {
    /*
     * Parses KM-F ":A=" stream lines, e.g. ":A=1186,2970,0,5431,272754,3000,715,150500,1307,"
     */
    String payload
    List<String> parts
    Integer vRaw
    Integer iRaw
    Integer signRaw
    Integer remRaw
    Integer totRaw

    try {
        payload = line.substring(3).trim()
        if (payload.endsWith(",")) payload = payload[0..-2]
        parts = (payload.split(",") as List<String>).collect { it?.trim() }

        if (parts.size() < 6) {
            log.warn "Incomplete Payload: ${parts}"
            return
        }
    } catch (Exception e) {
        log.error "${device.displayName}: parse pt1 error: ${e?.message}"
    }

    try {
        vRaw    = safeInt(parts[0])
        iRaw    = safeInt(parts[1])
        signRaw = safeInt(parts[2])  // 0 = negative, 1 = positive
        remRaw  = safeInt(parts[4])
        totRaw  = safeInt(parts[5])

        if ([vRaw, iRaw, signRaw, remRaw, totRaw].any { it == null }) {
            log.warn "Null Parts: ${parts}"
            return
        }
    } catch (Exception e) {
        log.error "${device.displayName}: parse pt2 error: ${e?.message}"
    }

    try {
        double volts = vRaw / 100.0d
        double amps  = iRaw / 1000.0d
        if (signRaw == 0) amps = -amps  // 0 = negative, 1 = positive

        double remAh = remRaw / 1000.0d
        double totAh = totRaw / 10.0d

        double socPct = (totAh > 0.0d) ? (remAh / totAh * 100.0d) : 0.0d
        double watts  = volts * amps
        double remKWh = (volts * remAh) / 1000.0d

        emit("voltage", round(volts, 2), "V")
        emit("current", round(amps, 3), "A")
        emit("power",   round(watts, 1), "W")
        emit("energy",  round(remKWh, 3), "kWh")
        emit("remainingAh", round(remAh, 3), "Ah")
        emit("totalAh",     round(totAh, 1), "Ah")
        emit("stateOfCharge", round(socPct, 1), "%")
        emit("remainingEnergy", round(remKWh, 3), "kWh")
        emit("battery", round(socPct, 1), "%")
        emit("lastUpdate", new Date().format("yyyy-MM-dd HH:mm:ss", location.timeZone), null)

        scheduleFlushIfNeeded()
    } catch (Exception e) {
        log.error "${device.displayName}: parse pt3 error: ${e?.message}"
    }
}

/* ===== Helpers ===== */

private Integer safeInt(String s) {
    try { return (s as Integer) } catch (ignored) { return null }
}

private BigDecimal round(double val, int places) {
    return new BigDecimal(val).setScale(places, BigDecimal.ROUND_HALF_UP)
}

// Accumulate latest values in persistent state
private void emit(String name, Object value, String unit = null) {
    try {
        Map latest = (state.latestValues instanceof Map) ? (Map)state.latestValues : [:]
        latest[name] = [name: name, value: value, unit: unit]
        state.latestValues = latest
    } catch (Exception e) {
        log.error "${device.displayName}: Emit Error: ${e?.message} | name: ${name} | value: ${value} | unit: ${unit}"
    }
}

private void scheduleFlushIfNeeded() {
    try {
        Integer intervalSec = Math.max(5, (eventIntervalSec ?: 30) as Integer)
        long nowSec = now() / 1000L
        long last   = (state.lastFlushSec ?: 0L) as long
        long elapsedSec = nowSec - last

        if (elapsedSec >= intervalSec) {
            // Safe to flush immediately (and cancel any pending)
            flushEvents()
        } else if (!(state.flushScheduled ?: false)) {
            // Schedule a single flush at the next boundary
            int delaySec = Math.max(1, (int)Math.ceil(intervalSec - elapsedSec))
            runIn(delaySec, "flushEvents", [overwrite: true])
            state.flushScheduled = true
        }
    } catch (Exception e) {
        log.error "${device.displayName}: scheduleFlushIfNeeded Error: ${e?.message}"
    }
}

void flushEvents() {
    try {
        state.flushScheduled = false
        state.lastFlushSec = now() / 1000L

        Map latest = (state.latestValues instanceof Map) ? (Map)state.latestValues : [:]
        if (!latest) return

        int sent = 0

        latest.values().each { Map evt ->
            def oldVal = device.currentValue(evt.name)
            boolean changed = (oldVal == null) || !valuesEqual(oldVal, evt.value)
            if (!changed) return  // skip unchanged

            Map out = [name: evt.name, value: evt.value]
            if (evt.unit) out.unit = evt.unit
            logSentEvent(out)
            sent++
        }

        // Always stamp and log the flush moment
        def ts = new Date().format("yyyy-MM-dd HH:mm:ss", location.timeZone)
        logSentEvent([name:"lastUpdate", value: ts])

        state.latestValues = [:]

        if (logEnabled) log.debug "${device.displayName}: flush completed, ${sent} attribute event(s) sent"
    } catch (Exception e) {
        log.error "${device.displayName}: flushEvents Error: ${e?.message}"
    }
}

private void resetAttributes() {
    try {
        log.error "Resetting Attributes"
        ["voltage","current","power","energy","remainingAh","totalAh",
         "stateOfCharge","remainingEnergy","battery","lastUpdate"].each { a ->
            sendEvent(name: a, value: null)
        }
    } catch (Exception e) {
        log.error "${device.displayName}: resetAttributes Error: ${e?.message}"
    }
}

private boolean valuesEqual(Object a, Object b) {
    if (a == null && b == null) return true
    if (a == null || b == null) return false
    try {
        // Compare numerically if possible (ignores scale like 1.0 vs 1.00)
        return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())) == 0
    } catch (ignored) {
        // Fallback to string compare
        return a.toString() == b.toString()
    }
}

private void logSentEvent(Map out) {
    sendEvent(out)
    // if (logEnabled) log.debug "${device.displayName}: sendEvent ${out}"
}

