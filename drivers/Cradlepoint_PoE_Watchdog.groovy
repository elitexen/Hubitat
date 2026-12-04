import groovy.json.JsonSlurper
import hubitat.helper.NetworkUtils

/*
 * Cradlepoint PoE Monitor + Ping Watchdog
 * Author: Xen (rewritten with watchdog + metrics)
 * Notes:
 * - "online" attribute: "on"/"off" (boolean-ish) mirrors the ping reachability
 * - "switch" capability reflects PoE state for the configured router port
 * - Auto-cycles PoE exactly once per outage (first retry pass, if still offline)
 * - Loop guard: the ping loop re-schedules itself with runIn(); a cron job every
 *   10 minutes restarts it if a run was lost (e.g. hub restart mid-ping)
 */

metadata {
    definition (name: "Cradlepoint PoE Watchdog", namespace: "xen", author: "Xen") {
        capability "Actuator"
        capability "Switch"        // PoE port state
        capability "Refresh"
        capability "Sensor"

        // Presence is handy for dashboards; mirrors online status
        capability "PresenceSensor" // present = online, not present = offline

        // Online/offline and metrics
        attribute "online", "string"                // "on" / "off"
        attribute "status", "string"                // "online" / "offline"
        attribute "lastPingOk", "string"
        attribute "lastPingFail", "string"
        attribute "lastOnlineAt", "string"
        attribute "lastOfflineAt", "string"
        attribute "currentOfflineSeconds", "number"
        attribute "totalOnlineSeconds", "number"
        attribute "totalOfflineSeconds", "number"
        attribute "outageCount", "number"
        attribute "autoCycleCount", "number"
        attribute "manualCycleCount", "number"
        attribute "lastCycleAt", "string"
        attribute "lastPingTimeout", "string"       // kept for compatibility
        attribute "consecutiveFails", "number"
        attribute "consecutiveSuccesses", "number"
        attribute "loopRestarts", "number"          // times the loop guard restarted a stalled loop
        attribute "lastLoopRestartAt", "string"

        // Commands
        command "manuallyCyclePoE"
        command "forceRetryLoopOnce"   // debug: forces retry logic once
        command "resetCounters"
        command "simulateStall"        // test: stops the ping loop; the loop guard restarts it
    }

    preferences {
        // Router / PoE control
        input("routerIP", "string", title: "Router IP Address", defaultValue: "10.10.10.1")
        input("port", "number", title: "Ethernet Port Number", defaultValue: 4)
        input("username", "string", title: "Username", defaultValue: "admin")
        input("password", "password", title: "Password", defaultValue: "")

        // Ping target + timing
        input("ipToPing", "string", title: "IP to Monitor", defaultValue: "10.10.10.4")
        input("pingTimeoutMs", "number", title: "Ping Timeout (ms)", defaultValue: 1000)
        input("normalIntervalSec", "number", title: "Normal Ping Interval (sec)", defaultValue: 300)
        input("retryIntervalSec", "number", title: "Retry Loop Interval (sec)", defaultValue: 60)

        // Stability thresholds
        input("failThreshold", "number", title: "Consecutive Fails to mark Offline", defaultValue: 1)
        input("successThreshold", "number", title: "Consecutive Successes to mark Online", defaultValue: 1)

        // Behavior
        input("autoCycleOnFirstRetry", "bool", title: "Auto Cycle PoE on first retry if still offline", defaultValue: true)
        input("maintenanceMode", "bool", title: "Maintenance Mode (disable auto-cycling)", defaultValue: false)

        // Logging
        input("debugLogging", "bool", title: "Enable debug logging", defaultValue: true)
        input("infoLogging", "bool", title: "Enable info logging", defaultValue: true)
    }
}

/* ===================== Lifecycle ===================== */

def installed() {
    initialize()
}

def updated() {
    unschedule()
    initialize()
}

