/* groovylint-disable DuplicateStringLiteral, LineLength */
/*
    *  MagWeb Local
    *
    *  Copyright 2026 Anthony Uwadia
    *
    *  Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
    *  in compliance with the License. You may obtain a copy of the License at:
    *
    *      http://www.apache.org/licenses/LICENSE-2.0
    *
    *  Unless required by applicable law or agreed to in writing, software distributed under the License
    *  is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
    *  or implied. See the License for the specific language governing permissions and limitations under
    *  the License.
    *
 */

import hubitat.device.HubAction
import hubitat.device.Protocol
import groovy.transform.Field

@Field static final String RETRY_CRON = '0/15 * * * * ? *'
@Field static final Long STALE_STREAM_MS = 120000L
// Packets still arriving but byte-for-byte identical for this long means the MagWeb lost the
// Magnum network and is replaying its last snapshot (seen Sep 2026: frozen for weeks).
@Field static final Long STALE_DATA_MS = 15L * 60L * 1000L
@Field static final Long STALE_RECOVERY_INTERVAL_MS = 60L * 60L * 1000L

@Field static final List<Map> magWebFields = [
    [index: 20,  name: 'InverterStatus',                size: 1, type: 'lookup',      converter: 'getInverterStatus'],
    [index: 21,  name: 'InverterFault',                 size: 1, type: 'lookup',      converter: 'getInverterFault'],
    [index: 22,  name: 'InverterVoltsDC',               size: 2, type: 'unsigned',    scale: 0.1G],
    [index: 24,  name: 'InverterAmpsDC',                size: 2, type: 'unsigned'],
    [index: 26,  name: 'InverterVoltsOutAC',            size: 1, type: 'unsigned'],
    [index: 27,  name: 'InverterVoltsInAC',             size: 1, type: 'unsigned'],
    [index: 28,  name: 'InverterLED',                   size: 1, type: 'booleanText', falseText: 'Off', trueText: 'On'],
    [index: 29,  name: 'ChargerLED',                    size: 1, type: 'booleanText', falseText: 'Off', trueText: 'On'],
    [index: 30,  name: 'InverterRevision',              size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 31,  name: 'TempBattery',                   size: 1, type: 'unsigned'],
    [index: 32,  name: 'TempTransformer',               size: 1, type: 'unsigned'],
    [index: 33,  name: 'TempFET',                       size: 1, type: 'unsigned'],
    [index: 34,  name: 'InverterModel',                 size: 1, type: 'lookup',      converter: 'getInverterModel'],
    [index: 35,  name: 'StackMode',                     size: 1, type: 'lookup',      converter: 'getStackMode'],
    [index: 36,  name: 'InverterAmpsInAC',              size: 1, type: 'unsigned'],
    [index: 37,  name: 'InverterAmpsOutAC',             size: 1, type: 'unsigned'],
    [index: 38,  name: 'InverterHzAC',                  size: 2, type: 'unsigned',    scale: 0.1G],
    [index: 41,  name: 'RemoteInverterStatus',          size: 1, type: 'unsigned'],
    [index: 42,  name: 'SearchWatts',                   size: 1, type: 'unsigned'],
    [index: 44,  name: 'BatteryType',                   size: 1, type: 'lookup',      converter: 'getBatteryType'],
    [index: 45,  name: 'ChargerAmps',                   size: 1, type: 'unsigned'],
    [index: 46,  name: 'ShoreAmpsAC',                   size: 1, type: 'unsigned'],
    [index: 47,  name: 'RemoteVersion',                 size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 48,  name: 'ParallelThreshold',             size: 1, type: 'unsigned'],
    [index: 49,  name: 'AutoGenstart',                  size: 1, type: 'lookup',      converter: 'getAutoGenStart'],
    [index: 50,  name: 'CutOutLowBatteryVolts',         size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 51,  name: 'CutOutLowVoltAC',               size: 1, type: 'expLowVoltAC'],
    [index: 52,  name: 'ChargerFloatVolts',             size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 53,  name: 'ChargerEqVolts',                size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 54,  name: 'ChargerAbsorbTime',             size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 55,  name: 'ChargerHours',                  size: 1, type: 'unsigned'],
    [index: 56,  name: 'ChargerMin',                    size: 1, type: 'unsigned'],
    [index: 57,  name: 'GenRunTime',                    size: 1, type: 'unsigned'],
    [index: 58,  name: 'GenStartTemp',                  size: 1, type: 'unsigned'],
    [index: 59,  name: 'GenStartVolt',                  size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 60,  name: 'GenQuietHours',                 size: 1, type: 'unsigned'],
    [index: 91,  name: 'BatterySize',                   size: 1, type: 'unsigned',    scale: 10G,   publish: true],
    [index: 104, name: 'StateOfCharge',                 size: 1, type: 'unsigned',    aliases: ['battery'], publishAliases: ['battery']],
    [index: 105, name: 'BatteryVolts',                  size: 2, type: 'unsigned',    scale: 0.01G, aliases: ['voltage'], formatAliases: [voltageStr: 'voltageString'], publishAliases: ['voltage', 'voltageStr']],
    [index: 107, name: 'BatteryAmps',                   size: 2, type: 'signed',      scale: 0.1G,  aliases: ['current'], publishAliases: ['current']],
    [index: 109, name: 'BatteryMinVolts',               size: 2, type: 'unsigned',    scale: 0.01G],
    [index: 111, name: 'BatteryMaxVolts',               size: 2, type: 'unsigned',    scale: 0.01G],
    [index: 113, name: 'BatteryAmpHourInOut',           size: 2, type: 'signed'],
    [index: 115, name: 'BatteryAmpHourTrip',            size: 2, type: 'unsigned',    scale: 0.1G],
    [index: 117, name: 'BatteryAmpHourCumulative',      size: 2, type: 'unsigned',    scale: 0.1G],
    [index: 119, name: 'BatteryMonitorRevision',        size: 1, type: 'unsigned',    scale: 0.1G],
    [index: 120, name: 'BatteryMonitorFault',           size: 1, type: 'unsigned']
]


/*
 * Raw-field publication metadata lives in magWebFields.
 * These additional attributes are calculated after the raw packet is parsed.
 */
