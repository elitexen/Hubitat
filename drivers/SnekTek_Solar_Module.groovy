/* groovylint-disable DuplicateStringLiteral, LineLength */
/*
 *  SnekTek Solar Module
 *
 *  Polls the JSON page of a SnekTek solar module: http://<module>/cur_data
 *  Works with the stock firmware and with its ESPHome replacement (renogy-esp8266-bridge).
 *
 *  Copyright 2025-2026 Anthony Uwadia
 *
 *  Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License. You may obtain a copy of the License at:
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 *  for the specific language governing permissions and limitations under the License.
 */
import groovy.json.JsonSlurper
import groovy.transform.Field

@Field static final String DRIVER_VERSION = '2.0.0'
// Failed polls in a row before the module is reported offline.
@Field static final Integer OFFLINE_AFTER_FAILURES = 6
// The module still answers, but its charge controller has been silent for this long.
@Field static final Integer STALE_AFTER_SECONDS = 60
// The stock firmware sends 4.294967e9 for values the controller does not provide.
@Field static final BigDecimal NOT_AVAILABLE = 4294000000G

// JSON key -> attributes. The first name is the original one; the rest are Hubitat's standard
// names, which Home Assistant and most apps look for.
@Field static final List<Map> READINGS = [
    [key: 'bt.v',                  names: ['BatteryVolt', 'voltage'],     unit: 'V'],
    [key: 'bt.c',                  names: ['BatteryAmp', 'amperage'],     unit: 'A'],
    [key: 'bt.s',                  names: ['BatterySoC'],                 unit: '%'],
    [key: 'bt.v.mi',               names: ['BatteryVoltMinToday'],        unit: 'V'],
    [key: 'bt.v.m',                names: ['BatteryVoltMaxToday'],        unit: 'V'],
    [key: 'bt.t',                  names: ['BatteryTemp'],                temperature: true],
    [key: 'pv.v',                  names: ['SolarVolt'],                  unit: 'V'],
    [key: 'pv.c',                  names: ['SolarAmp'],                   unit: 'A'],
    [key: 'pv.p',                  names: ['SolarWatt', 'power'],         unit: 'W'],
    [key: 'pv.p.m',                names: ['SolarWattMaxToday'],          unit: 'W'],
    [key: 'pvGenToday',            names: ['SolarWattToday'],             unit: 'kWh'],
    [key: 'pvGenTotal',            names: ['energy'],                     unit: 'kWh'],
    [key: 'ld.p',                  names: ['LoadWatt'],                   unit: 'W'],
    [key: 'eq.t',                  names: ['ControllerTemp'],             temperature: true],
    [key: 'sn.at',                 names: ['temperature'],                temperature: true],
    [key: 'sn.ah',                 names: ['Humidity', 'humidity'],       unit: '%'],
    [key: 'sn.ap',                 names: ['pressure'],                   unit: 'hPa', scale: 10G],
    [key: 'sn.l',                  names: ['illuminance'],                unit: 'lx'],
    [key: 'chargingState',         names: ['ChargingState']],
    [key: 'faults',                names: ['Faults']],
    [key: 'controllerModel',       names: ['ControllerModel']],
    [key: 'firmwareVersion',       names: ['FirmwareVersion']]
]

metadata {
    definition(name: 'SnekTek Solar Module', namespace: 'elitexen', author: 'Anthony Uwadia',
               importUrl: 'https://raw.githubusercontent.com/elitexen/Hubitat/main/drivers/SnekTek_Solar_Module.groovy') {
        capability 'Sensor'
        capability 'Configuration'
        capability 'Initialize'
        capability 'Polling'
        capability 'Refresh'

        capability 'Battery'
        capability 'CurrentMeter'
        capability 'EnergyMeter'
        capability 'IlluminanceMeasurement'
        capability 'PowerMeter'
        capability 'PressureMeasurement'
        capability 'RelativeHumidityMeasurement'
        capability 'TemperatureMeasurement'
        capability 'VoltageMeasurement'

        attribute 'BatteryVolt', 'number'
        attribute 'SolarVolt', 'number'
        attribute 'BatteryAmp', 'number'
        attribute 'SolarAmp', 'number'
        attribute 'BatterySoC', 'number'
        attribute 'SolarWatt', 'number'
        attribute 'SolarWattToday', 'number'
        attribute 'Humidity', 'number'

        attribute 'BatteryTemp', 'number'
        attribute 'BatteryVoltMinToday', 'number'
        attribute 'BatteryVoltMaxToday', 'number'
        attribute 'SolarWattMaxToday', 'number'
        attribute 'LoadWatt', 'number'
        attribute 'ControllerTemp', 'number'
        attribute 'ChargingState', 'string'
        attribute 'Faults', 'string'
        attribute 'ControllerModel', 'string'
        attribute 'FirmwareVersion', 'string'

        attribute 'healthStatus', 'enum', ['online', 'offline']
        attribute 'DataStale', 'enum', ['true', 'false']
    }
}