def initialize() {
    state.isPinging = false
    state.inRetryLoop = false
    state.autoCycledThisOutage = false
    state.lastStateChangeTs = state.lastStateChangeTs ?: now()
    state.totalOnlineMs = (state.totalOnlineMs ?: 0L)
    state.totalOfflineMs = (state.totalOfflineMs ?: 0L)
    state.outageCount = (state.outageCount ?: 0)
    state.autoCycleCount = (state.autoCycleCount ?: 0)
    state.manualCycleCount = (state.manualCycleCount ?: 0)
    state.consecutiveFails = (state.consecutiveFails ?: 0)
    state.consecutiveSuccesses = (state.consecutiveSuccesses ?: 0)
    state.wasOnline = (state.wasOnline != null ? state.wasOnline : true)
    state.lastPingStartTs = now()

    // Emit current totals as seconds
    sendEvent(name:"totalOnlineSeconds", value: (state.totalOnlineMs/1000) as long)
    sendEvent(name:"totalOfflineSeconds", value: (state.totalOfflineMs/1000) as long)
    sendEvent(name:"consecutiveFails", value: state.consecutiveFails as int)
    sendEvent(name:"consecutiveSuccesses", value: state.consecutiveSuccesses as int)

    if (infoLogging) log.info "Initializing ping monitor for ${ipToPing} (normal=${normalIntervalSec}s, retry=${retryIntervalSec}s)"
    startNormalLoop()
    schedule("0 */10 * ? * *", "loopGuard")
}

/* ===================== Scheduling Helpers ===================== */

private startNormalLoop() {
    state.inRetryLoop = false
    // Run one immediately, then schedule next
    runIn(1, "pingOnce")
}

private scheduleNextNormal() {
    runIn(safeInt(normalIntervalSec, 300), "pingOnce")
}

private startRetryLoop() {
    if (state.inRetryLoop) return
    state.inRetryLoop = true
    if (infoLogging) log.info "Entering retry loop (${retryIntervalSec}s) for ${ipToPing}"
    runIn(1, "retryTick")
}

private retryTick() {
    pingOnce(true)  // mark as retry loop
    if (state.inRetryLoop) {
        runIn(safeInt(retryIntervalSec, 60), "retryTick")
    }
}

/* ===================== Ping & State Machine ===================== */

def pingOnce(Boolean isRetry=false) {
    if (state.isPinging) {
        if (debugLogging) log.debug "Ping already in progress; skipping."
        return
    }
    state.isPinging = true
    state.lastPingStartTs = now()

    Boolean ok = false
	if (debugLogging) log.debug "Starting ping ${ipToPing}"
    try {
        ok = hubitat.helper.NetworkUtils.ping(ipToPing)
    } catch (e) {
        log.warn "Ping error: ${e.message}"
        ok = false
    }
	if (debugLogging) log.debug "Finished ping ${ipToPing} = ${ok}"

    def ts = now()
    def tsStr = new Date(ts).format("yyyy-MM-dd HH:mm:ss", location.timeZone)

    if (ok) {
        state.consecutiveSuccesses = (state.consecutiveSuccesses ?: 0) + 1
        state.consecutiveFails = 0
        sendEvent(name:"lastPingOk", value: tsStr)
        sendEvent(name:"consecutiveSuccesses", value: state.consecutiveSuccesses as int)
        sendEvent(name:"consecutiveFails", value: state.consecutiveFails as int)

        if (!state.wasOnline && state.consecutiveSuccesses >= safeInt(successThreshold,1)) {
            // Transition: offline -> online
            endOfflineAndGoOnline(ts)
        }

        if (state.wasOnline) {
            // accumulate online time since last state change
            accumulateSinceLastChange(ts, true)
        }

        // Schedule next based on current mode
        if (state.inRetryLoop) {
            // If we’re in retry loop but already considered online (because of threshold), leave loop in endOfflineAndGoOnline()
            // Otherwise keep retrying until successThreshold is reached
        } else {
            scheduleNextNormal()
        }

    } else {
        state.consecutiveFails = (state.consecutiveFails ?: 0) + 1
        state.consecutiveSuccesses = 0
        sendEvent(name:"lastPingFail", value: tsStr)
        sendEvent(name:"consecutiveSuccesses", value: state.consecutiveSuccesses as int)
        sendEvent(name:"consecutiveFails", value: state.consecutiveFails as int)

        if (state.wasOnline && state.consecutiveFails >= safeInt(failThreshold,1)) {
            // Transition: online -> offline
            beginOffline(ts)
        }

        if (!state.wasOnline) {
            // accumulate offline time since last state change
            accumulateSinceLastChange(ts, false)
            // Update current outage duration (seconds)
            def offlineForSec = ((ts - (state.offlineSinceTs ?: ts)) / 1000L) as long
            sendEvent(name:"currentOfflineSeconds", value: offlineForSec)
        }

        // Handle retry loop and first-pass auto-cycle
        if (!state.inRetryLoop) startRetryLoop()

        if (isRetry && !state.wasOnline && !state.autoCycledThisOutage && autoCycleOnFirstRetry && !maintenanceMode) {
            // First retry pass while offline -> single auto cycle
            if (infoLogging) log.info "Still offline on first retry; performing single auto CyclePoE()"
            state.autoCycledThisOutage = true
            state.autoCycleCount = (state.autoCycleCount ?: 0) + 1
            sendEvent(name:"autoCycleCount", value: state.autoCycleCount as int)
            CyclePoE()
        }

        // In retry loop we reschedule inside retryTick(); if not, we’re in normal loop:
        if (!state.inRetryLoop) scheduleNextNormal()
    }

    state.isPinging = false
}