@Field static final List<String> derivedPublishAttrs = [
    'energy',
    'power',
    'EnergyRate',
    'LastUpdate',
    'RemainingAh',
    'TotalEnergy'
]

/*
 * These are the attributes this driver publishes with sendEvent().
 */
@Field static final List<String> publishAttrs = [
    'voltage',
    'voltageStr',
    'current',
    'energy',
    'power',
    'EnergyRate',
    'battery',
    'LastUpdate',
    'BatterySize',
    'RemainingAh',
    'TotalEnergy'
]


/*
 * These are all known state keys this driver can generate from parserMagWebLocal().
 * initialize() removes these explicitly, and also removes any other keys currently present in state.
 */
@Field static final List<String> knownStateKeys = [
    'AutoGenstart',
    'battery',
    'BatteryAmpHourCumulative',
    'BatteryAmpHourInOut',
    'BatteryAmpHourTrip',
    'BatteryAmps',
    'BatteryMaxVolts',
    'BatteryMinVolts',
    'BatteryMonitorFault',
    'BatteryMonitorRevision',
    'BatterySize',
    'BatteryType',
    'BatteryVolts',
    'ChargerAbsorbTime',
    'ChargerAmps',
    'ChargerEqVolts',
    'ChargerFloatVolts',
    'ChargerHours',
    'ChargerLED',
    'ChargerMin',
    'current',
    'CutOutLowBatteryVolts',
    'CutOutLowVoltAC',
    'energy',
    'EnergyRate',
    'GenQuietHours',
    'GenRunTime',
    'GenStartTemp',
    'GenStartVolt',
    'InverterAmpsDC',
    'InverterAmpsInAC',
    'InverterAmpsOutAC',
    'InverterFault',
    'InverterHzAC',
    'InverterLED',
    'InverterModel',
    'InverterRevision',
    'InverterStatus',
    'InverterVoltsDC',
    'InverterVoltsInAC',
    'InverterVoltsOutAC',
    'LastUpdate',
    'ParallelThreshold',
    'power',
    'RemainingAh',
    'RemoteInverterStatus',
    'RemoteVersion',
    'SearchWatts',
    'ShoreAmpsAC',
    'StackMode',
    'StateOfCharge',
    'TempBattery',
    'TempFET',
    'TempTransformer',
    'TotalEnergy',
    'RecoveryStatus',
    'voltage',
    'voltageStr',

    // Legacy tile names / older state names
    'SoC',
    'status',
    'fault',
    'inverter',
    'converter',
    'tbattery',
    'ttransformer',
    'tfet',
    'ags',
    'age'
]

/*
 * These are device current-state attributes to delete from the device page.
 * Includes published attributes plus useful declared diagnostic attributes.
 */
@Field static final List<String> clearAttrs = [
    'voltage',
    'voltageStr',
    'current',
    'energy',
    'power',
    'EnergyRate',
    'battery',
    'LastUpdate',
    'BatterySize',
    'RemainingAh',
    'TotalEnergy',

    'AutoGenstart',
    'BatteryAmpHourCumulative',
    'BatteryAmpHourInOut',
    'BatteryAmpHourTrip',
    'BatteryAmps',
    'BatteryMaxVolts',
    'BatteryMinVolts',
    'BatteryMonitorFault',
    'BatteryMonitorRevision',
    'BatteryType',
    'BatteryVolts',
    'ChargerAbsorbTime',
    'ChargerAmps',
    'ChargerEqVolts',
    'ChargerFloatVolts',
    'ChargerHours',
    'ChargerLED',
    'ChargerMin',
    'CutOutLowBatteryVolts',
    'CutOutLowVoltAC',
    'GenQuietHours',
    'GenRunTime',
    'GenStartTemp',
    'GenStartVolt',
    'InverterAmpsDC',
    'InverterAmpsInAC',
    'InverterAmpsOutAC',
    'InverterFault',
    'InverterHzAC',
    'InverterLED',
    'InverterModel',
    'InverterRevision',
    'InverterStatus',
    'InverterVoltsDC',
    'InverterVoltsInAC',
    'InverterVoltsOutAC',
    'ParallelThreshold',
    'RemoteInverterStatus',
    'RemoteVersion',
    'SearchWatts',
    'ShoreAmpsAC',
    'StackMode',
    'StateOfCharge',
    'TempBattery',
    'TempFET',
    'TempTransformer',

    // Legacy tile/current-state names
    'SoC',
    'status',
    'fault',
    'inverter',
    'converter',
    'tbattery',
    'ttransformer',
    'tfet',
    'ags',
    'age'
]