preferences {
    input name: 'pollingEnable', type: 'bool', title: 'Enable polling', defaultValue: true
    input name: 'pollSeconds', type: 'enum', title: 'Poll every', options: ['10': '10 seconds', '15': '15 seconds', '30': '30 seconds', '60': '1 minute'], defaultValue: '10'
    input name: 'snIP', type: 'text', title: 'Module IP address', required: true
    input name: 'snPath', type: 'text', title: 'Data path', defaultValue: 'cur_data', required: true
    input name: 'batteryShows', type: 'enum', title: 'The "battery" attribute shows', options: ['solar': 'Solar output, % of max watts', 'soc': 'Battery state of charge'], defaultValue: 'solar'
    input name: 'MaxWatts', type: 'number', title: 'Max solar watts', defaultValue: 0, required: true
    input name: 'logEnable', type: 'bool', title: 'Enable debug logging (turns off after 30 minutes)', defaultValue: false
}

void installed() { start() }

void updated() { start() }

void configure() { start() }

void initialize() { start() }

void refresh() { requestData() }

// A fixed schedule keeps going even if one request is lost.
private void start() {
    unschedule()
    state.clear()
    state.driverVersion = DRIVER_VERSION
    state.failures = 0
    if (logEnable) { runIn(1800, 'disableLogging') }
    if (pollingEnable == false) {
        log.info 'Polling is off'
        return
    }
    Integer seconds = (settings.pollSeconds ?: '10') as Integer
    schedule(seconds >= 60 ? '0 * * * * ?' : "0/${seconds} * * * * ?", 'poll')
    requestData()
}

void disableLogging() {
    log.info 'Debug logging turned off'
    device.updateSetting('logEnable', [value: 'false', type: 'bool'])
}

void poll() {
    // First run after replacing an older driver version: set up the new schedule.
    if (state.driverVersion != DRIVER_VERSION) {
        start()
        return
    }
    if (pollingEnable != false) { requestData() }
}

private void requestData() {
    if (!settings.snIP) {
        log.warn 'Set the module IP address in the preferences'
        return
    }
    String path = (settings.snPath ?: 'cur_data').replaceAll('^/+', '')
    asynchttpGet('handleResponse', [uri: "http://${settings.snIP}/${path}", contentType: 'application/json', timeout: 8])
}

// Reply to a request that the previous driver version sent just before it was replaced.
void parse(response, data) { poll() }

void handleResponse(response, data) {
    Map json = null
    try {
        if (!response.hasError() && response.status == 200) {
            Object parsed = new JsonSlurper().parseText(response.data)
            if (parsed instanceof Map) { json = parsed }
        }
    } catch (Exception ex) {
        logDebug "Unreadable reply: ${ex.message}"
    }
    if (json == null) {
        countFailure(response)
        return
    }
    state.failures = 0
    publish('healthStatus', 'online')
    processData(json)
}

private void countFailure(response) {
    Integer failures = ((state.failures ?: 0) as Integer) + 1
    state.failures = failures
    logDebug "Poll failed (${failures} in a row), status ${response?.status}"
    if (failures == OFFLINE_AFTER_FAILURES) {
        log.warn "No answer from ${settings.snIP} after ${failures} tries"
        publish('healthStatus', 'offline')
        publish('DataStale', 'true')
    }
}

private void processData(Map json) {
    logDebug "Data: ${json}"
    // The stock firmware does not report dataAge; treat its data as current.
    boolean stale = json.containsKey('dataAge') && (json.dataAge == null || json.dataAge > STALE_AFTER_SECONDS)
    publish('DataStale', stale ? 'true' : 'false')
    // Old readings must not look like new ones.
    if (stale) { return }

    READINGS.each { Map reading ->
        Object value = json[reading.key]
        if (value == null || value == '') { return }
        String unit = reading.unit
        if (value instanceof Number) {
            BigDecimal number = value as BigDecimal
            if (number >= NOT_AVAILABLE) { return }
            if (reading.scale) { number = (number * reading.scale).setScale(1, BigDecimal.ROUND_HALF_UP) }
            if (reading.temperature) {
                unit = "°${location.temperatureScale}"
                if (location.temperatureScale == 'F') { number = (number * 1.8G + 32G).setScale(1, BigDecimal.ROUND_HALF_UP) }
            }
            value = number
        }
        reading.names.each { String name -> publish(name, value, unit) }
    }
    publishBattery(json)
}

private void publishBattery(Map json) {
    if (settings.batteryShows == 'soc') {
        if (json['bt.s'] != null) { publish('battery', json['bt.s'] as BigDecimal, '%') }
        return
    }
    BigDecimal maxWatts = (settings.MaxWatts ?: 0) as BigDecimal
    if (maxWatts > 0G && json['pv.p'] != null) {
        publish('battery', ((json['pv.p'] as BigDecimal) * 100G / maxWatts).setScale(0, BigDecimal.ROUND_HALF_UP), '%')
    }
}

// Sends an event only when the value changed.
private void publish(String name, Object value, String unit = null) {
    Object current = device.currentValue(name)
    if (current != null) {
        boolean same = (value instanceof Number && current instanceof Number) ?
            (current as BigDecimal).compareTo(value as BigDecimal) == 0 : current.toString() == value.toString()
        if (same) { return }
    }
    Map event = [name: name, value: value]
    if (unit) { event.unit = unit }
    sendEvent(event)
    logDebug "${name}: ${value}${unit ?: ''}"
}

private void logDebug(String message) {
    if (logEnable) { log.debug message }
}