/* ===================== Loop Guard ===================== */

// Cron handler (every 10 min). The ping loop re-schedules itself with runIn(), so a
// single lost run stops it for good. Restart it if no ping has started for 2 intervals.
def loopGuard() {
    Long last = (state.lastPingStartTs ?: 0L) as Long
    int interval = Math.max(safeInt(normalIntervalSec, 300), safeInt(retryIntervalSec, 60))
    long staleMs = (interval * 2L + 120L) * 1000L
    long ageSec = ((now() - last) / 1000L) as long
    if (now() - last <= staleMs) {
        if (debugLogging) log.debug "Loop guard: last ping started ${ageSec}s ago, OK"
        return
    }
    log.warn "Loop guard: no ping for ${ageSec}s; restarting the ping loop"
    state.loopRestarts = (state.loopRestarts ?: 0) + 1
    sendEvent(name: "loopRestarts", value: state.loopRestarts as int)
    sendEvent(name: "lastLoopRestartAt", value: new Date(now()).format("yyyy-MM-dd HH:mm:ss", location.timeZone))
    unschedule("pingOnce")
    unschedule("retryTick")
    state.isPinging = false
    state.inRetryLoop = false
    startNormalLoop()
}

def simulateStall() {
    // Breaks the loop the way a lost runIn() would. Run loopGuard (or wait for its cron) to recover.
    log.warn "simulateStall: ping loop stopped for a loop guard test"
    unschedule("pingOnce")
    unschedule("retryTick")
    state.lastPingStartTs = 0L
}

/* ===================== State Transitions & Accounting ===================== */

private beginOffline(Long ts) {
    state.wasOnline = false
    state.offlineSinceTs = ts
    state.autoCycledThisOutage = false
    state.outageCount = (state.outageCount ?: 0) + 1
    sendEvent(name:"outageCount", value: state.outageCount as int)

    // Flip attributes
    sendEvent(name:"online", value: "off")
    sendEvent(name:"status", value: "offline")
    sendEvent(name:"presence", value: "not present")
    def when = new Date(ts).format("yyyy-MM-dd HH:mm:ss", location.timeZone)
    sendEvent(name:"lastOfflineAt", value: when)
    sendEvent(name:"lastPingTimeout", value: when)

    if (infoLogging) log.info "${ipToPing} marked OFFLINE"
}

private endOfflineAndGoOnline(Long ts) {
    // Close the offline accounting window
    accumulateSinceLastChange(ts, false) // accumulate remaining offline
    // Reset outage-local fields
    state.offlineSinceTs = null
    state.autoCycledThisOutage = false

    state.wasOnline = true
    sendEvent(name:"online", value: "on")
    sendEvent(name:"status", value: "online")
    sendEvent(name:"presence", value: "present")
    def when = new Date(ts).format("yyyy-MM-dd HH:mm:ss", location.timeZone)
    sendEvent(name:"lastOnlineAt", value: when)
    sendEvent(name:"currentOfflineSeconds", value: 0)

    if (infoLogging) log.info "${ipToPing} marked ONLINE"

    // Exit retry loop and resume normal cadence
    state.inRetryLoop = false
    scheduleNextNormal()
}

private accumulateSinceLastChange(Long ts, Boolean nowOnline) {
    def delta = ts - (state.lastStateChangeTs ?: ts)
    if (delta <= 0) {
        state.lastStateChangeTs = ts
        return
    }

    if (nowOnline) {
        // If currently online, we’re adding to online bucket since last change
        state.totalOnlineMs = (state.totalOnlineMs ?: 0L) + delta
        sendEvent(name:"totalOnlineSeconds", value: (state.totalOnlineMs/1000L) as long)
    } else {
        state.totalOfflineMs = (state.totalOfflineMs ?: 0L) + delta
        sendEvent(name:"totalOfflineSeconds", value: (state.totalOfflineMs/1000L) as long)
    }
    state.lastStateChangeTs = ts
}

/* ===================== Commands ===================== */