metadata {
    definition(name: 'MagWeb Network Relay', namespace: 'elitexen', author: 'Anthony Uwadia') {
        capability 'Initialize'
        capability 'Configuration'
        capability 'Sensor'

        capability 'VoltageMeasurement'
        capability 'CurrentMeter'
        capability 'PowerMeter'
        capability 'EnergyMeter'
        capability 'Battery'

        command 'refresh'
        command 'poll'
        command 'clearState'
        command 'restartMagWebStream'

        attribute 'RecoveryStatus', 'string'
        attribute 'DataStale', 'string'
        attribute 'LastChange', 'string'

        attribute 'voltage', 'number'
        attribute 'voltageStr', 'text'
        attribute 'current', 'number'
        attribute 'energy', 'number'
        attribute 'power', 'number'
        attribute 'battery', 'number'
        attribute 'EnergyRate', 'text'

        attribute 'LastUpdate', 'string'
        attribute 'BatterySize', 'number'
        attribute 'RemainingAh', 'number'
        attribute 'TotalEnergy', 'number'

        attribute 'AutoGenstart', 'string'
        attribute 'BatteryAmpHourCumulative', 'number'
        attribute 'BatteryAmpHourInOut', 'number'
        attribute 'BatteryAmpHourTrip', 'number'
        attribute 'BatteryAmps', 'number'
        attribute 'BatteryMaxVolts', 'number'
        attribute 'BatteryMinVolts', 'number'
        attribute 'BatteryMonitorFault', 'number'
        attribute 'BatteryMonitorRevision', 'number'
        attribute 'BatteryType', 'string'
        attribute 'BatteryVolts', 'number'

        attribute 'ChargerAbsorbTime', 'number'
        attribute 'ChargerAmps', 'number'
        attribute 'ChargerEqVolts', 'number'
        attribute 'ChargerFloatVolts', 'number'
        attribute 'ChargerHours', 'number'
        attribute 'ChargerLED', 'string'
        attribute 'ChargerMin', 'number'

        attribute 'CutOutLowBatteryVolts', 'number'
        attribute 'CutOutLowVoltAC', 'number'

        attribute 'GenQuietHours', 'number'
        attribute 'GenRunTime', 'number'
        attribute 'GenStartTemp', 'number'
        attribute 'GenStartVolt', 'number'

        attribute 'InverterAmpsDC', 'number'
        attribute 'InverterAmpsInAC', 'number'
        attribute 'InverterAmpsOutAC', 'number'
        attribute 'InverterFault', 'string'
        attribute 'InverterHzAC', 'number'
        attribute 'InverterLED', 'string'
        attribute 'InverterModel', 'string'
        attribute 'InverterRevision', 'number'
        attribute 'InverterStatus', 'string'
        attribute 'InverterVoltsDC', 'number'
        attribute 'InverterVoltsInAC', 'number'
        attribute 'InverterVoltsOutAC', 'number'

        attribute 'ParallelThreshold', 'number'
        attribute 'RemoteInverterStatus', 'number'
        attribute 'RemoteVersion', 'number'
        attribute 'SearchWatts', 'number'
        attribute 'ShoreAmpsAC', 'number'
        attribute 'StackMode', 'string'
        attribute 'StateOfCharge', 'number'
        attribute 'TempBattery', 'number'
        attribute 'TempFET', 'number'
        attribute 'TempTransformer', 'number'

        // Legacy tile attributes
        attribute 'SoC', 'text'
        attribute 'status', 'text'
        attribute 'fault', 'text'
        attribute 'inverter', 'text'
        attribute 'converter', 'text'
        attribute 'tbattery', 'text'
        attribute 'ttransformer', 'text'
        attribute 'tfet', 'text'
        attribute 'ags', 'text'
        attribute 'age', 'text'
    }
}

preferences {
    section('MagWeb Address') {
        input 'IP', 'text', title: 'IP Address', required: true, defaultValue: '10.10.10.11'
        input 'Port', 'text', title: 'Data Port', required: true, defaultValue: '4020'
        input 'TelnetPort', 'text', title: 'XPort Setup Telnet Port', required: true, defaultValue: '9999'
    }

    section('Status') {
        input name: 'pollingEnable', type: 'bool', title: 'Enable Listening / Reconnect', defaultValue: true
        input name: 'autoRecoverStale', type: 'bool', title: 'Run XPort recovery (at most hourly) when data is stale', defaultValue: false
    }

    section('Debugging') {
        input name: 'logEnable', type: 'bool', title: 'Enable debug logging', defaultValue: false
    }
}

/* ----------------------------- logging helpers ----------------------------- */

private void logDebug(Object msg) {
    if (logEnable) log.debug msg as String
}

private void logInfo(Object msg) {
    log.info msg as String
}

private void logWarn(Object msg) {
    log.warn msg as String
}

private void logErr(Object msg, Throwable t = null) {
    if (t) {
        log.error("${msg ?: 'error'}: ${t?.message}")
        logDebug("stacktrace:\n${t}")
    } else {
        log.error(msg as String)
    }
}

void disableLogging() {
    log.warn 'debug logging disabled...'
    device.updateSetting('logEnable', [value: 'false', type: 'bool'])
}

/* -------------------------------- lifecycle -------------------------------- */

private void safeUnscheduleAll() {
    try {
        unschedule()
    } catch (e) {
        logErr('unschedule() failed', e)
    }
}

private void safeUnscheduleReconnect() {
    try {
        unschedule('connectMwLocal')
    } catch (e) {
        logDebug "unschedule('connectMwLocal') failed: ${e}"
    }
}

private boolean isRawSocketConnected() {
    try {
        return interfaces.rawSocket?.connected == true
    } catch (ignored) {
        return false
    }
}

private String getMagWebIp() {
    return (settings?.IP ?: '').toString().trim()
}

private int getDataPort() {
    return ((settings?.Port ?: '4020').toString().trim() ?: '4020').toInteger()
}

private int getSetupTelnetPort() {
    return ((settings?.TelnetPort ?: '9999').toString().trim() ?: '9999').toInteger()
}

private Long getLastRxMs() {
    try {
        return (state.lastRxMs ?: 0L) as Long
    } catch (ignored) {
        return 0L
    }
}

private boolean streamLooksStale() {
    Long lastRxMs = getLastRxMs()

    if (lastRxMs <= 0L) return false

    return (now() - lastRxMs) > STALE_STREAM_MS
}

void heartbeat() {
    runIn(60, 'heartbeat')

    try {
        if (!pollingEnable || ((state.telnetRecovery ?: false) as Boolean)) return

        if (!isRawSocketConnected()) {
            logDebug 'Heartbeat: raw socket is not connected; reconnecting'
            connectMwLocal()
            return
        }

        if (streamLooksStale()) {
            logWarn 'Heartbeat: MagWeb stream is stale; cycling raw socket'
            connectMwLocal(true)
            return
        }

        checkDataStale()
    } catch (e) {
        logErr('MW Local connect failed in heartbeat', e)
    }
}

private void initFlow(String msg, boolean connectNow = true) {
    logInfo "Init: ${msg}"

    /*
     * Full reset of scheduled jobs first.
     * Then recreate the jobs this driver requires.
     */
    safeUnscheduleAll()

    if (logEnable) {
        runIn(1800, 'disableLogging')
    }

    closeSocket()
    clearState()

    /*
     * Important:
     * The MagWeb device broadcasts on its own internal timer.
     * initialize() must open the socket immediately so this driver is listening.
     */
    if (pollingEnable && connectNow) {
        connectMwLocal()
    }

    runIn(60, 'heartbeat')

    logInfo 'Init complete'
}

void updated() {
    initFlow('updated')
}

void installed() {
    initFlow('installed')
}

void configure() {
    initFlow('configured')
}

void initialize() {
    initFlow('initialized', false)
    restartMagWebStream()
}

/* --------------------------------- state ---------------------------------- */

void clearState() {
    logDebug 'Clearing state…'

    List<String> existingStateKeys = []

    try {
        existingStateKeys = state.keySet()?.collect { it as String } ?: []
    } catch (e) {
        logDebug "Unable to read state.keySet(): ${e}"
    }

    List<String> keysToRemove = []
    keysToRemove.addAll(existingStateKeys)
    keysToRemove.addAll(knownStateKeys)
    keysToRemove.addAll(publishAttrs)
    keysToRemove = keysToRemove.findAll { it != null }.unique()

    /*
     * Keep state.clear(), but do not rely on it alone.
     * Hubitat driver state can sometimes appear stale after clear().
     */
    try {
        state.clear()
    } catch (e) {
        logDebug "state.clear() failed: ${e}"
    }

    /*
     * Explicitly remove every known/current key.
     */
    keysToRemove.each { String key ->
        try {
            state.remove(key)
			sendEvent(name: key, value: null)
            logDebug "Removed state.${key}"
        } catch (e) {
            logDebug "state.remove(${key}) failed: ${e}"
        }
    }

    /*
     * Device current states are separate from the driver state map.
     * Delete both declared and known visible attributes.
     */
    clearAttrs.unique().each { String attr ->
        try {
            sendEvent(name: attr, value: null, isStateChange: true)
        } catch (e) {
            logDebug "sendEvent null failed for ${attr}: ${e}"
        }

        try {
            device.deleteCurrentState(attr)
            logDebug "Deleted current state ${attr}"
        } catch (e) {
            logDebug "deleteCurrentState failed for ${attr}: ${e}"
        }
    }

    logDebug "State cleared. Removed ${keysToRemove.size()} state keys."
}

String strState() {
    try {
        return state.toMapString()
    } catch (ignored) {
        return 'Almost!'
    }
}

/* -------------------------------- polling --------------------------------- */

void refresh() {
    poll()
}

void poll() {
    /*
     * This is not a real remote poll command. It opens/reopens the TCP listener
     * connection to the XPort data port. Do not send a dummy payload here; the
     * MagWeb/XPort stream is unsolicited binary data.
     */
    if (pollingEnable) {
        connectMwLocal(true)
    }

    logDebug "Executing 'poll/listen'"
}

void parserMagWebLan(String message) {
    logDebug "Parsing MW LAN raw: '${message}'"
}

/* ------------------------------- connections ------------------------------- */

private void scheduleMw() {
    try {
        safeUnscheduleReconnect()
        schedule(RETRY_CRON, 'connectMwLocal')
        logDebug "Scheduled reconnect cron: ${RETRY_CRON}"
    } catch (e) {
        logErr('scheduleMw() failed', e)
    }
}

void connectMwLocal() {
    connectMwLocal(false)
}

void connectMwLocal(boolean forceReconnect) {
    /*
     * Do not call global unschedule() here.
     * Global unschedule() would cancel heartbeat and disableLogging.
     * Only cancel this method's reconnect schedule.
     */
    safeUnscheduleReconnect()

    try {
        String ip = getMagWebIp()
        int dataPort = getDataPort()

        if (!ip || dataPort <= 0) {
            logWarn 'IP/Data Port not configured; skipping connectMwLocal()'
            scheduleMw()
            return
        }

        if (((state.telnetRecovery ?: false) as Boolean)) {
            logDebug 'Skipping data socket connect while XPort telnet recovery is active'
            return
        }

        if (isRawSocketConnected() && !forceReconnect) {
            logDebug 'Raw socket is already connected'
            return
        }

        closeSocket()

        logDebug "Opening raw socket <tcp>${ip}:${dataPort}</tcp>"
        interfaces.rawSocket.connect(ip, dataPort, byteInterface: true, readDelay: 250)
    } catch (e) {
        logDebug "MW Local connect failed: ${e}"
        scheduleMw()
    }
}

void closeSocket() {
    try {
        interfaces.rawSocket.close()
    } catch (ignored) {
        // Ignore close failures.
    }
}


/* ----------------------------- XPort recovery ----------------------------- */

void restartMagWebStream() {
    if (!pollingEnable) {
        logWarn 'Listening/reconnect is disabled; XPort recovery skipped.'
        return
    }

    String ip = getMagWebIp()
    int setupPort = getSetupTelnetPort()

    if (!ip || setupPort <= 0) {
        logWarn 'IP/XPort Setup Telnet Port not configured; XPort recovery skipped.'
        return
    }

    logInfo "Restarting MagWeb stream via XPort setup telnet at ${ip}:${setupPort}"
    sendEvent(name: 'RecoveryStatus', value: "Starting XPort setup save/exit at ${new Date().format('yyyy-MM-dd HH:mm:ss', location.timeZone)}")

    safeUnscheduleReconnect()
    closeSocket()

    try {
        telnetClose()
    } catch (ignored) {
        // Ignore close failures.
    }

    state.telnetRecovery = true
    state.xportSaveSent = false
    state.xportRecoveryStartedMs = now()

    try {
        /*
         * The Lantronix setup menu has no username/password. Pressing Enter enters
         * setup mode, then choosing 9 saves and exits. This mirrors the manual
         * telnet recovery sequence.
         */
        telnetConnect([termChars: [10, 13]], ip, setupPort, null, null)
        runIn(1, 'xportSendSetupEnter')
        runIn(4, 'xportSendSaveExit')
        runIn(12, 'finishTelnetRecovery')
    } catch (e) {
        logErr('XPort setup telnet connect failed', e)
        state.telnetRecovery = false
        sendEvent(name: 'RecoveryStatus', value: "XPort setup telnet failed: ${e?.message}")
        scheduleMw()
    }
}

void xportSendSetupEnter() {
    if (!((state.telnetRecovery ?: false) as Boolean)) return

    logDebug 'XPort setup telnet: sending Enter'
    sendTelnetMessage('\r')
}

void xportSendSaveExit() {
    if (!((state.telnetRecovery ?: false) as Boolean)) return
    if ((state.xportSaveSent ?: false) as Boolean) return

    state.xportSaveSent = true
    logDebug 'XPort setup telnet: sending option 9 save/exit'
    sendTelnetMessage('9\r')
}