def refresh() {
    // Read PoE status from the router and emit switch attribute
    def url = "https://${routerIP}/api/config/ethernet/${port}/pse_power_enabled/"
    def encodedAuth = "${username}:${password}".bytes.encodeBase64().toString()

    Map params = [
        uri: url,
        headers: [
            "Authorization": "Basic ${encodedAuth}",
            "Accept": "application/json"
        ],
        contentType: "application/json",
        ignoreSSLIssues: true
    ]

    if (debugLogging) log.debug "HTTP GET ${url}"
    try {
        httpGet(params) { resp ->
            if (resp?.status == 200 && resp?.data) {
                def body = resp.data
                // Expecting payload with {success: true, data: true/false}
                def val = body?.data
                if (infoLogging) log.info "PoE status for port ${port}: ${val ? 'on' : 'off'}"
                sendEvent(name: "switch", value: val ? "on" : "off")
            } else {
                log.warn "Refresh failed: HTTP ${resp?.status} - ${resp?.data}"
            }
        }
    } catch (e) {
        log.error "Refresh failed: ${e.message}"
    }
	
    state.isPinging = false
	pingOnce(false)
}

def on() {
    if (infoLogging) log.info "Turning PoE ON for port ${port}"
    togglePoE(true)
}

def off() {
    if (infoLogging) log.info "Power cycling PoE on port ${port} (OFF then ON after 10s)"
    togglePoE(false)
    runIn(10, "delayedPowerOn")
}

def delayedPowerOn() {
    if (infoLogging) log.info "Re-enabling PoE for port ${port}"
    togglePoE(true)
}

def manuallyCyclePoE() {
    if (infoLogging) log.info "Manual PoE cycle triggered"
    state.manualCycleCount = (state.manualCycleCount ?: 0) + 1
    sendEvent(name:"manualCycleCount", value: state.manualCycleCount as int)
    CyclePoE()
}

def CyclePoE() {
    // Record last cycle timestamp
    def tsStr = new Date(now()).format("yyyy-MM-dd HH:mm:ss", location.timeZone)
    sendEvent(name:"lastCycleAt", value: tsStr)
    off()
}

def forceRetryLoopOnce() {
    // For testing: simulate entering retry logic
    startRetryLoop()
}

def resetCounters() {
    state.isPinging = false
    state.autoCycledThisOutage = false
    state.consecutiveFails = 0
    state.consecutiveSuccesses = 0
    state.wasOnline = false 
	
    state.totalOnlineMs = 0L
    state.totalOfflineMs = 0L
    state.outageCount = 0
    state.autoCycleCount = 0
    state.manualCycleCount = 0
	
    sendEvent(name:"totalOnlineSeconds", value: 0)
    sendEvent(name:"totalOfflineSeconds", value: 0)
    sendEvent(name:"outageCount", value: 0)
    sendEvent(name:"autoCycleCount", value: 0)
    sendEvent(name:"manualCycleCount", value: 0)
	
    if (infoLogging) log.info "Counters reset"
}

/* ===================== HTTP Helpers ===================== */

private togglePoE(boolean enable) {
    def targetUrl = "https://${routerIP}/api/config/ethernet/${port}/pse_power_enabled/"
    def encodedAuth = "${username}:${password}".bytes.encodeBase64().toString()
    def payload = "data=${enable}"

    Map params = [
        uri: targetUrl,
        headers: [
            "Authorization": "Basic ${encodedAuth}",
            "Accept": "application/json"
        ],
        body: payload,
        requestContentType: "application/x-www-form-urlencoded",
        contentType: "application/json",   // the router replies with JSON
        ignoreSSLIssues: true
    ]

    if (debugLogging) log.debug "HTTP PUT ${targetUrl} body=${payload}"
    try {
        httpPut(params) { resp ->
            if (resp?.status == 200 && resp?.data) {
                def success = resp.data?.success
                def dataVal = resp.data?.data
                if (success) {
                    if (infoLogging) log.info "PoE ${enable ? 'enabled' : 'disabled'} successfully."
                    sendEvent(name: "switch", value: enable ? "on" : "off")
                } else {
                    log.warn "PoE toggle unexpected response: ${resp.data}"
                }
            } else {
                log.warn "PoE toggle failed: HTTP ${resp?.status} - ${resp?.data}"
            }
        }
    } catch (e) {
        log.error "PoE change failed: ${e.message}"
    }
}

/* ===================== Utils ===================== */

private int safeInt(val, int dft) {
    try { return (val as int) } catch(e) { return dft }
}