void finishTelnetRecovery() {
    if (!((state.telnetRecovery ?: false) as Boolean)) return

    try {
        telnetClose()
    } catch (ignored) {
        // Ignore close failures.
    }

    state.telnetRecovery = false
    state.xportSaveSent = false

    String ts = new Date().format('yyyy-MM-dd HH:mm:ss', location.timeZone)
    sendEvent(name: 'RecoveryStatus', value: "XPort setup save/exit complete at ${ts}; reconnecting data socket")
    logInfo 'XPort setup save/exit complete; reconnecting MagWeb data socket'

    runIn(3, 'connectAfterRecovery')
}

void connectAfterRecovery() {
    if (pollingEnable) {
        connectMwLocal(true)
    }
}

private void sendTelnetMessage(String message) {
    try {
        sendHubCommand(new HubAction(message, Protocol.TELNET))
    } catch (e) {
        logErr('XPort setup telnet send failed', e)
    }
}

private void parserXPortTelnet(String msg) {
    if (!msg) return

    String displayMsg = msg.replaceAll(/[\r\n]+/, ' ').trim()
    logDebug "XPort telnet: ${displayMsg.take(240)}"

    String lowerMsg = displayMsg.toLowerCase()

    if (lowerMsg.contains('your choice')) {
        xportSendSaveExit()
        return
    }

    if (lowerMsg.contains('parameters stored') || lowerMsg.contains('connection closed')) {
        finishTelnetRecovery()
    }
}

void connectMwCloud(String msg) {
    final String cloudIP = '69.9.174.134'
    final int cloudPort = 4020

    try {
        logDebug "Cloud connect <tcp>${cloudIP}:${cloudPort}</tcp>"
        interfaces.rawSocket.connect(cloudIP, cloudPort, byteInterface: true)
        interfaces.rawSocket.sendMessage(msg)
        runIn(1, 'closeSocket')
    } catch (e) {
        logDebug "MW Cloud connect failed: ${e}"
    }
}

void parse(String msg) {
    if (((state.telnetRecovery ?: false) as Boolean)) {
        parserXPortTelnet(msg)
        return
    }

    if (!looksLikeHexPayload(msg)) {
        logDebug "Ignoring non-MagWeb payload: ${msg?.take(160)}"
        return
    }

    state.lastRxMs = now()
    state.lastRxAt = new Date().format('yyyy-MM-dd HH:mm:ss', location.timeZone)
    safeUnscheduleReconnect()

    notePayload(msg.trim())
    parserMagWebLocal(msg)
}

/* ---------------------------- stale-data check ----------------------------- */

/*
 * Record when the raw payload last differed from the previous one.
 * A healthy Magnum network changes at least the battery amps/volts every few packets.
 */
private void notePayload(String payload) {
    String sig = payloadSignature(payload)

    // After the signature format changes, adopt the new form without counting it as a change.
    if (state.payloadSigVersion != PAYLOAD_SIG_VERSION) {
        state.payloadSigVersion = PAYLOAD_SIG_VERSION
        state.lastPayload = sig
        return
    }

    if (state.lastPayload == sig) return

    state.lastPayload = sig
    state.lastChangeMs = now()
    String ts = new Date().format('yyyy-MM-dd HH:mm:ss', location.timeZone)
    sendEvent(name: 'LastChange', value: ts)

    String wasStale = device.currentValue('DataStale')
    if (wasStale != 'false') {
        sendEvent(name: 'DataStale', value: 'false')
        if (wasStale == 'true') {
            logInfo 'MagWeb data is changing again; DataStale cleared'
        }
    }
}

/*
 * The MagWeb packet carries a 16-bit sequence counter (bytes 6-7, high byte first) and a
 * two-byte checksum at the end, which change even when it is replaying a frozen snapshot.
 * Compare everything else.  (Masking only byte 7 made the check clear every 256 packets,
 * about 2 h 8 min, when the counter carried into byte 6.)
 */
@Field static final Integer PAYLOAD_SIG_VERSION = 2

private String payloadSignature(String payload) {
    if (payload == null || payload.length() < 20) return payload
    return payload.substring(0, 12) + payload.substring(16, payload.length() - 4)
}

/*
 * Called from heartbeat while packets are arriving: flag data that has not changed
 * for STALE_DATA_MS, and optionally run the XPort recovery (at most hourly).
 */
private void checkDataStale() {
    Long lastChangeMs = (state.lastChangeMs ?: 0L) as Long

    if (lastChangeMs <= 0L) {
        // First run after this check was added: start the clock now.
        state.lastChangeMs = now()
        return
    }

    Long unchangedMs = now() - lastChangeMs
    if (unchangedMs <= STALE_DATA_MS) return

    if (device.currentValue('DataStale') != 'true') {
        int mins = (unchangedMs / 60000L) as int
        logWarn "MagWeb data unchanged for ${mins} min while packets keep arriving; marking DataStale"
        sendEvent(name: 'DataStale', value: 'true')
        sendEvent(name: 'RecoveryStatus', value: "Data unchanged for ${mins} min (since ${device.currentValue('LastChange') ?: 'unknown'}); MagWeb is probably replaying a stale snapshot")
    }

    if (autoRecoverStale && (now() - ((state.lastStaleRecoveryMs ?: 0L) as Long)) > STALE_RECOVERY_INTERVAL_MS) {
        state.lastStaleRecoveryMs = now()
        restartMagWebStream()
    }
}

private boolean looksLikeHexPayload(String msg) {
    if (!msg) return false

    String trimmed = msg.trim()

    return trimmed.length() >= 40 && (trimmed.length() % 2 == 0) && trimmed ==~ /(?i)^[0-9a-f]+$/
}

void socketStatus(String message) {
    if (message.contains('status: open')) {
        state.rawSocketConnected = true
        logDebug 'Connected'
        return
    }

    if (message.contains('Stream closed')) {
        state.rawSocketConnected = false
        logDebug 'Connection closed'
        scheduleMw()
        return
    }

    if (message.contains('Socket closed')) {
        state.rawSocketConnected = false
        logDebug 'Connection closed'
        scheduleMw()
        return
    }

    if (message.contains('status: closing')) {
        logDebug 'Closing connection'
        return
    }

    if (message.contains('failure:')) {
        state.rawSocketConnected = false
        logDebug "Connection failed: ${message}"
        scheduleMw()
        return
    }

    logDebug "Connection lost, unknown reason: ${message}"
    scheduleMw()
}

void telnetStatus(String message) {
    logDebug "TelnetStatus '${message}'"
}

void message(String message) {
    logDebug "TcpStatus '${message}'"
}

/* ------------------------------ map lookups ------------------------------- */

private String mapLookup(String raw, Map<String, String> m, String label, String dflt = 'Unknown') {
    if (!raw) return dflt

    final String key = raw.trim().toUpperCase()
    final String v = m[key]

    if (v == null) {
        logWarn "${label}: unknown code '${key}'"
    }

    return v ?: dflt
}

private String getInverterStatus(String code) {
    final Map<String, String> m = [
        '00': 'Charger Standby - AC in, charging disabled',
        '01': 'EQMODE - unit is eq\'ing with ac',
        '02': 'FLOATMODE - unit is float charging w/ac',
        '04': 'ABSORBMODE - unit is charging in absorb w/ ac',
        '08': 'BULKMODE - unit is charging in bulk mode with ac applied',
        '09': 'BATSAVERMODE - unit is charge mode but no charge current since bat is full',
        '10': 'CHARGEMODE - unit is in charge mode, no ac applied',
        '20': 'Off - inverter off, charger off waiting for user input(no AC pass through)',
        '40': 'INVERTMODE - inverter on (charger on or off)',
        '50': 'Inverter Standby - MS rev 4.0 or later only (PAE)',
        '80': 'SEARCHMODE - searching for load (charger on or off)'
    ]

    return mapLookup(code, m, 'InverterStatus')
}

private String getInverterFault(String code) {
    final Map<String, String> m = [
        '00': 'No Fault on inverter - not used',
        '01': 'STUCKRELAY',
        '02': 'DC_OVERLOAD - DC bridge overload fault',
        '03': 'AC_OVERLOAD - AC output overload fault',
        '04': 'DEAD BAT - charging a dead battery',
        '05': 'BACKFEED - AC Backfeed',
        '08': 'LOWBAT - low bat cutout',
        '09': 'HIGHBAT - high bat cutout',
        '0A': 'HIGHACVOLTS - high ac output voltage',
        '10': 'BAD_BRIDGE - Internal Fault 1',
        '12': 'NTC_FAULT - Internal Fault 2',
        '13': 'FET_OVERLOAD - FETS too hot too fast',
        '14': 'INTERNAL_FAULT4 - Not used',
        '16': 'STACKER_MODE_FAULT - both units not in same mode',
        '17': 'STACKER_NO_CLK_FAULT - no other stacker sync clock',
        '18': 'STACKER_CLK_PH_FAULT - sync clocks not in phase',
        '19': 'STACKER_PH_LOSS_FAULT - AC output not properly phased',
        '20': 'OVERTEMP - overtemp shutdown',
        '21': 'RELAY_FAULT - Transfer relay not closed in chg mode',
        '80': 'CHARGER_FAULT - Bridge fault in chg mode',
        '81': 'HIBATEMP - high battery temp',
        '90': 'OPEN_SELCO_TCO - transformer TCO open',
        '91': 'CB3 OPEN FAULT - input 30A AC breaker open'
    ]

    return mapLookup(code, m, 'InverterFault')
}

private String getInverterModel(String code) {
    final Map<String, String> m = [
        '06': 'MM612',
        '07': 'MM612-AE',
        '08': 'MM1212',
        '09': 'MMS1012',
        '0A': 'MM1012E',
        '0B': 'MM1512',
        '0F': 'ME1512',
        '14': 'ME2012',
        '19': 'ME2512',
        '1E': 'ME3112',
        '23': 'MS2012',
        '28': 'MS2012E',
        '2D': 'MS2812',
        '2F': 'MS2712E',
        '35': 'MM1324E',
        '36': 'MM1524',
        '37': 'RD1824',
        '3B': 'RD2624E',
        '3C': 'MM1x24E',
        '3F': 'RD2824',
        '45': 'RD4024E',
        '4A': 'RD3924',
        '5A': 'MS4124E',
        '5B': 'MS2024',
        '69': 'MS4024',
        '6A': 'MS4024AE',
        '6B': 'MS4024PAE',
        '6F': 'MS4448AE',
        '70': 'MS3748AEJ',
        '73': 'MS4448PAE',
        '74': 'MS3748PAEJ',
        '2C': 'MSH3012M'
    ]

    return mapLookup(code, m, 'InverterModel')
}

private String getStackMode(String code) {
    final Map<String, String> m = [
        '00': 'Standalone unit',
        '01': 'Parallel stack - master',
        '02': 'Parallel stack - slave',
        '04': 'Series stack - master',
        '08': 'Series stack - slave'
    ]

    return mapLookup(code, m, 'StackMode')
}

private String getBatteryType(String code) {
    final Map<String, String> m = [
        '02': 'Gel',
        '04': 'Flooded',
        '08': 'AGM',
        '10': 'AGMv2',
        '92': 'CC/CV'
    ]

    return mapLookup(code, m, 'BatteryType', 'Custom')
}

private String getAutoGenStart(String code) {
    final Map<String, String> m = [
        '00': 'Not Found',
        '01': 'Off',
        '02': 'Enabled',
        '03': 'Test',
        '04': 'Enabled with Quiet Time',
        '05': 'On'
    ]

    return mapLookup(code, m, 'AutoGenStart')
}

/* ---------------------------- numeric helpers ----------------------------- */

private boolean hasChunks(List<String> chunks, int index, int chunkSize) {
    return chunks != null && index >= 0 && chunkSize > 0 && (index + chunkSize) <= chunks.size()
}

private void ensureChunks(List<String> chunks, int index, int chunkSize) {
    if (!hasChunks(chunks, index, chunkSize)) {
        throw new IllegalArgumentException(
            "Not enough chunks at index ${index}: need ${chunkSize}, have ${chunks?.size() ?: 0}"
        )
    }
}

private BigDecimal hexChunks(List<String> chunks, int index, int chunkSize) {
    ensureChunks(chunks, index, chunkSize)
    return new BigDecimal(new BigInteger(chunks[index..(index + chunkSize - 1)].join(''), 16))
}

private BigDecimal hexSignedChunks(List<String> chunks, int index, int chunkSize) {
    BigDecimal unsigned = hexChunks(chunks, index, chunkSize)
    BigDecimal signBit = new BigDecimal(BigInteger.ONE.shiftLeft((chunkSize * 8) - 1))
    BigDecimal fullRange = new BigDecimal(BigInteger.ONE.shiftLeft(chunkSize * 8))

    return unsigned >= signBit ? unsigned - fullRange : unsigned
}


private int hexByte(List<String> chunks, int index) {
    return hexChunks(chunks, index, 1).intValue()
}

private BigDecimal hexWord(List<String> chunks, int index) {
    return hexChunks(chunks, index, 2)
}

private BigDecimal hexWordScaled(List<String> chunks, int index, BigDecimal scale) {
    return hexChunks(chunks, index, 2) * scale
}

private BigDecimal hexSignedWordScaled(List<String> chunks, int index, BigDecimal scale) {
    return hexSignedChunks(chunks, index, 2) * scale
}

private List<String> splitMsg(String msg) {
    if (!msg) return []

    int len = msg.length()

    if ((len & 1) == 1) {
        msg = msg[0..(len - 2)]
    }

    List<String> out = []

    for (int i = 0; i < msg.length(); i += 2) {
        out << msg.substring(i, i + 2)
    }

    return out
}

/* ------------------------------- helper calcs ----------------------------- */

private Map<String, Object> calcSocAndEta(Map r) {
    BigDecimal sizeAh = (r['BatterySize'] ?: 0) as BigDecimal
    BigDecimal volts = (r['BatteryVolts'] ?: 0G) as BigDecimal
    BigDecimal amps = (r['BatteryAmps'] ?: 0G) as BigDecimal
    BigDecimal remaining = (r['RemainingAh'] ?: 0G) as BigDecimal

    BigDecimal pct = 0G

    if (sizeAh > 0G) {
        pct = ((remaining / sizeAh) * 100G).setScale(1, BigDecimal.ROUND_HALF_UP)
    }

    String etaStr = '—h'

    if (amps != 0G && sizeAh > 0G) {
        BigDecimal hours

        if (amps > 0G) {
            BigDecimal toFull = (sizeAh - remaining).max(0G)

            if (toFull > 0G) {
                hours = (toFull / amps).setScale(1, BigDecimal.ROUND_HALF_UP)
                etaStr = "${hours}h"
            } else {
                etaStr = '0.0h'
            }
        } else {
            BigDecimal toEmpty = remaining.max(0G)
            BigDecimal rate = -amps

            if (rate > 0G) {
                hours = (toEmpty / rate).setScale(1, BigDecimal.ROUND_HALF_UP)
                etaStr = "${hours}h"
            }
        }
    }

    String ampsStr = amps.setScale(1, BigDecimal.ROUND_HALF_UP).toString()
    String energyRate = "${pct}% (${ampsStr}A, ${etaStr})"
    BigDecimal powerW = amps * volts

    return [
        Pct          : pct,
        EnergyRateStr: energyRate,
        Power        : powerW
    ]
}

/* ------------------------------- parser ----------------------------------- */

void parserMagWebLocal(String msg) {
    Map results = [:]
    List<String> chunks = splitMsg(msg)

    logDebug "Parsing MW Local: len=${msg?.length() ?: 0}, chunks=${chunks.size()}"
    logDebug "Parsing Chunks: ${chunks}"

    magWebFields.each { Map field ->
        try {
            parseField(results, chunks, field)
        } catch (Exception ex) {
            logErr("parse error at index ${field.index} (${field.name})", ex)
        }
    }

    applyDerivedValues(results)

    Map calc = calcSocAndEta(results)
    results.EnergyRate = calc.EnergyRateStr

    if (calc.Power != null) {
        results.power = calc.Power
    }

    generateEvents(results)
}

private void parseField(Map results, List<String> chunks, Map field) {
    Integer index = field.index as Integer
    Integer size = (field.size ?: 1) as Integer

    if (!hasChunks(chunks, index, size)) {
        logWarn "Skipping ${field.name} at index ${index}; requires ${size} chunk(s), only ${chunks?.size() ?: 0} available"
        return
    }

    Object value = decodeFieldValue(chunks, index, size, field)
    String name = field.name as String

    results[name] = value

    field.aliases?.each { String alias ->
        results[alias] = value
    }

    field.formatAliases?.each { String alias, String formatter ->
        results[alias] = formatFieldAlias(formatter, value)
    }
}


private String lookupFieldValue(String converter, String raw) {
    switch (converter) {
        case 'getInverterStatus':
            return getInverterStatus(raw)

        case 'getInverterFault':
            return getInverterFault(raw)

        case 'getInverterModel':
            return getInverterModel(raw)

        case 'getStackMode':
            return getStackMode(raw)

        case 'getBatteryType':
            return getBatteryType(raw)

        case 'getAutoGenStart':
            return getAutoGenStart(raw)

        default:
            logWarn "Unknown lookup converter '${converter}' for raw value '${raw}'"
            return raw
    }
}

private Object decodeFieldValue(List<String> chunks, int index, int size, Map field) {
    String type = (field.type ?: 'unsigned') as String
    Object value

    switch (type) {
        case 'lookup':
            value = lookupFieldValue(field.converter as String, chunks[index])
            break

        case 'booleanText':
            value = chunks[index] == '00' ? field.falseText : field.trueText
            break

        case 'signed':
            value = hexSignedChunks(chunks, index, size)
            break

        case 'expLowVoltAC':
            value = Math.round(30 * Math.exp(0.00625 * hexByte(chunks, index)))
            break

        case 'unsigned':
        default:
            value = hexChunks(chunks, index, size)
            break
    }

    if (value instanceof Number && field.scale != null) {
        value = (value as BigDecimal) * (field.scale as BigDecimal)
    }

    return value
}

private Object formatFieldAlias(String formatter, Object value) {
    switch (formatter) {
        case 'voltageString':
            return "${value}V"

        default:
            logWarn "Unknown field alias formatter '${formatter}'"
            return value
    }
}

private void applyDerivedValues(Map results) {
    if (results.BatterySize != null && results.BatteryVolts != null) {
        results.TotalEnergy =
            ((results.BatterySize as BigDecimal) * (results.BatteryVolts as BigDecimal)) / 1000G
    }

    if (results.BatterySize != null && results.BatteryAmpHourInOut != null) {
        BigDecimal sizeBD = (results.BatterySize ?: 0) as BigDecimal
        BigDecimal inOut = (results.BatteryAmpHourInOut ?: 0G) as BigDecimal
        BigDecimal delta = inOut < 0G ? inOut : 0G

        results.RemainingAh = (sizeBD + delta).max(0G)
    }

    if (results.RemainingAh != null && results.BatteryVolts != null) {
        results.energy =
            ((results.RemainingAh as BigDecimal) * (results.BatteryVolts as BigDecimal)) / 1000G
    }

    if (results.BatteryAmps != null && results.BatteryVolts != null) {
        results.power =
            (results.BatteryAmps as BigDecimal) * (results.BatteryVolts as BigDecimal)
    }
}

/* ---------------------------- event generation ---------------------------- */

void generateEvents(Map results) {
    int valuesChanged = 0

    results.each { k, v ->
        String key = k as String

        if (key == 'LastUpdate') return

        if (state[key] != v) {
            valuesChanged += 1
            state[key] = v
        }

        /*
         * Publish when the device attribute differs from the decoded value, not only when
         * state changed: otherwise attributes that were deleted (hub restore, clearing
         * current states) never come back while the readings stay the same.
         */
        if (publishAttrs.contains(key) && device.currentValue(key)?.toString() != v?.toString()) {
            sendEvent(name: key, value: v)
            logDebug "Updated ${key}: ${v}"
        }
    }

    if (valuesChanged > 0) {
        String lastUpdate = new Date().format('yyyy-MM-dd HH:mm:ss', location.timeZone)
        state.LastUpdate = lastUpdate
        sendEvent(name: 'LastUpdate', value: lastUpdate)
        logDebug "Values Changed ${valuesChanged} : ${lastUpdate}"
    } else {
        logDebug "No Values Changed, No Events Generated [${results.size()}]"
    }
}

/* ------------------------------- legacy UI -------------------------------- */

tiles {
    valueTile('SoC', 'device.SoC', width: 3, height: 2, decoration: 'flat') {
        state('val', label: '${currentValue}', backgroundColors: mapColor())
    }

    valueTile('voltage', 'device.voltageStr', width: 3, height: 1) {
        state 'val', label: '${currentValue}'
    }

    valueTile('status', 'device.status', width: 3, height: 1) {
        state 'val', label: 'Status: ${currentValue}'
    }

    valueTile('fault', 'device.fault', width: 3, height: 1) {
        state 'val', label: 'Faults: ${currentValue}'
    }

    valueTile('inverter', 'device.inverter', width: 3, height: 1) {
        state 'val', label: 'Inverter: ${currentValue}'
    }

    valueTile('converter', 'device.converter', width: 3, height: 1) {
        state 'val', label: 'Converter: ${currentValue}'
    }

    valueTile('tbattery', 'device.tbattery', width: 3, height: 1) {
        state 'val', label: 'Battery: ${currentValue}'
    }

    valueTile('ttransformer', 'device.ttransformer', width: 3, height: 1) {
        state 'val', label: 'Transformer: ${currentValue}'
    }

    valueTile('tfet', 'device.tfet', width: 3, height: 1) {
        state 'val', label: 'FET: ${currentValue}'
    }

    valueTile('ags', 'device.ags', width: 3, height: 1) {
        state 'val', label: 'AGS: ${currentValue}'
    }

    standardTile('age', 'device.age', decoration: 'flat') {
        state 'age', label: '${currentValue}', action: 'initialize', icon: 'st.secondary.refresh'
    }

    main('SoC')
}

def mapColor(val = null) {
    return [
        [value: 25, color: '#bc2323'],
        [value: 50, color: '#f1d801'],
        [value: 75, color: '#1e9cbb'],
        [value: 85, color: '#90d2a7'],
        [value: 95, color: '#bc2323']
    ]
}

/* ------------------------------ transport utils --------------------------- */

private String tcpEncrypt(command) {
    String encrCmd = '000000' + Integer.toHexString(command.length())
    int key = 0xAB

    for (int i = 0; i < command.length(); i++) {
        int b = ((command.charAt(i) as byte) ^ key)
        key = b
        encrCmd += Integer.toHexString(b)
    }

    return encrCmd
}

private String udpEncrypt(command) {
    String encrCmd = ''
    int key = 0xAB

    for (int i = 0; i < command.length(); i++) {
        int b = ((command.charAt(i) as byte) ^ key)
        key = b
        encrCmd += Integer.toHexString(b)
    }

    return encrCmd
}

private String inputXOR(encrResponse) {
    String[] strBytes = encrResponse.split('(?<=\\G.{2})')
    String cmdResponse = ''
    int key = 0xAB

    for (int i = 0; i < strBytes.length; i++) {
        int nextKey = (byte) Integer.parseInt(strBytes[i], 16)
        byte tmp = (nextKey ^ key) as byte
        key = nextKey
        cmdResponse += new String([tmp] as byte[])
    }

    return cmdResponse
}

/* ------------------------------ legacy helpers ---------------------------- */

void setResults(Map results, String value, String resultStr) {
    if (!value) return

    try {
        results.put(value, resultStr)
    } catch (Exception ex) {
        logErr('setResults failed', ex)
    }
}

void setResultStr(Map results, String value, String msg, int Start, int Length) {
    if (!value || !msg) return

    if (!(msg.length() > (Start + Length))) {
        logErr("Result length overrun: Msg Length=${msg.length()}, Start=${Start}, Length=${Length}")
        return
    }

    try {
        String resultStr = msg[Start..(Start + Length)]
        results.put(value, resultStr)
    } catch (Exception ex) {
        logErr('setResultStr failed', ex)
    }
}

void setResultNum(Map results, String value, String msg, int Start, int Length, float Scale) {
    if (!value || !msg) return

    if (!(msg.length() > (Start + Length))) {
        logErr("Result length overrun: Msg Length=${msg.length()}, Start=${Start}, Length=${Length}")
        return
    }

    try {
        BigDecimal resultNum = Integer.parseInt(msg[Start..(Start + Length)], 16) * (Scale ?: 1)
        results.put(value, resultNum)
    } catch (Exception ex) {
        logErr('setResultNum failed', ex)
    }
}


